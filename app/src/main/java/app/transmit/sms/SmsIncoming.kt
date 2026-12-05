package app.transmit.sms

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.Telephony
import android.telephony.SmsMessage
import android.util.Log
import app.transmit.messaging.PhoneNumbers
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

    /** One arrival at a time, and each MMS stored once, however often the carrier announces it. */
    private val arrivals = MmsArrivals(mmsStore)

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
        val now = System.currentTimeMillis()
        val values = ContentValues().apply {
            put(Telephony.Sms.ADDRESS, address)
            put(Telephony.Sms.BODY, body)
            put(Telephony.Sms.DATE, now)
            put(Telephony.Sms.DATE_SENT, first.timestampMillis)
            put(Telephony.Sms.READ, 0)
            put(Telephony.Sms.SEEN, 0)
            put(Telephony.Sms.TYPE, SmsMapping.SMS_INBOX)
            // Some phones' stores default this to -1 (seen on a Pixel), which would read as an error.
            put(Telephony.Sms.ERROR_CODE, 0)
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
        // Whoever texts isn't the user: a number learned as theirs that sends is someone else's.
        runCatching { sims.reviseLearned { !PhoneNumbers.same(it, address) } }
        val thread = threadId ?: inbox.query(uri, arrayOf(Telephony.Sms.THREAD_ID), null, null, null)?.use { c -> if (c.moveToFirst()) c.getLong(0) else null }
            ?: return null
        return Stored(thread, SmsMapping.smsKey(id, now))
    }

    /**
     * An MMS was announced (M-Notification.ind): it's stored as "downloading" and downloaded, once, however often the
     * carrier announces it ([MmsArrivals]).
     */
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
        val location = pdu.contentLocation?.takeIf { it.isNotBlank() } ?: return
        val from = pdu.from
        if (from != null && inbox.isBlocked(from)) return
        // Null when the carrier sent the same push again: its notice, or the MMS it became, is stored already.
        val uri = arrivals.notice(location) {
            // Its people aren't known until it's downloaded; the sender's conversation holds it meanwhile.
            val threadId = runCatching { inbox.threadIdOf(listOf(from ?: UNKNOWN_SENDER)) }.getOrNull() ?: return@notice null
            mmsStore.insertNotification(pdu, threadId, subId)
        }
        if (uri == null) {
            Log.i(TAG, "MMS notice already stored")
            return
        }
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
        val existing = inbox.threadMemberKeys()
        val isContact = inbox::isContact
        // A number learned as the user's that turned out to be someone else's goes: a contact now, the person of a
        // 1:1 conversation, or this MMS's sender.
        sims.reviseLearned { n -> OwnNumbers.learnable(n, isContact, existing) && pdu.from?.let { PhoneNumbers.same(it, n) } != true }
        val others = SmsMapping.others(pdu.from, pdu.to, pdu.cc, sims.ownNumbers(), existing, isContact)
        others.learned?.let { sims.learnOwnNumber(it, subId) }
        val threadId = others.addresses.takeIf { it.isNotEmpty() }?.let { runCatching { inbox.threadIdOf(it) }.getOrNull() }
            ?: mmsStore.threadIdOf(notificationUri)
        // Read before the notification row goes.
        val notified = transactionId ?: inbox.transactionIdOf(rowId)
        val contentLocation = location ?: inbox.mmsRow(rowId)?.contentLocation
        val received = System.currentTimeMillis() / 1000
        // Null when this MMS is stored already (a notice that came twice, both downloaded): only the notice goes.
        val uri = arrivals.retrieved(pdu.messageId, contentLocation) {
            mmsStore.insertRetrieved(pdu, threadId, subId, received, contentLocation).also { mmsStore.delete(notificationUri) }
        }
        if (uri == null) mmsStore.delete(notificationUri)
        // Acknowledged either way, so the MMSC stops offering it.
        downloads.acknowledge(notified, pdu.transactionId, contentLocation, subId)
        if (uri == null) {
            Log.i(TAG, "Downloaded MMS already stored; not shown twice")
            return
        }
        onNew(threadId, SmsMapping.mmsKey(ContentUris.parseId(uri), received))
    }

    private companion object {
        const val TAG = "SmsIncoming"
        const val UNKNOWN_SENDER = "Unknown"
    }
}
