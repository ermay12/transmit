package app.transmit.sms

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.Telephony
import android.telephony.SmsMessage
import android.util.Log
import app.transmit.sms.pdu.MmsMessageType
import app.transmit.sms.pdu.MmsValues
import app.transmit.sms.pdu.PduParser
import java.io.File

/**
 * Texts arriving while Transmit is the default SMS app. Each is written to the phone's store first, whatever else
 * happens ([storeSms] runs in the receiver itself); only then does [onNew] alert and translate.
 */
internal class SmsIncoming(
    private val context: Context,
    private val inbox: SmsInbox,
    private val mmsStore: MmsStore,
    private val downloads: MmsDownloads,
    private val sims: SimCards,
    private val onNew: suspend (threadId: Long, key: String) -> Unit,
) {
    private val resolver get() = context.contentResolver

    /** An SMS as stored: its conversation and key. */
    data class Stored(val threadId: Long, val key: String)

    /**
     * Writes the SMS of [parts] (one message, in parts as it came) to the inbox. Called in the receiver, before anything
     * else; null only if the store refused it (Transmit isn't the default SMS app).
     */
    fun storeSms(parts: List<SmsMessage>, subId: Int): Stored? {
        val first = parts.firstOrNull() ?: return null
        val address = first.displayOriginatingAddress ?: first.originatingAddress ?: return null
        val body = parts.joinToString("") { it.displayMessageBody ?: it.messageBody.orEmpty() }
        val threadId = runCatching { Telephony.Threads.getOrCreateThreadId(context, address) }.getOrNull()
        val values = ContentValues().apply {
            put(Telephony.Sms.ADDRESS, address)
            put(Telephony.Sms.BODY, body)
            put(Telephony.Sms.DATE, System.currentTimeMillis())
            put(Telephony.Sms.DATE_SENT, first.timestampMillis)
            put(Telephony.Sms.READ, 0)
            put(Telephony.Sms.SEEN, 0)
            put(Telephony.Sms.TYPE, SmsMapping.SMS_INBOX)
            put(Telephony.Sms.PROTOCOL, first.protocolIdentifier)
            put(Telephony.Sms.REPLY_PATH_PRESENT, if (first.isReplyPathPresent) 1 else 0)
            first.serviceCenterAddress?.let { put(Telephony.Sms.SERVICE_CENTER, it) }
            if (subId >= 0) put(Telephony.Sms.SUBSCRIPTION_ID, subId)
            // Left out, the store works the conversation out from the address itself.
            threadId?.let { put(Telephony.Sms.THREAD_ID, it) }
        }
        val uri = runCatching { resolver.insert(Telephony.Sms.Inbox.CONTENT_URI, values) }
            .onFailure { Log.e(TAG, "Couldn't store an incoming SMS", it) }.getOrNull() ?: return null
        val id = ContentUris.parseId(uri)
        val thread = threadId ?: inbox.query(uri, arrayOf(Telephony.Sms.THREAD_ID), null, null, null)?.use { c -> if (c.moveToFirst()) c.getLong(0) else null }
            ?: return null
        return Stored(thread, SmsMapping.smsKey(id))
    }

    /** An MMS was announced (M-Notification.ind): it's stored as "downloading" and downloaded. */
    suspend fun onWapPush(data: ByteArray, subId: Int) {
        val pdu = runCatching { PduParser.parse(data) }.getOrElse {
            Log.w(TAG, "Unreadable WAP push", it)
            return
        }
        if (pdu.messageType != MmsMessageType.NOTIFICATION_IND) {
            // Delivery and read reports aren't shown.
            Log.i(TAG, "Ignoring MMS PDU type ${pdu.messageType}")
            return
        }
        val location = pdu.contentLocation ?: return
        if (mmsStore.findByLocation(location) != null) return // the carrier sent the same push again
        val from = pdu.from
        if (from != null && inbox.isBlocked(from)) return
        // Its people aren't known until it's downloaded; the sender's conversation holds it meanwhile.
        val threadId = runCatching { inbox.threadIdOf(listOf(from ?: UNKNOWN_SENDER)) }.getOrNull() ?: return
        val uri = mmsStore.insertNotification(pdu, threadId, subId) ?: return
        downloads.start(ContentUris.parseId(uri), location, pdu.transactionId, subId)
    }

    /**
     * Android's MMS service finished downloading notification [notificationUri] into [file]. The MMS replaces the
     * notification, in the conversation of its people without the user (a group MMS goes to the group's), the MMSC is
     * told it arrived, and [onNew] alerts. A failed download keeps the notification and is tried again later.
     */
    suspend fun onMmsDownloaded(notificationUri: Uri, file: File?, subId: Int, transactionId: String?, location: String?, attempt: Int, success: Boolean) {
        val rowId = ContentUris.parseId(notificationUri)
        downloads.finished(rowId)
        val bytes = file?.takeIf { success && it.exists() && it.length() > 0 }?.readBytes()
        val pdu = bytes?.let { runCatching { PduParser.parse(it) }.onFailure { e -> Log.w(TAG, "Unreadable M-Retrieve.conf", e) }.getOrNull() }
        val retrieved = pdu != null && pdu.messageType == MmsMessageType.RETRIEVE_CONF &&
            (pdu.retrieveStatus == null || pdu.retrieveStatus == MmsValues.RETRIEVE_STATUS_OK)
        if (pdu == null || !retrieved) {
            Log.w(TAG, "MMS download failed (success=$success, attempt $attempt)")
            mmsStore.setDownloadFailed(notificationUri)
            MmsDownloads.scheduleRetry(context, rowId, attempt)
            return
        }
        val own = sims.ownNumbers()
        val others = SmsMapping.others(pdu.from, pdu.to, pdu.cc, own, inbox.threadMemberKeys())
        others.learned?.let(sims::learnOwnNumber)
        val threadId = others.addresses.takeIf { it.isNotEmpty() }?.let { runCatching { inbox.threadIdOf(it) }.getOrNull() }
            ?: mmsStore.threadIdOf(notificationUri)
        val notified = transactionId ?: inbox.transactionIdOf(rowId)
        val uri = mmsStore.insertRetrieved(pdu, threadId, subId, System.currentTimeMillis() / 1000)
        mmsStore.delete(notificationUri)
        downloads.acknowledge(notified, pdu.transactionId, subId)
        onNew(threadId, SmsMapping.mmsKey(ContentUris.parseId(uri)))
    }

    private companion object {
        const val TAG = "SmsIncoming"
        const val UNKNOWN_SENDER = "Unknown"
    }
}
