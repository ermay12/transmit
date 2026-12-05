package app.transmit.sms

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.Telephony
import android.util.Log
import app.transmit.sms.pdu.MmsAddrType
import app.transmit.sms.pdu.MmsPart
import app.transmit.sms.pdu.MmsPdu
import app.transmit.sms.pdu.MmsValues

/** Writes MMS rows (pdu, parts, addresses) to the phone's MMS store, the way Android's own PduPersister lays them out. */
internal class MmsStore(private val context: Context) : MmsArrivals.Store {
    private val resolver get() = context.contentResolver

    /** An MMS the user is sending, in the outbox until the carrier takes it. */
    fun insertOutgoing(
        threadId: Long,
        recipients: List<String>,
        parts: List<MmsPart>,
        transactionId: String,
        subId: Int,
        dateSeconds: Long,
        sizeBytes: Long,
    ): Uri {
        val values = baseValues(threadId, dateSeconds, subId).apply {
            put(Telephony.Mms.DATE_SENT, dateSeconds)
            put(Telephony.Mms.MESSAGE_BOX, SmsMapping.MMS_OUTBOX)
            put(Telephony.Mms.READ, 1)
            put(Telephony.Mms.SEEN, 1)
            put(Telephony.Mms.MESSAGE_TYPE, 0x80) // M-Send.req
            put(Telephony.Mms.TRANSACTION_ID, transactionId)
            put(Telephony.Mms.MESSAGE_SIZE, sizeBytes)
            put(Telephony.Mms.TEXT_ONLY, if (parts.all { it.isText || it.isSmil }) 1 else 0)
        }
        val uri = resolver.insert(Telephony.Mms.CONTENT_URI, values) ?: error("The message store refused the MMS")
        val id = ContentUris.parseId(uri)
        insertParts(id, parts)
        insertAddress(id, SimCards.INSERT_ADDRESS_TOKEN, MmsAddrType.FROM)
        recipients.forEach { insertAddress(id, it, MmsAddrType.TO) }
        return uri
    }

    /** An M-Notification.ind not downloaded yet: it shows as "downloading" until the MMS itself replaces it. */
    fun insertNotification(pdu: MmsPdu, threadId: Long, subId: Int): Uri? {
        val now = System.currentTimeMillis() / 1000
        val values = baseValues(threadId, now, subId).apply {
            put(Telephony.Mms.DATE_SENT, pdu.date ?: now)
            put(Telephony.Mms.MESSAGE_BOX, SmsMapping.MMS_INBOX)
            put(Telephony.Mms.READ, 0)
            put(Telephony.Mms.SEEN, 0)
            put(Telephony.Mms.MESSAGE_TYPE, SmsMapping.MMS_TYPE_NOTIFICATION)
            put(Telephony.Mms.TRANSACTION_ID, pdu.transactionId)
            put(Telephony.Mms.CONTENT_LOCATION, pdu.contentLocation)
            put(Telephony.Mms.MESSAGE_SIZE, pdu.messageSize ?: 0)
            val exp = pdu.expiry ?: 0
            put(Telephony.Mms.EXPIRY, if (pdu.expiryRelative) now + exp else exp)
            pdu.subject?.let { putSubject(this, it) }
        }
        val uri = resolver.insert(Telephony.Mms.CONTENT_URI, values) ?: return null
        pdu.from?.let { insertAddress(ContentUris.parseId(uri), it, MmsAddrType.FROM) }
        return uri
    }

    /**
     * A downloaded MMS (M-Retrieve.conf), in the inbox, unread. It keeps its notice's [contentLocation], as AOSP's
     * RetrieveTransaction does, so the same notice coming again finds it ([MmsArrivals]).
     */
    fun insertRetrieved(pdu: MmsPdu, threadId: Long, subId: Int, receivedSeconds: Long, contentLocation: String?): Uri {
        val values = baseValues(threadId, receivedSeconds, subId).apply {
            put(Telephony.Mms.DATE_SENT, pdu.date ?: receivedSeconds)
            put(Telephony.Mms.MESSAGE_BOX, SmsMapping.MMS_INBOX)
            put(Telephony.Mms.READ, 0)
            put(Telephony.Mms.SEEN, 0)
            put(Telephony.Mms.MESSAGE_TYPE, MMS_TYPE_RETRIEVE_CONF)
            put(Telephony.Mms.TRANSACTION_ID, pdu.transactionId)
            put(Telephony.Mms.MESSAGE_ID, pdu.messageId)
            contentLocation?.takeIf { it.isNotBlank() }?.let { put(Telephony.Mms.CONTENT_LOCATION, it) }
            put(Telephony.Mms.MESSAGE_SIZE, pdu.parts.sumOf { it.data.size }.toLong())
            put(Telephony.Mms.TEXT_ONLY, if (pdu.parts.all { it.isText || it.isSmil }) 1 else 0)
            pdu.subject?.let { putSubject(this, it) }
        }
        val uri = resolver.insert(Telephony.Mms.CONTENT_URI, values) ?: error("The message store refused the MMS")
        val id = ContentUris.parseId(uri)
        insertParts(id, pdu.parts)
        pdu.from?.let { insertAddress(id, it, MmsAddrType.FROM) }
        pdu.to.forEach { insertAddress(id, it, MmsAddrType.TO) }
        pdu.cc.forEach { insertAddress(id, it, MmsAddrType.CC) }
        return uri
    }

    fun setBox(uri: Uri, box: Int, messageId: String? = null, responseStatus: Int? = null) {
        val values = ContentValues().apply {
            put(Telephony.Mms.MESSAGE_BOX, box)
            messageId?.let { put(Telephony.Mms.MESSAGE_ID, it) }
            responseStatus?.let { put(Telephony.Mms.RESPONSE_STATUS, it) }
        }
        runCatching { resolver.update(uri, values, null, null) }.onFailure { Log.w(TAG, "MMS box update failed", it) }
    }

    /** The download of notification [uri] failed: it stays, for a retry or a tap ("Tap to download"). */
    fun setDownloadFailed(uri: Uri) {
        val values = ContentValues().apply { put(Telephony.Mms.STATUS, STATUS_DOWNLOAD_FAILED) }
        runCatching { resolver.update(uri, values, null, null) }
    }

    fun delete(uri: Uri) {
        runCatching { resolver.delete(uri, null, null) }
    }

    /**
     * The row already stored for [contentLocation], the notice's or the downloaded MMS's: the carrier sent the same
     * push again.
     */
    fun findByLocation(contentLocation: String?): Uri? {
        if (contentLocation.isNullOrBlank()) return null
        return firstId("${Telephony.Mms.CONTENT_LOCATION}=?", arrayOf(contentLocation))
    }

    override fun hasLocation(location: String): Boolean = findByLocation(location) != null

    override fun hasRetrieved(messageId: String?, location: String?): Boolean {
        val match = listOfNotNull(
            messageId?.let { "${Telephony.Mms.MESSAGE_ID}=?" to it },
            location?.let { "${Telephony.Mms.CONTENT_LOCATION}=?" to it },
        )
        if (match.isEmpty()) return false
        val selection = "${Telephony.Mms.MESSAGE_TYPE}=$MMS_TYPE_RETRIEVE_CONF AND (${match.joinToString(" OR ") { it.first }})"
        return firstId(selection, match.map { it.second }.toTypedArray()) != null
    }

    private fun firstId(selection: String, args: Array<String>): Uri? = runCatching {
        resolver.query(Telephony.Mms.CONTENT_URI, arrayOf(Telephony.Mms._ID), selection, args, null)
            ?.use { c -> if (c.moveToFirst()) ContentUris.withAppendedId(Telephony.Mms.CONTENT_URI, c.getLong(0)) else null }
    }.getOrNull()

    fun threadIdOf(uri: Uri): Long = runCatching {
        resolver.query(uri, arrayOf(Telephony.Mms.THREAD_ID), null, null, null)?.use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
    }.getOrNull() ?: 0L

    private fun baseValues(threadId: Long, dateSeconds: Long, subId: Int) = ContentValues().apply {
        put(Telephony.Mms.THREAD_ID, threadId)
        put(Telephony.Mms.DATE, dateSeconds)
        put(Telephony.Mms.MMS_VERSION, MmsValues.VERSION_1_2)
        put(Telephony.Mms.CONTENT_TYPE, "application/vnd.wap.multipart.related")
        put(Telephony.Mms.MESSAGE_CLASS, "personal")
        put(Telephony.Mms.PRIORITY, 129)
        put(Telephony.Mms.READ_REPORT, 129)
        put(Telephony.Mms.DELIVERY_REPORT, 129)
        put(Telephony.Mms.SUBSCRIPTION_ID, subId)
    }

    private fun putSubject(values: ContentValues, subject: String) {
        // PduPersister stores encoded strings as ISO-8859-1 views of their raw bytes.
        values.put(Telephony.Mms.SUBJECT, String(subject.toByteArray(Charsets.UTF_8), Charsets.ISO_8859_1))
        values.put(Telephony.Mms.SUBJECT_CHARSET, MmsValues.CHARSET_UTF8)
    }

    private fun insertParts(messageId: Long, parts: List<MmsPart>) {
        val partsUri = Uri.parse("content://mms/$messageId/part")
        parts.forEachIndexed { index, part ->
            val values = ContentValues().apply {
                put(Telephony.Mms.Part.MSG_ID, messageId)
                put(Telephony.Mms.Part.SEQ, if (part.isSmil) -1 else index)
                put(Telephony.Mms.Part.CONTENT_TYPE, part.contentType)
                part.contentId?.let { put(Telephony.Mms.Part.CONTENT_ID, it) }
                part.contentLocation?.let { put(Telephony.Mms.Part.CONTENT_LOCATION, it) }
                part.name?.let { put(Telephony.Mms.Part.NAME, it) }
                if (part.isText || part.isSmil) {
                    put(Telephony.Mms.Part.CHARSET, MmsValues.CHARSET_UTF8)
                    put(Telephony.Mms.Part.TEXT, part.text())
                }
            }
            val partUri = resolver.insert(partsUri, values) ?: return@forEachIndexed
            if (!part.isText && !part.isSmil) {
                runCatching { resolver.openOutputStream(partUri)?.use { it.write(part.data) } }
                    .onFailure { Log.w(TAG, "Couldn't store an MMS part", it) }
            }
        }
    }

    private fun insertAddress(messageId: Long, address: String, type: Int) {
        val values = ContentValues().apply {
            put(Telephony.Mms.Addr.ADDRESS, address)
            put(Telephony.Mms.Addr.TYPE, type)
            put(Telephony.Mms.Addr.CHARSET, MmsValues.CHARSET_UTF8)
        }
        runCatching { resolver.insert(Uri.parse("content://mms/$messageId/addr"), values) }
    }

    private companion object {
        const val TAG = "MmsStore"
        const val MMS_TYPE_RETRIEVE_CONF = 0x84
        /** X-Mms-Status "unrecognised", as Android's own MMS app marks a failed download. */
        const val STATUS_DOWNLOAD_FAILED = 0x87
    }
}
