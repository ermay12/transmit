package app.transmit.sms

import android.content.Context
import android.net.Uri
import android.provider.Telephony
import android.util.Log
import app.transmit.messaging.Capabilities
import app.transmit.messaging.EmergencyNumbers
import app.transmit.messaging.Inbox
import app.transmit.messaging.LinkState
import app.transmit.messaging.Outbox
import app.transmit.messaging.Transport
import app.transmit.messaging.TransportEvents
import app.transmit.transport.SmsRole
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * SMS mode: the phone's own SMS/MMS (`content://sms`, `content://mms`), with Transmit as the default SMS app. Reading
 * is [SmsInbox], sending [SmsSender], arriving texts [SmsIncoming] (from the receivers in [SmsDeliverReceiver]'s file),
 * MMS downloads [MmsDownloads]. Keys are "s<id>" (SMS) and "m<id>" (MMS, and RCS that Google Messages kept in the MMS
 * store); thread ids are the store's, which stay below Google Messages' offset.
 *
 * Everything checks [active] first: once the role is gone (the user picked another texting app) Transmit reads,
 * writes, sends and notifies nothing, and the mode moves on ([app.transmit.transport.ModeResolver]).
 */
class SmsTransport private constructor(
    private val context: Context,
    private val parts: Parts,
    private val events: TransportEvents,
    private val scope: CoroutineScope,
    private val enterSmsMode: suspend () -> Boolean,
) : Transport, Inbox by parts.inbox, Outbox by parts.sender {

    internal class Parts(
        val inbox: SmsInbox,
        val sender: SmsSender,
        val incoming: SmsIncoming,
        val downloads: MmsDownloads,
        val sims: SimCards,
    )

    internal val inbox get() = parts.inbox
    internal val sender get() = parts.sender
    internal val incoming get() = parts.incoming

    override val capabilities = CAPABILITIES

    // ---- Link: up for as long as SMS mode lasts (losing the role changes the mode instead) ---------

    override val connection: StateFlow<LinkState> = MutableStateFlow(LinkState.Connected())
    override val synced: StateFlow<Boolean> = MutableStateFlow(true)
    override fun useHere() = Unit

    // ---- arriving --------------------------------------------------------------------------------

    /** An SMS or MMS was stored: it alerts and is translated, if SMS mode is (still) on. */
    internal suspend fun arrived(threadId: Long, key: String) {
        if (enterSmsMode()) events.incoming(threadId, listOf(key))
    }

    internal suspend fun downloaded(uri: Uri, file: File?, subId: Int, transactionId: String?, location: String?, attempt: Int, success: Boolean) {
        if (!active(context)) {
            parts.downloads.finished(android.content.ContentUris.parseId(uri))
            return
        }
        parts.incoming.onMmsDownloaded(uri, file, subId, transactionId, location, attempt, success)
    }

    /** An automatic retry of the download of MMS notification row [id] ([MmsDownloads.scheduleRetry]). */
    internal fun retryDownload(id: Long, attempt: Int) {
        if (!active(context)) return
        val row = parts.inbox.mmsRow(id)?.takeIf { it.pending } ?: return
        if (row.expiry > 0 && row.expiry * 1000 < System.currentTimeMillis()) return
        val location = row.contentLocation ?: return
        parts.downloads.start(id, location, parts.inbox.transactionIdOf(id), row.subId, attempt)
    }

    private val started = AtomicBoolean(false)

    /**
     * Once per process, when SMS mode is first on: messages a stopped process left sending are marked failed (now, and
     * again a little later for ones too recent to judge), MMS still waiting to download are fetched, and old PDU files
     * are cleared.
     */
    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            runCatching {
                PduFiles.sweep(context)
                // Ready before the first group MMS: the user's own number is never one of its people.
                if (active(context)) parts.sims.ownNumbers()
                parts.sender.failStuck(STUCK_AFTER_MS)
                resumeDownloads()
                delay(STUCK_AFTER_MS)
                parts.sender.failStuck(STUCK_AFTER_MS)
            }.onFailure { Log.w(TAG, "Start-up checks failed", it) }
        }
    }

    private fun resumeDownloads() {
        if (!active(context)) return
        val now = System.currentTimeMillis() / 1000
        val pending = parts.inbox.query(
            Telephony.Mms.CONTENT_URI, arrayOf(Telephony.Mms._ID),
            "${Telephony.Mms.MESSAGE_TYPE}=${SmsMapping.MMS_TYPE_NOTIFICATION} AND ${Telephony.Mms.MESSAGE_BOX}=${SmsMapping.MMS_INBOX}" +
                " AND (${Telephony.Mms.EXPIRY}=0 OR ${Telephony.Mms.EXPIRY}>$now)",
            null, "${Telephony.Mms.DATE} DESC LIMIT 20",
        )?.use { c -> buildList { while (c.moveToNext()) add(c.getLong(0)) } }.orEmpty()
        pending.forEach { retryDownload(it, attempt = 0) }
    }

    companion object {
        private const val TAG = "SmsTransport"
        private const val STUCK_AFTER_MS = 3 * 60_000L

        /** No replies, photomoji or phone-side archive over SMS; reactions go as tapback text; Transmit downloads MMS. */
        val CAPABILITIES = Capabilities(
            nativeReactions = false,
            photomoji = false,
            replies = false,
            archiveOnPhone = false,
            downloadsMms = true,
            newChats = true,
            doubleAlerts = false,
        )

        @Volatile private var roleCheckedAt = 0L
        @Volatile private var roleHeld = false

        /**
         * Whether Transmit is the default SMS app. Every read and write asks, so a yes is kept for half a second; a no
         * never is, so the inbox fills the moment the role is granted.
         */
        internal fun active(context: Context): Boolean {
            val now = System.currentTimeMillis()
            if (roleHeld && now - roleCheckedAt < ROLE_CHECK_MS) return true
            roleHeld = SmsRole.heldByAndroid(context)
            roleCheckedAt = now
            return roleHeld
        }

        private const val ROLE_CHECK_MS = 500L

        /**
         * [events] alerts and translates; [enterSmsMode] makes sure the app is in SMS mode before an arrival is
         * announced (the role may have come a moment ago) and says whether it is; [copyTranslations] keeps a
         * failed MMS's translation for its fresh copy.
         */
        fun create(
            context: Context,
            events: TransportEvents,
            scope: CoroutineScope,
            enterSmsMode: suspend () -> Boolean,
            copyTranslations: suspend (from: String, to: String) -> Unit,
        ): SmsTransport {
            val active = { active(context) }
            val sims = SimCards(context)
            val downloads = MmsDownloads(context, sims)
            val inbox = SmsInbox(context, sims, active, downloads)
            val store = MmsStore(context)
            val sender = SmsSender(
                context, inbox, sims, store, MediaEncoder(context), active,
                isEmergency = { EmergencyNumbers.isEmergency(context, it) },
                copyTranslations = copyTranslations,
                onFailed = { threadId -> if (active()) events.sendFailed(threadId) },
            )
            lateinit var transport: SmsTransport
            val incoming = SmsIncoming(context, inbox, store, downloads, sims) { threadId, key -> transport.arrived(threadId, key) }
            transport = SmsTransport(context, Parts(inbox, sender, incoming, downloads, sims), events, scope, enterSmsMode)
            return transport
        }
    }
}
