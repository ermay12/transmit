package app.transmit.sms

import android.app.Activity
import android.app.PendingIntent
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Telephony
import android.telephony.SmsMessage
import android.util.Log
import app.transmit.messaging.AttachmentTooLargeException
import app.transmit.messaging.Message
import app.transmit.messaging.MessageKind
import app.transmit.messaging.OutgoingAttachment
import app.transmit.messaging.Outbox
import app.transmit.messaging.Reactions
import app.transmit.messaging.SendResult
import app.transmit.messaging.TransportException
import app.transmit.sms.pdu.MmsPart
import app.transmit.sms.pdu.MmsValues
import app.transmit.sms.pdu.PduComposer
import app.transmit.sms.pdu.PduParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.random.Random

/**
 * Sends SMS and MMS from the phone's own SIM: one SMS (in parts when long), one MMS for pictures and groups, and an SMS
 * to each person where the carrier has no group MMS. Each message is in the store (outbox) before it goes, so it shows
 * at once; [SmsStatusReceiver] and [MmsStatusReceiver] move it to sent, delivered or failed. Nothing here is gated by
 * the plan or translation, and a text to an emergency number always goes as SMS ([SendPlan]).
 */
internal class SmsSender(
    private val context: Context,
    private val inbox: SmsInbox,
    private val sims: SimCards,
    private val mmsStore: MmsStore,
    private val encoder: MediaEncoder,
    private val active: () -> Boolean,
    private val isEmergency: (String) -> Boolean,
    private val deliveryReports: suspend () -> Boolean,
    private val copyTranslations: suspend (from: String, to: String) -> Unit,
    private val onFailed: suspend (threadId: Long) -> Unit,
) : Outbox {
    private val resolver get() = context.contentResolver

    private fun requireActive() {
        if (!active()) throw TransportException("Transmit isn't your texting app now, so it can't send texts")
    }

    override suspend fun sendToThread(
        threadId: Long,
        text: String,
        attachments: List<OutgoingAttachment>,
        replyTo: String?,
        prepare: suspend (key: String) -> Unit,
    ): SendResult = withContext(Dispatchers.IO) {
        requireActive()
        val recipients = inbox.recipientsOf(threadId).ifEmpty { throw TransportException("This conversation has no one to send to") }
        val lastSub = inbox.load(threadId, 1, beforeMs = null).firstOrNull()?.subId
        send(threadId, recipients, text, attachments, sims.sendingSubId(lastSub), prepare)
    }

    /** A text to [recipients] from outside a chat ("Respond via message" from an incoming call). */
    suspend fun sendTo(recipients: List<String>, text: String): SendResult = withContext(Dispatchers.IO) {
        requireActive()
        val threadId = inbox.threadIdOf(recipients)
        send(threadId, inbox.recipientsOf(threadId).ifEmpty { recipients }, text, emptyList(), sims.defaultSmsSubId()) {}
    }

    private suspend fun send(
        threadId: Long,
        recipients: List<String>,
        text: String,
        attachments: List<OutgoingAttachment>,
        subId: Int,
        prepare: suspend (key: String) -> Unit,
    ): SendResult {
        val body = text.trim()
        if (body.isEmpty() && attachments.isEmpty()) throw TransportException("Nothing to send")
        val emergency = recipients.any(isEmergency)
        val limits = sims.mmsLimits(subId)
        val smsParts = if (body.isEmpty()) 0 else runCatching { sims.smsManager(subId).divideMessage(body).size }.getOrDefault(1)
        return when (SendPlan.way(recipients.size, attachments.size, smsParts, limits, emergency)) {
            SendPlan.Way.SMS -> {
                if (body.isEmpty()) return sendMms(threadId, recipients, "", attachments, subId, limits, prepare)
                val key = sendSms(threadId, recipients.single(), body, subId, prepare)
                // To an emergency number the words go first, as SMS, and pictures after.
                if (attachments.isNotEmpty()) runCatching { sendMms(threadId, recipients, "", attachments, subId, limits) {} }
                SendResult(threadId, key)
            }
            SendPlan.Way.SMS_EACH -> {
                var first: String? = null
                if (body.isNotEmpty()) for (r in recipients) {
                    val key = sendSms(threadId, r, body, subId) { k -> if (first == null) prepare(k) }
                    if (first == null) first = key
                }
                if (attachments.isNotEmpty()) {
                    val r = runCatching { sendMms(threadId, recipients, "", attachments, subId, limits) { k -> if (first == null) prepare(k) } }
                    if (first == null) first = r.getOrThrow().key
                }
                SendResult(threadId, first!!)
            }
            SendPlan.Way.MMS -> sendMms(threadId, recipients, body, attachments, subId, limits, prepare)
        }
    }

    // ---- SMS -------------------------------------------------------------------------------------

    private suspend fun sendSms(threadId: Long, address: String, body: String, subId: Int, prepare: suspend (String) -> Unit): String {
        val now = System.currentTimeMillis()
        val values = ContentValues().apply {
            put(Telephony.Sms.ADDRESS, address)
            put(Telephony.Sms.BODY, body)
            put(Telephony.Sms.DATE, now)
            put(Telephony.Sms.DATE_SENT, now)
            put(Telephony.Sms.READ, 1)
            put(Telephony.Sms.SEEN, 1)
            put(Telephony.Sms.TYPE, SmsMapping.SMS_OUTBOX)
            put(Telephony.Sms.THREAD_ID, threadId)
            put(Telephony.Sms.SUBSCRIPTION_ID, subId)
            put(Telephony.Sms.STATUS, SmsMapping.SMS_STATUS_NONE)
        }
        val uri = runCatching { resolver.insert(Telephony.Sms.CONTENT_URI, values) }.getOrNull()
            ?: throw TransportException("Couldn't save the message to the phone")
        val key = SmsMapping.smsKey(ContentUris.parseId(uri))
        // Before it goes, so a translation kept with it is there when it shows as sent.
        runCatching { prepare(key) }.onFailure { Log.w(TAG, "Preparing $key failed", it) }
        dispatchSms(uri, threadId, address, body, subId)
        return key
    }

    private suspend fun dispatchSms(uri: Uri, threadId: Long, address: String, body: String, subId: Int) {
        try {
            val sms = sims.smsManager(subId)
            val parts = sms.divideMessage(body)
            val wantDelivery = deliveryReports()
            val sent = ArrayList<PendingIntent>()
            val delivered = if (wantDelivery) ArrayList<PendingIntent>() else null
            parts.indices.forEach { i ->
                sent += smsStatusIntent(SmsStatusReceiver.ACTION_SENT, uri, threadId, i, parts.size)
                delivered?.add(smsStatusIntent(SmsStatusReceiver.ACTION_DELIVERED, uri, threadId, i, parts.size))
            }
            if (parts.size <= 1) sms.sendTextMessage(address, null, body, sent.first(), delivered?.first())
            else sms.sendMultipartTextMessage(address, null, parts, sent, delivered)
        } catch (e: Exception) {
            Log.e(TAG, "SMS didn't go", e)
            markSmsFailed(uri, error = 1)
            onFailed(threadId)
        }
    }

    private fun smsStatusIntent(action: String, uri: Uri, threadId: Long, part: Int, count: Int): PendingIntent {
        val intent = Intent(context, SmsStatusReceiver::class.java)
            .setAction(action)
            .setData(uri.buildUpon().fragment(part.toString()).build())
            .putExtra(SmsStatusReceiver.EXTRA_PART, part)
            .putExtra(SmsStatusReceiver.EXTRA_COUNT, count)
            .putExtra(SmsStatusReceiver.EXTRA_THREAD, threadId)
        // Mutable: Android adds the result's details (errorCode, the status report's pdu).
        return PendingIntent.getBroadcast(context, PduFiles.nextRequestCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
    }

    private fun markSmsFailed(uri: Uri, error: Int) {
        val values = ContentValues().apply {
            put(Telephony.Sms.TYPE, SmsMapping.SMS_FAILED)
            put(Telephony.Sms.ERROR_CODE, error)
        }
        runCatching { resolver.update(uri, values, null, null) }
    }

    /** Part [part] of [count] of the SMS at [uri] went ([ok]) or didn't. */
    suspend fun onSmsSent(uri: Uri, threadId: Long, part: Int, count: Int, ok: Boolean, error: Int) = withContext(Dispatchers.IO) {
        // After the role went, the store is the new texting app's; its failures aren't Transmit's to report.
        if (!active()) return@withContext
        if (ok) {
            if (part != count - 1) return@withContext
            val values = ContentValues().apply {
                put(Telephony.Sms.TYPE, SmsMapping.SMS_SENT)
                put(Telephony.Sms.ERROR_CODE, 0)
            }
            // Not over a part the radio refused; a message marked failed only for being left in the outbox recovers.
            runCatching {
                resolver.update(
                    uri, values,
                    "${Telephony.Sms.TYPE}!=${SmsMapping.SMS_FAILED} OR ${Telephony.Sms.ERROR_CODE}=${SmsMapping.ERROR_LEFT_IN_OUTBOX}", null,
                )
            }
        } else {
            Log.w(TAG, "SMS part $part of $count failed: $error")
            markSmsFailed(uri, error)
            onFailed(threadId)
        }
    }

    /** A status report for part [part] of [count] of the SMS at [uri]. */
    suspend fun onSmsDelivered(uri: Uri, part: Int, count: Int, pdu: ByteArray, format: String?) = withContext(Dispatchers.IO) {
        if (!active()) return@withContext
        val status = runCatching { SmsMessage.createFromPdu(pdu, format)?.status }.getOrNull() ?: return@withContext
        val mapped = when {
            status == 0 -> SmsMapping.SMS_STATUS_COMPLETE
            status >= 0x40 -> SmsMapping.SMS_STATUS_FAILED
            else -> SmsMapping.SMS_STATUS_PENDING
        }
        // Delivered once the last part is; any part's failure counts.
        if (mapped != SmsMapping.SMS_STATUS_COMPLETE || part == count - 1) {
            runCatching { resolver.update(uri, ContentValues().apply { put(Telephony.Sms.STATUS, mapped) }, null, null) }
        }
    }

    // ---- MMS -------------------------------------------------------------------------------------

    private suspend fun sendMms(
        threadId: Long,
        recipients: List<String>,
        text: String,
        attachments: List<OutgoingAttachment>,
        subId: Int,
        limits: MmsLimits,
        prepare: suspend (String) -> Unit,
    ): SendResult {
        if (!limits.mmsEnabled) throw TransportException("Your carrier doesn't allow picture or group messages")
        if (recipients.size > limits.recipientLimit) {
            throw TransportException("Your carrier allows at most ${limits.recipientLimit} people in a group message")
        }
        val textBytes = text.toByteArray(Charsets.UTF_8)
        val perItem = SendPlan.bytesPerAttachment(limits.maxBytes, textBytes.size, attachments.size)
        val parts = ArrayList<MmsPart>()
        attachments.forEachIndexed { i, a ->
            val e = encoder.encode(a, perItem, i)
            parts += MmsPart(e.mimeType, e.bytes, name = e.name, contentId = "<${e.name}>", contentLocation = e.name)
        }
        if (text.isNotBlank()) {
            parts += MmsPart("text/plain", textBytes, name = "text_0.txt", contentId = "<text_0>", contentLocation = "text_0.txt", charset = MmsValues.CHARSET_UTF8)
        }
        parts.add(0, smil(parts))
        val transactionId = "T" + java.lang.Long.toHexString(System.currentTimeMillis()) + Random.nextInt(0x1000, 0xFFFF).toString(16)
        val now = System.currentTimeMillis() / 1000
        val pdu = PduComposer.sendRequest(transactionId, recipients, parts, now)
        if (pdu.size > limits.maxBytes) {
            throw AttachmentTooLargeException(attachments.lastOrNull()?.name ?: "This message", limits.maxBytes)
        }
        val uri = runCatching { mmsStore.insertOutgoing(threadId, recipients, parts, transactionId, subId, now, pdu.size.toLong()) }
            .getOrElse { throw TransportException("Couldn't save the message to the phone", it) }
        val key = SmsMapping.mmsKey(ContentUris.parseId(uri))
        runCatching { prepare(key) }.onFailure { Log.w(TAG, "Preparing $key failed", it) }
        dispatchMms(uri, threadId, pdu, subId)
        return SendResult(threadId, key)
    }

    private suspend fun dispatchMms(uri: Uri, threadId: Long, pdu: ByteArray, subId: Int) {
        try {
            val file = PduFiles.create(context, "send-${ContentUris.parseId(uri)}")
            file.writeBytes(pdu)
            val contentUri = PduFiles.uri(context, file)
            PduFiles.grantToMmsService(context, contentUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val intent = Intent(context, MmsStatusReceiver::class.java)
                .setAction(MmsStatusReceiver.ACTION_SENT)
                .setData(uri)
                .putExtra(MmsStatusReceiver.EXTRA_FILE, file.absolutePath)
                .putExtra(MmsStatusReceiver.EXTRA_THREAD, threadId)
            val pi = PendingIntent.getBroadcast(context, PduFiles.nextRequestCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            sims.smsManager(subId).sendMultimediaMessage(context, contentUri, null, null, pi)
        } catch (e: Exception) {
            Log.e(TAG, "MMS didn't go", e)
            mmsStore.setBox(uri, SmsMapping.MMS_FAILED)
            onFailed(threadId)
        }
    }

    /** The MMS at [uri] went ([result] OK and the MMSC's M-Send.conf says so) or didn't. */
    suspend fun onMmsSent(uri: Uri, threadId: Long, result: Int, conf: ByteArray?) = withContext(Dispatchers.IO) {
        if (!active()) return@withContext
        val parsed = conf?.let { runCatching { PduParser.parse(it) }.getOrNull() }
        val ok = result == Activity.RESULT_OK && (parsed?.responseStatus ?: MmsValues.RESPONSE_STATUS_OK) == MmsValues.RESPONSE_STATUS_OK
        if (!ok) Log.w(TAG, "MMS failed: result=$result status=${parsed?.responseStatus}")
        mmsStore.setBox(uri, if (ok) SmsMapping.MMS_SENT else SmsMapping.MMS_FAILED, messageId = parsed?.messageId, responseStatus = parsed?.responseStatus)
        if (!ok) onFailed(threadId)
    }

    private fun smil(parts: List<MmsPart>): MmsPart {
        val body = StringBuilder()
        parts.forEach { p ->
            val (tag, region) = when {
                p.contentType.startsWith("image/") -> "img" to "Image"
                p.contentType.startsWith("video/") -> "video" to "Image"
                p.contentType.startsWith("audio/") -> "audio" to "Image"
                p.isText -> "text" to "Text"
                else -> "ref" to "Image"
            }
            body.append("<par dur=\"5000ms\"><$tag src=\"${p.contentLocation}\" region=\"$region\"/></par>")
        }
        val smil = "<smil><head><layout><root-layout/>" +
            "<region id=\"Image\" fit=\"meet\" top=\"0\" left=\"0\" height=\"80%\" width=\"100%\"/>" +
            "<region id=\"Text\" top=\"80%\" left=\"0\" height=\"20%\" width=\"100%\"/>" +
            "</layout></head><body>$body</body></smil>"
        return MmsPart("application/smil", smil.toByteArray(), name = "smil.xml", contentId = "<smil>", contentLocation = "smil.xml", charset = MmsValues.CHARSET_UTF8)
    }

    // ---- retry and reactions ------------------------------------------------------------------------

    /** An SMS goes again as it is; an MMS goes as a fresh copy, which keeps the failed one's translation. */
    override suspend fun retry(message: Message): SendResult? = withContext(Dispatchers.IO) {
        requireActive()
        val (mms, id) = SmsMapping.parseKey(message.key) ?: return@withContext null
        if (!mms) {
            val address = message.recipients.firstOrNull() ?: inbox.recipientsOf(message.threadId).firstOrNull() ?: return@withContext null
            val uri = ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, id)
            val values = ContentValues().apply {
                put(Telephony.Sms.TYPE, SmsMapping.SMS_OUTBOX)
                put(Telephony.Sms.DATE, System.currentTimeMillis())
                put(Telephony.Sms.ERROR_CODE, 0)
                put(Telephony.Sms.STATUS, SmsMapping.SMS_STATUS_NONE)
            }
            runCatching { resolver.update(uri, values, null, null) }
            dispatchSms(uri, message.threadId, address, message.body, sims.sendingSubId(message.subId))
            return@withContext SendResult(message.threadId, message.key)
        }
        val keep: suspend (String) -> Unit = { key -> copyTranslations(message.key, key) }
        val recipients = message.recipients.ifEmpty { inbox.recipientsOf(message.threadId) }
        val result = if (message.kind == MessageKind.RCS || message.attachments.isEmpty()) {
            // RCS that Google Messages couldn't send, or a text-only MMS: its words go again in this conversation.
            if (message.body.isBlank()) return@withContext null
            send(message.threadId, inbox.recipientsOf(message.threadId).ifEmpty { recipients }, message.body, emptyList(), sims.sendingSubId(message.subId), keep)
        } else {
            val attachments = message.attachments.map { OutgoingAttachment(it.uri, it.mimeType, it.name) }
            val subId = sims.sendingSubId(message.subId)
            sendMms(message.threadId, recipients, message.body, attachments, subId, sims.mmsLimits(subId), keep)
        }
        runCatching { resolver.delete(ContentUris.withAppendedId(Telephony.Mms.CONTENT_URI, id), null, null) }
        result
    }

    /**
     * Reacts with tapback text, as iPhones and Google Messages do over SMS: `Loved “…”`, or `Removed a heart from “…”`
     * when [emoji] is the user's reaction already. A different emoji replaces theirs (the newer tapback counts).
     */
    override suspend fun react(message: Message, emoji: String) {
        val remove = message.reactions.any { it.mine && it.emoji == emoji }
        val text = Reactions.format(emoji, message.body, targetIsMedia = message.attachments.isNotEmpty(), remove = remove)
        sendToThread(message.threadId, text)
    }

    /**
     * Messages left sending by a process that ended (Android stopped the app mid-send): SMS older than [olderThanMs]
     * still in the outbox or queued, and MMS in the outbox, are marked failed so they show with a retry. A late "sent"
     * still moves such an SMS to sent ([onSmsSent]).
     */
    fun failStuck(olderThanMs: Long): Int {
        if (!active()) return 0
        val cutoff = System.currentTimeMillis() - olderThanMs
        val sms = runCatching {
            resolver.update(
                Telephony.Sms.CONTENT_URI,
                ContentValues().apply {
                    put(Telephony.Sms.TYPE, SmsMapping.SMS_FAILED)
                    put(Telephony.Sms.ERROR_CODE, SmsMapping.ERROR_LEFT_IN_OUTBOX)
                },
                "${Telephony.Sms.TYPE} IN (${SmsMapping.SMS_OUTBOX},${SmsMapping.SMS_QUEUED}) AND ${Telephony.Sms.DATE}<$cutoff", null,
            )
        }.getOrDefault(0)
        val mms = runCatching {
            resolver.update(
                Telephony.Mms.CONTENT_URI,
                ContentValues().apply { put(Telephony.Mms.MESSAGE_BOX, SmsMapping.MMS_FAILED) },
                "${Telephony.Mms.MESSAGE_BOX}=${SmsMapping.MMS_OUTBOX} AND ${Telephony.Mms.DATE}<${cutoff / 1000}", null,
            )
        }.getOrDefault(0)
        return sms + mms
    }

    private companion object {
        const val TAG = "SmsSender"
    }
}
