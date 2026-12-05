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
     * SMS mode came on ([SmsModeEntries]): in a process that started in it, or [afterRoleLoss], when the role came back
     * (the user gave it away and took it back, from onboarding too). Messages left sending are marked failed, with
     * Retry ([StuckSends.cutoff]): after the role came back, all of them, since nothing could finish them meanwhile
     * (Transmit can't write without the role, so their results went unrecorded); otherwise only ones too old to still
     * be on their way, and again a little later. MMS waiting to download are fetched, and, once per process, old PDU
     * files cleared.
     */
    fun entered(afterRoleLoss: Boolean) {
        val first = started.compareAndSet(false, true)
        val now = System.currentTimeMillis()
        scope.launch {
            runCatching {
                if (first) {
                    PduFiles.sweep(context)
                    // Ready before the first group MMS: the user's own number is never one of its people.
                    if (active(context)) parts.sims.ownNumbers()
                }
                val failed = parts.sender.failStuck(StuckSends.cutoff(now, afterRoleLoss))
                if (failed > 0) Log.i(TAG, "Marked $failed messages left sending as failed")
                resumeDownloads()
                delay(StuckSends.GRACE_MS)
                parts.sender.failStuck(StuckSends.cutoff(System.currentTimeMillis(), afterRoleLoss = false))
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

/** When a message still in the outbox counts as stuck: its result will never come, so it shows as failed, with Retry. */
internal object StuckSends {
    /** How long a send may take before it counts as stuck: results come within seconds. */
    const val GRACE_MS = 3 * 60_000L

    /**
     * Messages still sending from before this are stuck. [afterRoleLoss]: SMS mode came back, so everything from before
     * [now] (a result that does come later still marks it sent, see [SmsSender.onSmsSent]).
     */
    fun cutoff(now: Long, afterRoleLoss: Boolean): Long = if (afterRoleLoss) now else now - GRACE_MS
}

/** Tells SMS mode's entries apart, from the app's modes in order: the first in a process, or a return after another. */
internal class SmsModeEntries {
    enum class Entry { FIRST, RETURN }

    private var last: Boolean? = null

    /** The mode is now SMS ([sms]) or another: the entry this is, or null when it isn't one. */
    fun next(sms: Boolean): Entry? {
        val before = last
        last = sms
        return when {
            !sms || before == true -> null
            before == null -> Entry.FIRST
            else -> Entry.RETURN
        }
    }
}
