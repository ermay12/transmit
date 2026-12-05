package app.transmit.sms

import android.content.Context
import android.net.Uri
import app.transmit.messaging.Capabilities
import app.transmit.messaging.Conversation
import app.transmit.messaging.LinkState
import app.transmit.messaging.Message
import app.transmit.messaging.OutgoingAttachment
import app.transmit.messaging.Reactions
import app.transmit.messaging.SendResult
import app.transmit.messaging.Transport
import app.transmit.messaging.TransportEvents
import app.transmit.messaging.TransportException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow

/**
 * SMS mode: the phone's own SMS/MMS (`content://sms`, `content://mms`), with Transmit as the default SMS app. The
 * app builds its workspace from this the first time SMS mode is in use ([app.transmit.transport.LiveWorkspace]).
 *
 * NOT BUILT YET: this stub reads nothing and sends nothing, and Transmit can't hold the SMS role until the manifest
 * declares what the role requires. The plan (docs/product/sms-mode.md, "SMS mode: default-SMS-app duties") is to bring
 * back the Nov 14–16 build's `telephony/` package (`git show 7f94b97:app/src/main/java/app/transmit/telephony/…`) as
 * `SmsInbox` / `SmsSender` here, beside `gm/`, and bundle them the way [app.transmit.gm.GmTransport] does:
 * - keys "s<id>" (SMS) and "m<id>" (MMS), never "g…"; thread ids are the provider's, which stay below Google
 *   Messages' offset ([app.transmit.gm.GmMapping.threadId]);
 * - [changes] from a ContentObserver on `content://mms-sms/`; reactions as tapback text ([Reactions]);
 * - receivers write to the provider first, then call [events] ([TransportEvents.incoming] alerts and translates);
 * - stop cleanly when the role goes: no provider writes and no notifications once the mode isn't SMS.
 */
class SmsTransport(
    @Suppress("unused") private val context: Context,
    @Suppress("unused") private val events: TransportEvents,
) : Transport {
    override val capabilities = CAPABILITIES

    // ---- Link: up for as long as SMS mode lasts (losing the role changes the mode instead) ---------

    override val connection: StateFlow<LinkState> = MutableStateFlow(LinkState.Connected())
    override val synced: StateFlow<Boolean> = MutableStateFlow(true)
    override fun useHere() = Unit

    // ---- Inbox ------------------------------------------------------------------------------------

    override fun canRead(): Boolean = false
    override val changes: Flow<Unit> = emptyFlow()
    override suspend fun conversations(limit: Int): List<Conversation> = emptyList()
    override suspend fun groupPhotoForThread(threadId: Long): Uri? = null
    override suspend fun recipientsForThread(threadId: Long): List<String> = emptyList()
    override suspend fun threadIdFor(recipients: Collection<String>): Long = throw notBuilt()
    override suspend fun messages(threadId: Long, limit: Int, beforeMs: Long?): List<Message> = emptyList()
    override suspend fun message(key: String): Message? = null
    override fun requestOlder(threadId: Long): Boolean = false
    override suspend fun reactionTarget(threadId: Long, reactionDate: Long, r: Reactions.Parsed): Message? = null
    override suspend fun unreadIncoming(threadId: Long, limit: Int): List<Message> = emptyList()
    override suspend fun unreadThreadIds(): Set<Long> = emptySet()
    override suspend fun markThreadRead(threadId: Long) = Unit
    override suspend fun deleteMessage(m: Message) = Unit
    override suspend fun deleteThread(threadId: Long) = Unit
    override suspend fun download(m: Message): Unit = throw notBuilt()
    override fun simLabel(subId: Int): String? = null

    // ---- Outbox -----------------------------------------------------------------------------------

    override suspend fun sendToThread(
        threadId: Long,
        text: String,
        attachments: List<OutgoingAttachment>,
        replyTo: String?,
        prepare: suspend (key: String) -> Unit,
    ): SendResult = throw notBuilt()

    override suspend fun retry(message: Message): SendResult? = null
    override suspend fun react(message: Message, emoji: String): Unit = throw notBuilt()

    private fun notBuilt() = TransportException("SMS isn't available in this version")

    companion object {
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
    }
}
