package app.transmit.gm

import android.util.Base64
import android.util.Log
import androidx.annotation.VisibleForTesting
import app.transmit.analytics.Analytics
import app.transmit.data.ContactsRepository
import app.transmit.data.KeyVault
import app.transmit.data.db.GmConversationEntity
import app.transmit.data.db.GmDao
import app.transmit.data.db.GmMessageEntity
import app.transmit.data.db.TransmitDao
import app.transmit.gm.proto.AlertType
import app.transmit.gm.proto.BridgeAuth
import app.transmit.gm.proto.Conversation
import app.transmit.gm.proto.Cursor
import app.transmit.gm.proto.ListConversationsRequest
import app.transmit.gm.proto.MediaContent
import app.transmit.gm.proto.SIMPayload
import app.transmit.gm.proto.Settings
import app.transmit.messaging.Message
import app.transmit.messaging.NewReaction
import app.transmit.messaging.PhoneNumbers
import app.transmit.messaging.TransportUnavailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.Collections
import app.transmit.gm.proto.Message as GmMessage

sealed interface BridgeState {
    /** No phone paired: Transmit can't show or send anything. */
    data object Unpaired : BridgeState
    /**
     * Pairing in progress through the Google account ([google]): waiting for the user to pick [emoji] on the phone.
     * Null while being fetched.
     */
    data class Pairing(
        val error: String? = null,
        val google: Boolean = false,
        val emoji: String? = null,
        /** How many phones the Google account is on, once known. Above one, the request may have gone to the wrong phone. */
        val phones: Int = 0,
        /** With [error]: Google won't take this sign-in, so trying again with it is no use. Only a new one can work. */
        val signInAgain: Boolean = false,
    ) : BridgeState
    data object Connecting : BridgeState
    data class Connected(
        val phoneResponding: Boolean = true,
        /** Messages for Web is open somewhere else, so the phone is talking to it instead. */
        val inactive: Boolean = false,
        val trouble: String? = null,
    ) : BridgeState
    /** The pairing stopped working (unpaired from the phone, or expired); pair again. */
    data class LoggedOut(val reason: String) : BridgeState
}

class NotConnectedException : GmException("Not connected to Google Messages"), TransportUnavailable {
    override val startChatMessage = "Connect to Google Messages to start a new chat"
}

/**
 * Why a Google-account pairing failed, as a fixed word for [Analytics.pairingFailed]: never the exception's message,
 * which can carry server text.
 */
internal fun pairingFailureReason(e: Throwable): String = when (e) {
    is PairingException -> e.reason
    is BotGuardException -> "bot_check_failed"
    is GmHttpException -> when {
        e.needsBotCheck -> "bot_check"
        e.accountNotAllowed -> "account_not_allowed"
        e.code == 401 || e.code == 403 -> "signin_rejected"
        else -> "http_${e.code}"
    }
    is PhoneNotRespondingException -> "phone_silent"
    is IOException -> "network"
    else -> "other"
}

/** What the pairing screen shows for [e]. */
internal fun pairingFailure(e: Throwable, phones: Int = 0): BridgeState.Pairing {
    val http = e as? GmHttpException
    val refused = http != null && (http.code == 401 || http.code == 403)
    val error = when {
        // Transmit does run Google's check; this is it coming back refused, or not finishing.
        http?.needsBotCheck == true || e is BotGuardException ->
            "Google's extra security check didn't pass. Try again, or try again later."
        http?.accountNotAllowed == true ->
            "Google doesn't let this account connect to Google Messages. This happens with work, school and supervised accounts."
        refused -> "Google didn't accept the sign-in. Sign in again."
        else -> e.message ?: "Pairing failed"
    }
    // The bot check has nothing to do with the sign-in, so a new one would only be refused the same way.
    return BridgeState.Pairing(google = true, error = error, phones = phones, signInAgain = refused && !http.needsBotCheck)
}

/**
 * Keeps Transmit attached to Google Messages on the phone: pairing, the connection, and a local
 * cache (Room) of conversations and messages that the rest of the app reads.
 */
class GmBridge(
    private val secrets: KeyVault,
    private val gmDao: GmDao,
    private val dao: TransmitDao,
    private val contacts: ContactsRepository,
    private val mediaDir: File,
    private val scope: CoroutineScope,
    /**
     * New incoming messages of a conversation: one that just arrived, or the ones that came while Transmit couldn't
     * hear (oldest first). Alert once for the call, and translate each.
     */
    private val onIncoming: suspend (threadId: Long, keys: List<String>) -> Unit,
    /** Other people just reacted to the user's messages in a conversation: alert once for the call. */
    private val onReacted: suspend (threadId: Long, reactions: List<NewReaction>) -> Unit,
    /**
     * A conversation was read elsewhere (on the phone, or another Messages for Web), maybe only up to a message:
     * newer ones can still be unread.
     */
    private val onReadElsewhere: suspend (threadId: Long) -> Unit,
    private val isOnScreen: (threadId: Long) -> Boolean,
    private val onLoggedOut: (reason: String) -> Unit,
    /**
     * Signs the in-app Google sign-in out. Called once a Google pairing has its cookies in [secrets], and whenever the
     * pairing goes, so Google's cookies are never kept anywhere but the encrypted pairing.
     */
    private val clearWebSignIn: () -> Unit = {},
    /** Runs Google's bot check when a Google-account sign-in is asked for one. */
    private val botGuard: BotGuard? = null,
) {
    private val _state = MutableStateFlow<BridgeState>(if (secrets.has(AUTH_KEY)) BridgeState.Connecting else BridgeState.Unpaired)
    /** Pairing and the connection in full; the inbox and chats see it as a [app.transmit.messaging.LinkState]. */
    val state: StateFlow<BridgeState> = _state

    @Volatile private var client: GmClient? = null
    private val events = Channel<GmEvent>(Channel.UNLIMITED)
    private var pairingJob: Job? = null
    /** Google-account pairing: phones already asked this time, so "a different phone" moves on to the next. */
    @Volatile private var askedPhones: Set<String> = emptySet()
    @Volatile private var settings: Settings? = null

    /** RCS is turned off in Google Messages ([GmMapping.rcsOff]). False until the phone says so. */
    private val _rcsOff = MutableStateFlow(false)
    val rcsOff: StateFlow<Boolean> = _rcsOff
    private val lifecycle = Mutex()

    private val fetchedLatest = Collections.synchronizedSet(HashSet<Long>())
    private val exhausted = Collections.synchronizedSet(HashSet<Long>())
    private val olderInFlight = Collections.synchronizedSet(HashSet<Long>())

    val isPaired get() = secrets.has(AUTH_KEY)

    /**
     * The phone answered on the current connection: a working session, not just a stored pairing (which can turn out
     * to have expired). The mode rules wait for this before a user leaving SMS mode is in RCS mode for good.
     */
    val isLinked get() = linked && client != null

    @Volatile private var linked = false

    /**
     * False until the phone's conversation list first arrives in this process. Until then an empty
     * cache means "still loading", not "no conversations": right after pairing that can take a while.
     */
    private val _synced = MutableStateFlow(false)
    val synced: StateFlow<Boolean> = _synced

    /**
     * Messages that reached the phone while Transmit wasn't listening (offline, or between two connections), by id,
     * with their conversation. They never come as live messages: the phone replays them when the connection resumes,
     * or only the sync after it finds them. They're notified once that sync has the phone's read state, so what was
     * read on the phone meanwhile stays quiet.
     */
    private val missed = Collections.synchronizedMap(LinkedHashMap<String, Long>())

    /**
     * The newest cached message (ms) from before the connection went: a message the sync finds or the phone replays
     * that's newer is one Transmit missed. Null right after pairing, when everything the phone sends is history.
     */
    @Volatile private var missedAfter: Long? = null
    private var catchUpJob: Job? = null

    init {
        scope.launch {
            for (e in events) {
                try {
                    handle(e)
                } catch (ex: CancellationException) {
                    throw ex
                } catch (ex: Exception) {
                    // The event's kind only: printed whole, it would put message text and phone numbers in the log.
                    Log.e(TAG, "Handling ${e::class.simpleName} failed", ex)
                }
            }
        }
        // Names from the cache, so chats are titled right before the phone answers.
        scope.launch(Dispatchers.IO) {
            val cached = gmDao.conversations().mapNotNull { runCatching { Conversation.parseFrom(it.proto) }.getOrNull() }
            contacts.addNames(cached.flatMap(GmMapping::names))
        }
    }

    // ---- lifecycle -------------------------------------------------------------------------------

    /** The device's default network came up: a connection waiting to retry after an outage retries now. */
    fun networkAvailable() {
        client?.networkAvailable()
    }

    /** Connects if paired and not connected yet. Safe to call repeatedly. */
    fun start() {
        scope.launch {
            lifecycle.withLock {
                if (client != null || _state.value is BridgeState.Pairing) return@withLock
                val auth = loadAuth() ?: run {
                    if (_state.value !is BridgeState.LoggedOut) _state.value = BridgeState.Unpaired
                    return@withLock
                }
                connect(auth)
            }
        }
    }

    /**
     * Closes the connection but keeps the pairing, for SMS mode, where Google Messages isn't the inbox and nothing from
     * it may notify. [start] connects again. A pairing under way is left alone.
     */
    fun disconnect() {
        scope.launch {
            lifecycle.withLock {
                if (_state.value is BridgeState.Pairing) return@withLock
                val c = client ?: return@withLock
                client = null
                linked = false
                c.close()
                _state.value = if (isPaired) BridgeState.Connecting else BridgeState.Unpaired
            }
        }
    }

    private suspend fun connect(auth: GmAuth) {
        linked = false
        _state.value = BridgeState.Connecting
        missedAfter = newestCachedMs()
        val c = newClient(auth)
        client = c
        try {
            c.connect()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Connect failed", e)
            if ((e as? GmHttpException)?.fatal == true) {
                loggedOut("Google Messages ended this pairing. Pair again to keep using Transmit.")
            } else {
                // Offline or a server hiccup: keep trying in the background.
                _state.value = BridgeState.Connected(trouble = "Can't reach Google Messages")
                scope.launch {
                    delay(15_000)
                    if (client === c) c.reconnect()
                }
            }
        }
    }

    private fun newClient(auth: GmAuth) =
        GmClient(auth, onEvent = { events.trySend(it) }, onAuthChanged = { saveAuth(auth) }, botGuard = botGuard)

    /**
     * Pairs through the Google account signed in with [cookies]: no second screen needed. The user
     * confirms by picking the emoji in [BridgeState.Pairing.emoji] in Google Messages on the phone.
     *
     * [differentPhone]: the account is on more than one phone and the request went to the wrong one.
     * It's withdrawn from that phone and the next phone is asked.
     */
    fun startGooglePairing(cookies: Map<String, String>, differentPhone: Boolean = false) {
        val previous = client.takeIf { differentPhone && (_state.value as? BridgeState.Pairing)?.google == true }
        if (!differentPhone) askedPhones = emptySet()
        pairingJob?.cancel()
        linked = false
        // At once, so the caller can start BridgeService, and a different phone's request drops the old emoji.
        _state.value = BridgeState.Pairing(google = true)
        pairingJob = scope.launch {
            // Clears the request off the wrong phone, so nobody confirms it there.
            previous?.let { runCatching { it.cancelGooglePairing() } }
            lifecycle.withLock {
                client?.close()
                client = null
            }
            _state.value = BridgeState.Pairing(google = true)
            val auth = GmAuth.fresh().also { it.cookies.putAll(cookies) }
            val c = newClient(auth)
            client = c
            var phones = 0
            var emojiShown = false
            try {
                val pairing = c.startGooglePairing(secrets.get(LAST_PHONE_KEY), askedPhones) { id, count ->
                    phones = count
                    // Once every phone was asked, go round again.
                    askedPhones = if (askedPhones.size + 1 >= count) setOf(id) else askedPhones + id
                }
                _state.value = BridgeState.Pairing(google = true, emoji = pairing.emoji, phones = phones)
                emojiShown = true
                c.finishGooglePairing(pairing)
                clearWebSignIn()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Google pairing failed", e)
                Analytics.pairingFailed(pairingFailureReason(e), if (emojiShown) "confirm" else "find_phone")
                c.close()
                if (client === c) client = null
                val failed = pairingFailure(e, phones)
                // The sign-in page would otherwise hand over the same session again, without asking.
                if (failed.signInAgain) clearWebSignIn()
                _state.value = failed
            }
        }
    }

    fun cancelPairing() {
        val pairing = _state.value as? BridgeState.Pairing ?: return
        pairingJob?.cancel()
        val c = client
        client = null
        if (c != null) {
            scope.launch {
                // Tell the phone, so it stops asking the user to confirm.
                if (pairing.google) runCatching { c.cancelGooglePairing() }
                c.close()
            }
        }
        _state.value = if (isPaired) BridgeState.Connecting else BridgeState.Unpaired
        if (isPaired) start()
    }

    /** Removes the pairing from the phone and forgets everything cached from it. */
    suspend fun unpair() {
        val c = client
        runCatching { c?.unpair() }.onFailure { Log.w(TAG, "Unpair request failed", it) }
        c?.close()
        client = null
        linked = false
        forget()
        _state.value = BridgeState.Unpaired
    }

    private suspend fun forget() {
        secrets.put(AUTH_KEY, null)
        _synced.value = false
        gmDao.clearMessages()
        gmDao.clearConversations()
        fetchedLatest.clear()
        exhausted.clear()
        _rcsOff.value = false
        mediaDir.deleteRecursively()
        clearWebSignIn()
    }

    private suspend fun loggedOut(reason: String) {
        linked = false
        client?.close()
        client = null
        secrets.put(AUTH_KEY, null)
        clearWebSignIn()
        _state.value = BridgeState.LoggedOut(reason)
        onLoggedOut(reason)
    }

    /** Makes this the active Messages for Web session again after another took over. */
    fun useHere() {
        val c = client ?: return
        scope.launch {
            runCatching { c.claimActiveSession() }
            _state.update { if (it is BridgeState.Connected) it.copy(inactive = false) else it }
        }
    }

    fun requireClient(): GmClient {
        val c = client
        if (c == null || _state.value !is BridgeState.Connected) throw NotConnectedException()
        return c
    }

    private fun loadAuth(): GmAuth? {
        val stored = secrets.get(AUTH_KEY) ?: return null
        val auth = runCatching { GmAuth.fromProto(BridgeAuth.parseFrom(Base64.decode(stored, Base64.NO_WRAP))) }
            .onFailure { Log.e(TAG, "Stored pairing is unreadable", it) }
            .getOrNull() ?: return null
        if (!auth.isComplete) {
            // A Google pairing saved before the phone confirmed it (1.0.3 and earlier could, on a cookie update): it
            // can never connect, and while it's stored Transmit counts as paired.
            if (auth.isPaired) {
                Log.w(TAG, "Dropping a Google pairing the phone never confirmed")
                secrets.put(AUTH_KEY, null)
            }
            return null
        }
        return auth
    }

    private fun saveAuth(auth: GmAuth) {
        // Not while the emoji is being picked: the cookie updates of a Google pairing in progress call this too.
        if (!auth.isComplete) return
        secrets.put(AUTH_KEY, Base64.encodeToString(auth.toProto().toByteArray(), Base64.NO_WRAP))
        // Kept when the pairing ends, so pairing again asks this phone first: on an account two people share, the
        // most recently seen phone may be the other one. pairingId is set once the phone confirmed, so a phone
        // nobody accepted on is never remembered.
        val phone = auth.destRegId?.takeIf { auth.pairingId != null } ?: return
        if (secrets.get(LAST_PHONE_KEY) != phone) secrets.put(LAST_PHONE_KEY, phone)
    }

    // ---- events ----------------------------------------------------------------------------------

    @VisibleForTesting
    internal suspend fun handle(e: GmEvent) {
        when (e) {
            is GmEvent.Paired -> {
                pairingJob?.cancel()
                client?.let { saveAuth(it.auth) }
                // A different phone means different conversations.
                _synced.value = false
                gmDao.clearMessages()
                gmDao.clearConversations()
                missedAfter = null
                missed.clear()
                _rcsOff.value = false
                _state.value = BridgeState.Connecting
            }
            GmEvent.Ready -> {
                // Before the state changes: the mode is re-decided when it does.
                linked = true
                _state.update { (it as? BridgeState.Connected)?.copy(trouble = null) ?: BridgeState.Connected() }
                scope.launch { initialSync() }
            }
            GmEvent.Unpaired -> loggedOut("Transmit was unpaired from Google Messages on your phone.")
            is GmEvent.Fatal -> loggedOut("Google Messages ended this pairing. Pair again to keep using Transmit.")
            is GmEvent.ConnectionTrouble -> _state.update {
                if (it is BridgeState.Connected) it.copy(trouble = "Reconnecting…") else it
            }
            GmEvent.ConnectionRestored -> {
                _state.update { if (it is BridgeState.Connected) it.copy(trouble = null) else it }
                // Before the phone's replays are handled (they come after this event), so they count as missed.
                newestCachedMs()?.let { missedAfter = it }
                catchUp()
            }
            is GmEvent.PhoneResponding -> _state.update {
                if (it is BridgeState.Connected) it.copy(phoneResponding = e.responding) else it
            }
            is GmEvent.Alert -> when (e.type) {
                AlertType.BROWSER_INACTIVE, AlertType.BROWSER_INACTIVE_FROM_TIMEOUT, AlertType.BROWSER_INACTIVE_FROM_INACTIVITY ->
                    _state.update { if (it is BridgeState.Connected) it.copy(inactive = true) else it }
                AlertType.BROWSER_ACTIVE -> _state.update { if (it is BridgeState.Connected) it.copy(inactive = false) else it }
                else -> Unit
            }
            is GmEvent.SettingsUpdate -> if (e.settings.simCardsCount > 0) {
                settings = e.settings
                _rcsOff.value = GmMapping.rcsOff(e.settings)
            }
            is GmEvent.ConversationUpdate -> saveConversations(listOf(e.conversation))
            is GmEvent.MessageUpdate -> saveMessage(e.message, e.isOld)
            is GmEvent.Typing -> Unit
        }
    }

    private suspend fun saveConversations(updates: List<Conversation>) {
        val (outdated, received) = updates.partition { isOutdated(it) }
        outdated.forEach { settle(it) }
        if (received.isEmpty()) return
        val before = received.associate { it.conversationID to gmDao.conversationById(it.conversationID) }
        // Read in Transmit, but the phone still says unread: an update from before it heard, or it never did.
        val stale = received.filter { GmMapping.isStaleUnread(it, readUpTo[GmMapping.threadId(it.conversationID)]) }.mapTo(HashSet()) { it.conversationID }
        val list = received.map { if (it.conversationID in stale) it.toBuilder().setUnread(false).build() else it }
        gmDao.upsertConversations(list.map(GmMapping::conversationEntity))
        contacts.addNames(list.flatMap(GmMapping::names))
        scope.launch { fetchPhotos(list) }
        for (id in stale) {
            val threadId = GmMapping.threadId(id)
            if (System.currentTimeMillis() - (phoneToldReadAt[threadId] ?: 0L) < PHONE_READ_RETRY_MS) continue
            val row = gmDao.conversation(threadId) ?: continue
            // Read up to what was read here: a message that has arrived since is still unread.
            val upTo = readUpTo[threadId] ?: continue
            tellPhoneRead(row, newestMessage(threadId, before = upTo + 1))
        }
        for (conv in list) {
            if (conv.unread) continue
            val threadId = GmMapping.threadId(conv.conversationID)
            // Only the messages the phone had when it said "read". Marking every message read here cleared the ones
            // that arrived after the update was made, so each notification lost all but its newest message.
            val upTo = GmMapping.readUpTo(conv, latestCached(conv))
            val cleared = gmDao.markThreadReadUpTo(threadId, upTo)
            if (cleared > 0 || before[conv.conversationID]?.unread == true) onReadElsewhere(threadId)
        }
    }

    private suspend fun saveMessage(msg: GmMessage, isOld: Boolean) {
        if (msg.messageID.isEmpty() || msg.conversationID.isEmpty()) return
        if (GmMapping.isDeleted(msg)) {
            gmDao.deleteMessage(msg.messageID)
            return
        }
        if (GmMapping.isNotice(msg)) return
        val threadId = GmMapping.threadId(msg.conversationID)
        val placeholders = replacePlaceholder(msg)
        val existing = gmDao.message(msg.messageID)
        val before = existing?.parsed()
        if (before != null && GmMapping.isLateNotice(msg, before)) return
        val outgoing = GmMapping.isOutgoing(msg)
        // A replayed message is only read if the phone said so: one that came while the connection was down is still
        // unread, and is notified after the sync it starts. A group MMS starts out in its sender's chat, and having
        // that one open didn't read it.
        val read = existing?.takeIf { it.threadId == threadId }?.read
            ?: (outgoing || isOnScreen(threadId) || (isOld && oldMessageRead(threadId, msg)))
        gmDao.upsertMessages(listOf(GmMapping.messageEntity(withKnownMedia(msg, existing, placeholders), read)))
        if (gmDao.conversation(threadId) == null) {
            client?.let { c -> runCatching { c.getConversation(msg.conversationID) }.getOrNull()?.let { saveConversations(listOf(it)) } }
        }
        if (existing != null && existing.threadId != threadId) movedFrom(existing.threadId)
        // A reaction to the user's message comes as the message again, with the reaction on it.
        if (before != null && outgoing && !isOld) noticeReactions(threadId, before, msg)
        // Told of once it's here (or can't be), in the chat it turns out to belong to.
        val downloaded = before != null && GmMapping.isAutoDownloading(before)
        if ((existing == null || downloaded) && !outgoing && !GmMapping.isAutoDownloading(msg)) {
            if (!isOld) {
                onIncoming(threadId, listOf(GmMapping.key(msg.messageID)))
            } else if (!read && missedAfter.let { it != null && (downloaded || msg.timestamp / 1000 > it) }) {
                // Came while Transmit couldn't hear: notified once the sync has what the phone read meanwhile. Not
                // right after pairing, nor older than the cache, when it's history (unread history the phone replays).
                missed[msg.messageID] = threadId
                catchUp()
            }
        }
    }

    private fun GmMessageEntity.parsed(): GmMessage? = runCatching { GmMessage.parseFrom(proto) }.getOrNull()

    // ---- messages that move ------------------------------------------------------------------------

    /**
     * Whether [conv] names as its latest a message that has since gone to another conversation: a group MMS, which the
     * phone keeps in its sender's chat until it's downloaded. One still waiting there says nothing yet, since the
     * group's update can come before the message does.
     */
    private suspend fun isOutdated(conv: Conversation): Boolean {
        val latest = conv.latestMessageID.takeIf { it.isNotEmpty() }?.let { gmDao.message(it) } ?: return false
        return latest.threadId != GmMapping.threadId(conv.conversationID) && latest.parsed()?.let(GmMapping::isDownloaded) == true
    }

    /** A message left [threadId] for the conversation it belongs to: its notification and its place in the inbox follow. */
    private suspend fun movedFrom(threadId: Long) {
        onReadElsewhere(threadId)
        conversation(threadId)?.takeIf { isOutdated(it) }?.let { settle(it) }
    }

    /**
     * Puts the [isOutdated] conversation [conv] back to its own latest message. With none cached the phone is asked,
     * and a chat that turns out to have none was only there for the message that left: it goes.
     */
    private suspend fun settle(conv: Conversation) {
        val threadId = GmMapping.threadId(conv.conversationID)
        if (newestMessage(threadId) != null) return backToLatest(conv)
        scope.launch {
            runCatching { fetchPage(conv.toBuilder().setUnread(false).build(), cursor = null) }.onFailure {
                if (it is CancellationException) throw it
                Log.w(TAG, "Fetching the chat a message left failed", it)
            }
            backToLatest(conv)
        }
    }

    private suspend fun backToLatest(conv: Conversation) {
        val threadId = GmMapping.threadId(conv.conversationID)
        // Something newer came for it meanwhile.
        if (conversation(threadId)?.let { !isOutdated(it) } == true) return
        val newest = newestMessage(threadId)
        if (newest == null) {
            // If it does have messages (the phone couldn't be asked), the next sync's conversation list brings it back.
            if (!isOnScreen(threadId)) gmDao.deleteConversation(threadId)
            return
        }
        val settled = conv.toBuilder().setLatestMessageID(newest.messageId).setLastMessageTimestamp(newest.timestamp * 1000)
            .clearLatestMessage().setUnread(gmDao.unreadIncoming(threadId, 1).isNotEmpty()).build()
        gmDao.upsertConversations(listOf(GmMapping.conversationEntity(settled)))
    }

    /** Settles the cached conversations that are [isOutdated], such as the empty chats 1.2.2 and earlier left. */
    @VisibleForTesting
    internal suspend fun settleOutdated() {
        for (row in gmDao.conversations()) {
            val conv = runCatching { Conversation.parseFrom(row.proto) }.getOrNull() ?: continue
            if (isOutdated(conv)) settle(conv)
        }
    }

    // ---- reactions and missed messages -------------------------------------------------------------

    /**
     * Tells of the reactions others just put on the user's [msg], found by comparing it with the copy already cached,
     * [before]. Only as they happen: a replay doesn't say when its reactions came, so they could be days old.
     */
    private suspend fun noticeReactions(threadId: Long, before: GmMessage, msg: GmMessage) {
        if (msg.reactionsCount == 0) return
        // Without the conversation, the user's own reaction can't be told from someone else's.
        val conv = conversation(threadId) ?: return
        val added = GmMapping.reactionsAdded(before, msg, conv)
        if (added.isNotEmpty()) onReacted(threadId, added)
    }

    /** Syncs conversations soon, then notifies what was [missed]. One at a time; the replays come in a burst. */
    private fun catchUp() {
        if (catchUpJob?.isActive == true) return
        catchUpJob = scope.launch {
            delay(CATCH_UP_DELAY_MS)
            initialSync()
        }
    }

    /**
     * Notifies the [missed] messages still unread, recent, and not on screen: one call per conversation. An MMS still
     * downloading is told of when that ends.
     */
    private suspend fun notifyMissed() {
        val found = synchronized(missed) { missed.toMap().also { missed.clear() } }
        if (found.isEmpty()) return
        val now = System.currentTimeMillis()
        found.keys.mapNotNull { gmDao.message(it) }
            .filter { !it.read && !it.outgoing && now - it.timestamp < MISSED_MAX_AGE_MS && !isOnScreen(it.threadId) }
            .filter { it.parsed()?.let(GmMapping::isAutoDownloading) != true }
            .sortedBy { it.timestamp }
            .groupBy { it.threadId }
            .forEach { (threadId, rows) -> onIncoming(threadId, rows.map { GmMapping.key(it.messageId) }) }
    }

    private suspend fun newestCachedMs(): Long? = gmDao.latestMessages().maxOfOrNull { it.timestamp }

    /**
     * Whether a replayed received message is read, as far as the cached conversation says. Without one it's history
     * (right after pairing), unless it's newer than everything cached before the connection went: a new conversation.
     */
    private suspend fun oldMessageRead(threadId: Long, msg: GmMessage): Boolean {
        val conv = conversation(threadId) ?: return missedAfter.let { it == null || msg.timestamp / 1000 <= it }
        return GmMapping.readByConversation(conv, msg.timestamp / 1000, latestCached(conv))
    }

    private suspend fun latestCached(conv: Conversation) = conv.latestMessageID.takeIf { it.isNotEmpty() }?.let { gmDao.message(it) }?.timestamp

    /**
     * The phone's copy of a message Transmit sent replaces the placeholder shown while sending.
     * Returns the placeholders it replaced.
     */
    private suspend fun replacePlaceholder(msg: GmMessage): List<GmMessage> {
        if (msg.tmpID.isEmpty()) return emptyList()
        val replaced = mutableListOf<GmMessage>()
        for (p in gmDao.messagesWithTmpId(msg.tmpID)) {
            if (p.messageId == msg.messageID) continue
            runCatching { GmMessage.parseFrom(p.proto) }.getOrNull()?.let(replaced::add)
            dao.copyTranslations(GmMapping.key(p.messageId), GmMapping.key(msg.messageID))
            gmDao.deleteMessage(p.messageId)
        }
        if (replaced.isNotEmpty()) {
            scope.launch {
                // By now every screen has reloaded and shows the phone's copy instead.
                delay(PLACEHOLDER_TRANSLATION_GRACE_MS)
                dropPlaceholderTranslations()
            }
        }
        return replaced
    }

    private suspend fun dropPlaceholderTranslations() =
        runCatching { dao.deleteOrphanPlaceholderTranslations(GmMapping.key(PLACEHOLDER)) }.onFailure { Log.w(TAG, "Cleanup failed", it) }

    /**
     * [msg] keeping attachments the phone left out of it. Its copy of a photo Transmit sent often has
     * no file (the phone never re-uploads it), so the upload Transmit made stays in use; and a status
     * update can arrive without media an earlier copy had. Files already on this device are kept.
     */
    private fun withKnownMedia(msg: GmMessage, existing: GmMessageEntity?, placeholders: List<GmMessage>): GmMessage {
        val haveFile = { m: MediaContent -> cachedMediaFile(m.mediaID).exists() }
        var merged = msg
        for (p in placeholders) merged = GmMapping.keepMedia(merged, p, haveFile)
        existing?.let { runCatching { GmMessage.parseFrom(it.proto) }.getOrNull() }?.let { merged = GmMapping.keepMedia(merged, it, haveFile) }
        return merged
    }

    /** Remembers an upload for a placeholder, so its file is used when the phone's copy arrives. */
    suspend fun attachUpload(placeholderId: String, media: MediaContent, bytes: ByteArray) {
        withContext(Dispatchers.IO) {
            runCatching {
                val file = cachedMediaFile(media.mediaID)
                file.parentFile?.mkdirs()
                file.writeBytes(bytes)
            }.onFailure { Log.w(TAG, "Couldn't cache upload", it) }
        }
        val row = gmDao.message(placeholderId) ?: return
        val msg = GmMessage.parseFrom(row.proto)
        val b = msg.toBuilder()
        val k = (0 until b.messageInfoCount).firstOrNull { b.getMessageInfo(it).hasMediaContent() } ?: return
        b.setMessageInfo(k, b.getMessageInfo(k).toBuilder().setMediaContent(media))
        gmDao.upsertMessages(listOf(GmMapping.messageEntity(b.build(), row.read)))
    }

    // ---- sync ------------------------------------------------------------------------------------

    /**
     * On connecting, and again after the connection comes back: the phone's conversations (with its read state), the
     * latest messages of recent ones, then a notification for each conversation with messages Transmit [missed].
     */
    private suspend fun initialSync() {
        val c = client
        if (c != null) {
            dropPlaceholderTranslations()
            try {
                val inbox = c.listConversations(INITIAL_CONVERSATIONS)
                saveConversations(inbox.conversationsList)
                _synced.value = true
                runCatching { c.listConversations(ARCHIVED_CONVERSATIONS, ListConversationsRequest.Folder.ARCHIVE) }
                    .onSuccess { saveConversations(it.conversationsList) }
                // Recent conversations get their latest messages ahead of time so they open instantly. A latest
                // message that isn't cached is also how a text the phone never replayed shows up, and one cached as
                // still downloading how an MMS does that finished meanwhile.
                for (conv in inbox.conversationsList.take(PREFETCH_CONVERSATIONS)) {
                    val latest = gmDao.message(conv.latestMessageID)
                    if (latest == null || latest.parsed()?.let(GmMapping::isAutoDownloading) == true) {
                        fetchPage(conv, cursor = null, collectMissed = true)
                    }
                }
                settleOutdated()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Initial sync failed", e)
            }
        }
        notifyMissed()
    }

    /** Fetches the newest messages of a conversation once per connection (or again, with [force]). */
    fun refreshThread(threadId: Long, force: Boolean = false) {
        if (client == null || (!fetchedLatest.add(threadId) && !force)) return
        scope.launch {
            val conv = conversation(threadId) ?: return@launch
            runCatching { fetchPage(conv, cursor = null) }.onFailure {
                fetchedLatest.remove(threadId)
                Log.w(TAG, "Fetching messages failed", it)
            }
        }
    }

    /**
     * Fetches messages older than the oldest cached one, unless the conversation's start is reached. False when
     * there's nothing to fetch: not connected, or the start was reached.
     */
    fun requestOlder(threadId: Long): Boolean {
        if (client == null || threadId in exhausted) return false
        if (!olderInFlight.add(threadId)) return true
        scope.launch {
            try {
                val conv = conversation(threadId) ?: return@launch
                // Without anything cached there's nothing to page back from; refreshThread fetches the latest.
                val oldest = gmDao.messages(threadId, Int.MAX_VALUE).lastOrNull { !it.messageId.startsWith(PLACEHOLDER) } ?: return@launch
                val cursor = Cursor.newBuilder().setLastItemID(oldest.messageId).setLastItemTimestamp(oldest.timestamp).build()
                if (fetchPage(conv, cursor) == 0) exhausted += threadId
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Fetching older messages failed", e)
            } finally {
                olderInFlight.remove(threadId)
            }
        }
        return true
    }

    /**
     * Returns how many messages were new to the cache. With [collectMissed] (the sync after connecting), unread
     * received ones newer than anything cached before are ones Transmit [missed].
     */
    private suspend fun fetchPage(conv: Conversation, cursor: Cursor?, collectMissed: Boolean = false): Int {
        val c = client ?: return 0
        val resp = c.fetchMessages(conv.conversationID, PAGE, cursor)
        val messages = resp.messagesList.filter { it.messageID.isNotEmpty() && !GmMapping.isNotice(it) && !GmMapping.isDeleted(it) }
        // In an unread conversation, what came in after the user's last reply is what's unread. In a read one, what
        // the phone had when it was read: a message newer than the cached conversation is still unread.
        val lastOutgoing = messages.filter(GmMapping::isOutgoing).maxOfOrNull { it.timestamp } ?: Long.MIN_VALUE
        val latestMs = messages.firstOrNull { it.messageID == conv.latestMessageID }?.let { it.timestamp / 1000 } ?: latestCached(conv)
        val placeholders = messages.associate { it.messageID to replacePlaceholder(it) }
        var added = 0
        val after = missedAfter.takeIf { collectMissed }
        val threadId = GmMapping.threadId(conv.conversationID)
        val left = HashSet<Long>()
        val rows = messages.mapNotNull { m ->
            val existing = gmDao.message(m.messageID)
            val before = existing?.parsed()
            if (before != null && GmMapping.isLateNotice(m, before)) return@mapNotNull null
            if (existing == null) added++
            val moved = existing != null && existing.threadId != GmMapping.threadId(m.conversationID)
            if (moved) left += existing.threadId
            val read = existing?.takeUnless { moved }?.read
                ?: (GmMapping.isOutgoing(m) || m.timestamp < lastOutgoing || GmMapping.readByConversation(conv, m.timestamp / 1000, latestMs))
            val downloaded = before != null && GmMapping.isAutoDownloading(before) && !GmMapping.isAutoDownloading(m)
            if (!read && after != null && (downloaded || (existing == null && m.timestamp / 1000 > after))) missed[m.messageID] = threadId
            GmMapping.messageEntity(withKnownMedia(m, existing, placeholders[m.messageID].orEmpty()), read)
        }
        gmDao.upsertMessages(rows)
        left.forEach { movedFrom(it) }
        return added
    }

    suspend fun conversation(threadId: Long): Conversation? =
        gmDao.conversation(threadId)?.let { Conversation.parseFrom(it.proto) }

    /** Nothing can be sent to [conv] now: only RCS can carry it, and RCS is off. */
    fun cantSend(conv: Conversation): Boolean = rcsOff.value && GmMapping.needsRcs(conv)

    /** The conversation with exactly [numbers]: a cached one, else one the phone finds or creates. */
    suspend fun threadFor(numbers: List<String>): Long =
        threadFor(numbers) { rcsGroup -> requireClient().getOrCreateConversation(numbers, rcsGroup) }

    /**
     * With RCS off, an RCS group of the same people is passed over for their SMS/MMS one, which is another conversation.
     * [open] has the phone find or create one; it's told whether that may be an RCS group.
     */
    @VisibleForTesting
    internal suspend fun threadFor(numbers: List<String>, open: suspend (rcsGroup: Boolean) -> Conversation): Long {
        val wanted = numbers.map(PhoneNumbers::matchKey).toSet()
        for (row in gmDao.conversations()) {
            val conv = runCatching { Conversation.parseFrom(row.proto) }.getOrNull() ?: continue
            if (GmMapping.recipients(conv).map(PhoneNumbers::matchKey).toSet() == wanted && !cantSend(conv)) return row.threadId
        }
        val conv = open(!rcsOff.value)
        if (cantSend(conv)) {
            throw GmException("Google Messages opened the RCS chat instead. Start the SMS/MMS group there, and it will show up here.")
        }
        saveConversations(listOf(conv))
        return GmMapping.threadId(conv.conversationID)
    }

    /** Marks a conversation read in the cache, and on the phone when connected. */
    /** Per conversation, the newest message time (ms) read in Transmit; the phone's unread flag up to it is out of date. */
    private val readUpTo = java.util.concurrent.ConcurrentHashMap<Long, Long>()
    /** When the phone was last told each conversation is read, so out-of-date updates don't ask it again and again. */
    private val phoneToldReadAt = java.util.concurrent.ConcurrentHashMap<Long, Long>()

    /** The user has seen everything in [threadId]: clears it here and on the phone. Cheap when nothing is unread. */
    suspend fun markRead(threadId: Long) {
        val row = gmDao.conversation(threadId) ?: return
        val newest = newestMessage(threadId)
        readUpTo.merge(threadId, maxOf(row.lastMessageAt, newest?.timestamp ?: 0L), ::maxOf)
        val hadUnread = row.unread || gmDao.unreadIncoming(threadId, 1).isNotEmpty()
        if (!hadUnread) return
        gmDao.markThreadRead(threadId)
        gmDao.markConversationRead(threadId)
        tellPhoneRead(row, newest)
    }

    private suspend fun newestMessage(threadId: Long, before: Long = Long.MAX_VALUE) =
        gmDao.messages(threadId, 10, before).firstOrNull { !it.messageId.startsWith(PLACEHOLDER) }

    private fun tellPhoneRead(row: GmConversationEntity, newest: GmMessageEntity?) {
        val c = client ?: return
        // The newest message: the cached one, unless the phone has a newer one not fetched yet.
        val messageId = newest?.takeIf { it.timestamp >= row.lastMessageAt }?.messageId
            ?: runCatching { Conversation.parseFrom(row.proto).latestMessageID }.getOrNull()?.ifEmpty { null }
            ?: newest?.messageId
            ?: return
        phoneToldReadAt[row.threadId] = System.currentTimeMillis()
        scope.launch { runCatching { c.markRead(row.conversationId, messageId) }.onFailure { Log.w(TAG, "markRead failed", it) } }
    }

    /** Deletes a message on the phone (which removes it everywhere) and from the cache. */
    suspend fun deleteMessage(messageId: String) {
        if (!messageId.startsWith(PLACEHOLDER)) {
            if (!requireClient().deleteMessage(messageId)) throw GmException("Google Messages couldn't delete that message")
        }
        gmDao.deleteMessage(messageId)
    }

    suspend fun deleteConversation(threadId: Long) {
        val row = gmDao.conversation(threadId) ?: return
        val conv = Conversation.parseFrom(row.proto)
        requireClient().deleteConversation(row.conversationId, GmMapping.recipients(conv).singleOrNull())
        gmDao.deleteThreadMessages(threadId)
        gmDao.deleteConversation(threadId)
    }

    suspend fun mediaInfo(messageId: String, index: Int): app.transmit.gm.proto.MediaContent? {
        val row = gmDao.message(messageId) ?: return null
        return GmMapping.mediaParts(GmMessage.parseFrom(row.proto)).getOrNull(index)
    }

    private val downloads = HashMap<String, Mutex>()

    private val fullSizeRequested = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    /**
     * The decrypted file for a message's [index]th attachment, downloaded on first use: the full file,
     * else the thumbnail (and the phone is asked for the full one), else bytes sent inline.
     */
    suspend fun mediaFile(messageId: String, index: Int): Pair<File, String> {
        val row = gmDao.message(messageId) ?: throw java.io.FileNotFoundException(messageId)
        val msg = GmMessage.parseFrom(row.proto)
        val media = GmMapping.mediaParts(msg).getOrNull(index) ?: throw java.io.FileNotFoundException("$messageId/$index")
        val (id, key) = when {
            media.mediaID.isNotEmpty() -> media.mediaID to media.decryptionKey
            media.thumbnailMediaID.isNotEmpty() -> {
                requestFullSize(msg, index)
                media.thumbnailMediaID to media.thumbnailDecryptionKey
            }
            !media.mediaData.isEmpty -> "inline_${messageId}_$index" to null
            else -> {
                requestFullSize(msg, index)
                throw java.io.FileNotFoundException("$messageId/$index isn't on Google's servers yet")
            }
        }
        val file = cachedMediaFile(id)
        val lock = synchronized(downloads) { downloads.getOrPut(id) { Mutex() } }
        lock.withLock {
            if (!file.exists()) {
                file.parentFile?.mkdirs()
                val part = File(file.path + ".part")
                try {
                    if (key == null) {
                        part.writeBytes(media.mediaData.toByteArray())
                    } else {
                        val c = client ?: throw NotConnectedException()
                        part.outputStream().use { c.downloadMedia(id, key.toByteArray(), it) }
                    }
                    if (!part.renameTo(file)) throw java.io.IOException("Couldn't save ${file.name}")
                } finally {
                    part.delete()
                }
            }
        }
        return file to media.mimeType
    }

    /** Once per attachment: the phone uploads the full file and sends the message again with it. */
    private fun requestFullSize(msg: GmMessage, index: Int) {
        val c = client ?: return
        val actionId = msg.messageInfoList.filter { it.hasMediaContent() || (it.hasLocationContent() && it.locationContent.hasMediaContent()) }
            .getOrNull(index)?.actionMessageID?.takeIf { it.isNotEmpty() } ?: return
        if (msg.messageID.startsWith(PLACEHOLDER) || !fullSizeRequested.add("${msg.messageID}/$actionId")) return
        scope.launch {
            runCatching { c.requestFullSizeImage(msg.messageID, actionId) }
                .onFailure { Log.w(TAG, "Full-size request failed", it) }
        }
    }

    /** The SIM a conversation sends from, as the phone describes it. */
    fun simPayload(conv: Conversation): SIMPayload? {
        if (conv.hasSimCard() && conv.simCard.simData.hasSIMPayload()) return conv.simCard.simData.simPayload
        return settings?.simCardsList
            ?.firstOrNull { it.simParticipant.id == conv.defaultOutgoingID }
            ?.takeIf { it.simData.hasSIMPayload() }?.simData?.simPayload
    }

    /** When each participant's photo was last asked for, so conversation updates don't ask again. */
    private val photosAskedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val photoLock = Mutex()

    /** Asks the phone for the profile photos of the people in [convs] (RCS pictures, business logos). */
    private suspend fun fetchPhotos(convs: List<Conversation>) = photoLock.withLock {
        val now = System.currentTimeMillis()
        val due = convs.flatMap { it.participantsList }
            .filter { !it.isMe && it.id.participantID.isNotEmpty() && GmMapping.address(it).isNotEmpty() }
            .associate { it.id.participantID to GmMapping.address(it) }
            .filterKeys { now - (photosAskedAt[it] ?: 0L) > PHOTO_REFRESH_MS }
        for (batch in due.keys.chunked(PHOTO_BATCH)) {
            val c = client ?: return@withLock
            val photos = try {
                c.participantThumbnails(batch)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Profile photos unavailable", e)
                return@withLock
            }
            batch.forEach { photosAskedAt[it] = now }
            withContext(Dispatchers.IO) { contacts.addPhotos(photos.mapNotNull { (id, bytes) -> due[id]?.let { it to bytes } }) }
        }
    }

    fun cachedMediaFile(mediaId: String) = File(mediaDir, mediaId.replace(Regex("[^\\w.-]"), "_"))

    companion object {
        private const val TAG = "GmBridge"
        private const val AUTH_KEY = "gm_auth"
        private const val LAST_PHONE_KEY = "gm_last_phone"
        private const val INITIAL_CONVERSATIONS = 100
        private const val ARCHIVED_CONVERSATIONS = 50
        private const val PREFETCH_CONVERSATIONS = 25
        private const val PAGE = 50
        private const val PLACEHOLDER_TRANSLATION_GRACE_MS = 30_000L
        private const val PHONE_READ_RETRY_MS = 60_000L
        /** Lets the phone's replays after a reconnect arrive (they come in a burst) before the catch-up sync. */
        private const val CATCH_UP_DELAY_MS = 3_000L
        /** A missed message older than this is no news: Google Messages on the phone will have shown it. */
        private const val MISSED_MAX_AGE_MS = 24 * 60 * 60_000L
        private const val PHOTO_BATCH = 20
        private const val PHOTO_REFRESH_MS = 6 * 60 * 60_000L
        /** Message ids of sent messages the phone hasn't confirmed yet. */
        const val PLACEHOLDER = "tmp_"
    }
}
