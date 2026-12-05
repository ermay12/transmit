package app.transmit.sms

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.ContentObserver
import android.database.Cursor
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.BlockedNumberContract
import android.provider.ContactsContract
import android.provider.Telephony
import android.util.Log
import app.transmit.messaging.Attachment
import app.transmit.messaging.Conversation
import app.transmit.messaging.Inbox
import app.transmit.messaging.Message
import app.transmit.messaging.PhoneNumbers
import app.transmit.messaging.RcsAddresses
import app.transmit.messaging.Reactions
import app.transmit.messaging.TransportException
import app.transmit.notify.ConversationShortcuts
import app.transmit.sms.SmsMapping.AddrRow
import app.transmit.sms.SmsMapping.MmsRow
import app.transmit.sms.SmsMapping.PartRow
import app.transmit.sms.SmsMapping.SmsRow
import app.transmit.sms.pdu.MmsAddrType
import app.transmit.sms.pdu.PduText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * The phone's SMS/MMS store as the inbox and chats read it. It's the source of truth: nothing is cached beyond a few
 * lookups, and every read and write first checks that Transmit is still the default SMS app ([active]); without the
 * role there's nothing to read, and writing would be refused.
 *
 * Google Messages keeps 1:1 RCS in the MMS store too, as text-only rows (`ct_t=text/plain`, text in the part table);
 * they show as ordinary texts ([SmsMapping.isRcsMirror]). Its RCS groups and business chats are there too, under a
 * stand-in address ([RcsAddresses]): they show with their people (or the business) read from their messages'
 * addresses, can't be answered ([readOnly]), and one kept as two threads shows as one ([SmsMapping.mergedThreads]).
 */
internal class SmsInbox(
    private val context: Context,
    private val sims: SimCards,
    private val active: () -> Boolean,
    private val downloads: MmsDownloads,
) : Inbox {
    private val resolver get() = context.contentResolver

    override fun canRead(): Boolean = active()

    /** Emits whenever anything in the store changes. Registered only while collected, so screens let go of it. */
    override val changes: Flow<Unit> = callbackFlow {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                trySend(Unit)
            }
        }
        val uris = listOf(Uri.parse("content://mms-sms/"), Telephony.Sms.CONTENT_URI, Telephony.Mms.CONTENT_URI)
        uris.forEach { uri -> runCatching { resolver.registerContentObserver(uri, true, observer) } }
        awaitClose { runCatching { resolver.unregisterContentObserver(observer) } }
    }.conflate()

    // ---- conversations -------------------------------------------------------------------------

    private class Latest(val date: Long, val key: String, val text: String, val outgoing: Boolean, val media: Boolean, val status: app.transmit.messaging.DeliveryStatus?)

    override suspend fun conversations(limit: Int): List<Conversation> = withContext(Dispatchers.IO) {
        if (!active()) return@withContext emptyList()
        val blocked = blockedKeys()
        class ThreadRow(val id: Long, val recipients: List<String>, val date: Long, val count: Int, val snippet: String, val read: Boolean, val attachment: Boolean)
        val threads = ArrayList<ThreadRow>()
        // Every conversation's recipients, to find one kept as several threads; cheap next to the rest.
        val all = ArrayList<Pair<Long, List<String>>>()
        val projection = arrayOf(
            Telephony.Threads._ID, Telephony.Threads.DATE, Telephony.Threads.MESSAGE_COUNT, Telephony.Threads.RECIPIENT_IDS,
            Telephony.Threads.SNIPPET, Telephony.Threads.SNIPPET_CHARSET, Telephony.Threads.READ, Telephony.Threads.HAS_ATTACHMENT,
        )
        // The provider ignores LIMIT here, so past the limit only ids and recipients are read.
        query(SIMPLE_THREADS, projection, null, null, "${Telephony.Threads.DATE} DESC")?.use { c ->
            while (c.moveToNext()) {
                val id = c.long(Telephony.Threads._ID)
                val recipients = addressesOf(c.str(Telephony.Threads.RECIPIENT_IDS))
                all += id to recipients
                if (threads.size >= limit || recipients.isEmpty()) continue
                // A blocked person's conversation stays hidden (Android drops what they send now).
                if (recipients.size == 1 && PhoneNumbers.matchKey(recipients.single()) in blocked) continue
                threads += ThreadRow(
                    id, recipients, c.long(Telephony.Threads.DATE), c.int(Telephony.Threads.MESSAGE_COUNT),
                    SmsMapping.subject(c.str(Telephony.Threads.SNIPPET), c.int(Telephony.Threads.SNIPPET_CHARSET)).orEmpty(),
                    c.int(Telephony.Threads.READ) != 0, c.int(Telephony.Threads.HAS_ATTACHMENT) == 1,
                )
            }
        }
        val merged = SmsMapping.mergedThreads(all).also { mergedCache = it }
        if (threads.isEmpty()) return@withContext emptyList()
        val bulk = latestMessages(threads.map { it.id }.takeIf { limit != Int.MAX_VALUE })
        // One conversation kept as several threads shows once, under its oldest thread's id.
        threads.groupBy { merged[it.id]?.first() ?: it.id }.mapNotNull { (threadId, rows) ->
            // The newest message itself, so the preview and its key are the same message's (Inbox contract).
            val latest = rows.mapNotNull { bulk?.get(it.id) ?: latestOf(it.id) }.maxByOrNull { it.date }
            val count = rows.sumOf { it.count }
            if (latest == null && count == 0) return@mapNotNull null // a conversation started but never written in
            val newest = rows.maxBy { it.date }
            val readOnly = SmsMapping.readOnly(newest.recipients)
            Conversation(
                threadId = threadId,
                recipients = if (readOnly) standInPeople(threadId, newest.recipients, latest?.key) else newest.recipients,
                snippet = latest?.text ?: newest.snippet,
                snippetKey = latest?.key,
                snippetOutgoing = latest?.outgoing ?: false,
                snippetStatus = latest?.status,
                date = latest?.date ?: newest.date,
                unread = rows.any { !it.read },
                messageCount = count,
                hasAttachment = rows.any { it.attachment } || latest?.media == true,
                readOnly = readOnly,
            )
        }.sortedByDescending { it.date }
    }

    /**
     * The newest message of every conversation (or of [threadIds]) from one query of the provider's union, plus one for
     * the MMS text parts, rather than several queries per conversation. A conversation whose newest row is a draft is
     * left out, for [latestOf]. Null when the provider doesn't take the query.
     */
    private fun latestMessages(threadIds: List<Long>?): Map<Long, Latest>? {
        class Row(val threadId: Long, val date: Long, val stored: Long, val id: Long, val mms: Boolean, val body: String, val type: Int, val box: Int, val status: Int, val pending: Boolean)
        // The union gives MMS dates in seconds as "date" (as stored, for the key); "normalized_date" is milliseconds
        // for both. Android 16 leaves out "transport_type", so MMS rows are told by their message type.
        val projection = arrayOf(
            Telephony.Sms.THREAD_ID, "normalized_date", Telephony.Sms.DATE, Telephony.Sms._ID, Telephony.Sms.BODY, Telephony.Sms.TYPE,
            Telephony.Sms.STATUS, Telephony.Mms.MESSAGE_BOX, Telephony.Mms.MESSAGE_TYPE,
        )
        val selection = threadIds?.let { "${Telephony.Sms.THREAD_ID} IN (${it.joinToString(",")})" }
        val rows = HashMap<Long, Row>()
        val cursor = query(Telephony.MmsSms.CONTENT_CONVERSATIONS_URI, projection, selection, null, null) ?: return null
        cursor.use { c ->
            if (c.getColumnIndex("normalized_date") < 0 || c.getColumnIndex(Telephony.Sms.DATE) < 0) return null
            while (c.moveToNext()) {
                val mType = c.int(Telephony.Mms.MESSAGE_TYPE)
                val mms = mType != 0
                val row = Row(
                    c.long(Telephony.Sms.THREAD_ID), c.long("normalized_date"), c.long(Telephony.Sms.DATE), c.long(Telephony.Sms._ID), mms,
                    c.str(Telephony.Sms.BODY).orEmpty(), c.int(Telephony.Sms.TYPE), c.int(Telephony.Mms.MESSAGE_BOX),
                    c.int(Telephony.Sms.STATUS), mms && mType == SmsMapping.MMS_TYPE_NOTIFICATION,
                )
                // Messages with the same timestamp can both come back; keep the later one.
                val prev = rows[row.threadId]
                if (prev == null || row.date > prev.date || (row.date == prev.date && row.id > prev.id)) rows[row.threadId] = row
            }
        }
        val parts = parts(rows.values.filter { it.mms }.map { it.id })
        val out = HashMap<Long, Latest>()
        for ((threadId, r) in rows) {
            if (if (r.mms) r.box == SmsMapping.MMS_DRAFTS else r.type == SmsMapping.SMS_DRAFT) continue
            val p = if (r.mms) parts[r.id].orEmpty() else emptyList()
            val body = if (r.mms) SmsMapping.mmsText(p) else r.body
            val media = SmsMapping.mediaParts(p).map { it.contentType.lowercase() }
            val outgoing = if (r.mms) r.box != SmsMapping.MMS_INBOX else r.type != SmsMapping.SMS_INBOX
            val status = if (!outgoing) null else if (r.mms) SmsMapping.mmsStatus(r.box) else SmsMapping.smsStatus(r.type, r.status)
            out[threadId] = Latest(
                r.date, if (r.mms) SmsMapping.mmsKey(r.id, r.stored) else SmsMapping.smsKey(r.id, r.stored),
                SmsMapping.snippet(body, media, r.pending), outgoing, media.isNotEmpty(), status,
            )
        }
        return out
    }

    private fun latestOf(threadId: Long): Latest? {
        val m = load(threadId, 1, beforeMs = null).firstOrNull() ?: return null
        return Latest(
            m.date, m.key, SmsMapping.snippet(m.body, m.attachments.map { it.mimeType }, m.mmsPending), m.outgoing,
            m.attachments.isNotEmpty(), m.status.takeIf { m.outgoing },
        )
    }

    override suspend fun groupPhotoForThread(threadId: Long): Uri? = null

    /** The people as shown: an RCS group's numbers, or a business's agent, rather than their stand-in ([standInPeople]). */
    override suspend fun recipientsForThread(threadId: Long): List<String> = withContext(Dispatchers.IO) {
        if (!active()) return@withContext emptyList()
        val raw = recipientsOf(threadId)
        if (!SmsMapping.readOnly(raw)) return@withContext raw
        val id = primaryOf(threadId)
        standIns[id]?.second ?: standInPeople(id, raw, latestKey = null)
    }

    override suspend fun readOnly(threadId: Long): Boolean = withContext(Dispatchers.IO) {
        active() && readOnlyThread(threadId)
    }

    /** An RCS group or business chat ([RcsAddresses]): SMS can't reach it, so nothing is sent there. */
    fun readOnlyThread(threadId: Long): Boolean = SmsMapping.readOnly(recipientsOf(threadId))

    /** The conversation's recipients as stored: for an RCS group or business chat, its stand-in address. */
    fun recipientsOf(threadId: Long): List<String> =
        query(SIMPLE_THREADS, arrayOf(Telephony.Threads.RECIPIENT_IDS), "${Telephony.Threads._ID}=?", arrayOf(threadId.toString()), null)?.use { c ->
            if (c.moveToFirst()) addressesOf(c.getString(0)) else emptyList()
        }.orEmpty()

    /** Whether [number] is one of the user's contacts (PhoneLookup; the SMS role grants contacts). Blocking. */
    fun isContact(number: String): Boolean {
        if (number.isBlank() || RcsAddresses.isStandIn(number)) return false
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        return runCatching {
            resolver.query(uri, arrayOf(ContactsContract.PhoneLookup._ID), null, null, null)?.use { it.moveToFirst() } ?: false
        }.getOrDefault(false)
    }

    /** The recipients of every conversation, as [PhoneNumbers.matchKey] sets (for telling a group MMS's members apart). */
    fun threadMemberKeys(): List<Set<String>> =
        query(SIMPLE_THREADS, arrayOf(Telephony.Threads.RECIPIENT_IDS), null, null, null)?.use { c ->
            val out = ArrayList<Set<String>>()
            while (c.moveToNext()) out += addressesOf(c.getString(0)).map(PhoneNumbers::matchKey).toSet()
            out
        }.orEmpty()

    override suspend fun threadIdFor(recipients: Collection<String>): Long = withContext(Dispatchers.IO) {
        if (!active()) throw TransportException("Transmit isn't your texting app now")
        threadIdOf(recipients)
    }

    fun threadIdOf(recipients: Collection<String>): Long {
        val clean = recipients.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy(PhoneNumbers::matchKey)
        if (clean.isEmpty()) throw TransportException("No one to send to")
        return runCatching { Telephony.Threads.getOrCreateThreadId(context, clean.toSet()) }
            .getOrElse { throw TransportException("Couldn't start this conversation", it) }
    }

    // ---- messages ------------------------------------------------------------------------------

    /** Everything is on the phone already: with or without [beforeMs], nothing is fetched from anywhere. */
    override suspend fun messages(threadId: Long, limit: Int, beforeMs: Long?): List<Message> = withContext(Dispatchers.IO) {
        if (!active()) return@withContext emptyList()
        load(threadId, limit, beforeMs)
    }

    override suspend fun message(key: String): Message? = withContext(Dispatchers.IO) {
        if (!active()) return@withContext null
        val (mms, id) = SmsMapping.parseKey(key) ?: return@withContext null
        val m = if (mms) queryMms("${Telephony.Mms._ID}=?", arrayOf(id.toString()), null).firstOrNull()
        else querySms("${Telephony.Sms._ID}=?", arrayOf(id.toString()), null).firstOrNull()
        // A row that reused a deleted one's id is another message.
        m?.takeIf { it.key == key }
    }

    /** All of a conversation is in the store; there is nothing older to ask for. */
    override fun requestOlder(threadId: Long): Boolean = false

    override suspend fun reactionTarget(threadId: Long, reactionDate: Long, r: Reactions.Parsed): Message? = withContext(Dispatchers.IO) {
        if (!active()) return@withContext null
        Reactions.target(r, load(threadId, REACTION_WINDOW, beforeMs = reactionDate))
    }

    override suspend fun unreadIncoming(threadId: Long, limit: Int): List<Message> = withContext(Dispatchers.IO) {
        if (!active()) return@withContext emptyList()
        val ids = threadsOf(threadId)
        val sms = querySms(
            "${inThreads(Telephony.Sms.THREAD_ID, ids)} AND ${Telephony.Sms.READ}=0 AND ${Telephony.Sms.TYPE}=${SmsMapping.SMS_INBOX}",
            null, "${Telephony.Sms.DATE} DESC LIMIT $limit",
        )
        val mms = queryMms(
            "${inThreads(Telephony.Mms.THREAD_ID, ids)} AND ${Telephony.Mms.READ}=0 AND ${Telephony.Mms.MESSAGE_BOX}=${SmsMapping.MMS_INBOX}",
            null, "${Telephony.Mms.DATE} DESC LIMIT $limit",
        )
        (sms + mms).sortedWith(compareBy<Message> { it.date }.thenBy { it.id }).takeLast(limit)
    }

    override suspend fun unreadThreadIds(): Set<Long> = withContext(Dispatchers.IO) {
        if (!active()) return@withContext emptySet()
        val ids = HashSet<Long>()
        query(Telephony.Sms.CONTENT_URI, arrayOf(Telephony.Sms.THREAD_ID), "${Telephony.Sms.READ}=0 AND ${Telephony.Sms.TYPE}=${SmsMapping.SMS_INBOX}", null, null)
            ?.use { c -> while (c.moveToNext()) ids += c.getLong(0) }
        query(Telephony.Mms.CONTENT_URI, arrayOf(Telephony.Mms.THREAD_ID), "${Telephony.Mms.READ}=0 AND ${Telephony.Mms.MESSAGE_BOX}=${SmsMapping.MMS_INBOX}", null, null)
            ?.use { c -> while (c.moveToNext()) ids += c.getLong(0) }
        ids.mapTo(HashSet()) { primaryOf(it) }
    }

    /**
     * Newest first: [limit] SMS and MMS (before [beforeMs]), merged, with tapback texts tallied onto their targets. A
     * conversation kept as several threads reads them all, its messages under the conversation's id.
     */
    fun load(threadId: Long, limit: Int, beforeMs: Long?): List<Message> {
        val ids = threadsOf(threadId)
        val smsSel = buildString {
            append("${inThreads(Telephony.Sms.THREAD_ID, ids)} AND ${Telephony.Sms.TYPE}!=${SmsMapping.SMS_DRAFT}")
            if (beforeMs != null && beforeMs != Long.MAX_VALUE) append(" AND ${Telephony.Sms.DATE}<$beforeMs")
        }
        val mmsSel = buildString {
            append("${inThreads(Telephony.Mms.THREAD_ID, ids)} AND ${Telephony.Mms.MESSAGE_BOX}!=${SmsMapping.MMS_DRAFTS}")
            // Seconds as stored; a row some app wrote in milliseconds too (SmsMapping.millis).
            if (beforeMs != null && beforeMs != Long.MAX_VALUE) {
                append(" AND (${Telephony.Mms.DATE}<${(beforeMs + 999) / 1000} OR (${Telephony.Mms.DATE}>100000000000 AND ${Telephony.Mms.DATE}<$beforeMs))")
            }
        }
        val sms = querySms(smsSel, null, "${Telephony.Sms.DATE} DESC LIMIT $limit")
        val mms = queryMms(mmsSel, null, "${Telephony.Mms.DATE} DESC LIMIT $limit")
        val merged = (sms + mms)
            .filter { beforeMs == null || it.date < beforeMs }
            .sortedWith(compareByDescending<Message> { it.date }.thenByDescending { it.id })
            .take(limit)
            .map { if (it.threadId != ids.first()) it.copy(threadId = ids.first()) else it }
        return SmsMapping.withTapbacks(merged)
    }

    private fun querySms(selection: String, args: Array<String>?, order: String?): List<Message> {
        val projection = arrayOf(
            Telephony.Sms._ID, Telephony.Sms.THREAD_ID, Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE,
            Telephony.Sms.DATE_SENT, Telephony.Sms.TYPE, Telephony.Sms.READ, Telephony.Sms.STATUS, Telephony.Sms.SUBSCRIPTION_ID,
            Telephony.Sms.ERROR_CODE,
        )
        val out = ArrayList<Message>()
        query(Telephony.Sms.CONTENT_URI, projection, selection, args, order)?.use { c ->
            while (c.moveToNext()) {
                out += SmsMapping.sms(
                    SmsRow(
                        id = c.long(Telephony.Sms._ID), threadId = c.long(Telephony.Sms.THREAD_ID),
                        address = c.str(Telephony.Sms.ADDRESS).orEmpty(), body = c.str(Telephony.Sms.BODY).orEmpty(),
                        date = c.long(Telephony.Sms.DATE), dateSent = c.long(Telephony.Sms.DATE_SENT), type = c.int(Telephony.Sms.TYPE),
                        read = c.int(Telephony.Sms.READ) == 1, status = c.intOr(Telephony.Sms.STATUS, SmsMapping.SMS_STATUS_NONE),
                        subId = c.intOr(Telephony.Sms.SUBSCRIPTION_ID, -1), errorCode = c.int(Telephony.Sms.ERROR_CODE),
                    ),
                )
            }
        }
        return out
    }

    fun queryMms(selection: String, args: Array<String>?, order: String?): List<Message> {
        val projection = arrayOf(
            Telephony.Mms._ID, Telephony.Mms.THREAD_ID, Telephony.Mms.DATE, Telephony.Mms.DATE_SENT, Telephony.Mms.MESSAGE_BOX,
            Telephony.Mms.READ, Telephony.Mms.MESSAGE_TYPE, Telephony.Mms.SUBJECT, Telephony.Mms.SUBJECT_CHARSET,
            Telephony.Mms.CONTENT_LOCATION, Telephony.Mms.EXPIRY, Telephony.Mms.MESSAGE_SIZE, Telephony.Mms.SUBSCRIPTION_ID,
            Telephony.Mms.CONTENT_TYPE,
        )
        val rows = ArrayList<MmsRow>()
        query(Telephony.Mms.CONTENT_URI, projection, selection, args, order)?.use { c ->
            while (c.moveToNext()) {
                rows += MmsRow(
                    id = c.long(Telephony.Mms._ID), threadId = c.long(Telephony.Mms.THREAD_ID),
                    date = c.long(Telephony.Mms.DATE), dateSent = c.long(Telephony.Mms.DATE_SENT),
                    box = c.int(Telephony.Mms.MESSAGE_BOX), read = c.int(Telephony.Mms.READ) == 1,
                    messageType = c.int(Telephony.Mms.MESSAGE_TYPE),
                    subject = c.str(Telephony.Mms.SUBJECT), subjectCharset = c.int(Telephony.Mms.SUBJECT_CHARSET),
                    contentLocation = c.str(Telephony.Mms.CONTENT_LOCATION), expiry = c.long(Telephony.Mms.EXPIRY),
                    size = c.long(Telephony.Mms.MESSAGE_SIZE), subId = c.intOr(Telephony.Mms.SUBSCRIPTION_ID, -1),
                    contentType = c.str(Telephony.Mms.CONTENT_TYPE),
                )
            }
        }
        if (rows.isEmpty()) return emptyList()
        val parts = parts(rows.map { it.id })
        val sole = soleRecipients(rows.mapTo(HashSet()) { it.threadId })
        val own = sims.ownNumbers()
        return rows.map { r ->
            val outgoing = r.box != SmsMapping.MMS_INBOX
            // In a one-to-one conversation the other person is the sender or the recipient: nothing to look up.
            val addrs = sole[r.threadId]?.let { listOf(AddrRow(it, if (outgoing) MmsAddrType.TO else MmsAddrType.FROM)) }
                ?: addresses(r.id, r.date, cache = !r.pending)
            SmsMapping.mms(r, parts[r.id].orEmpty(), addrs, own) { p ->
                Attachment(p.id, ContentUris.withAppendedId(PART_URI, p.id), p.contentType.lowercase(), p.name, onDevice = true)
            }
        }
    }

    /** The MMS row with id [id] as stored, for downloading and sending again. */
    fun mmsRow(id: Long): MmsRow? {
        val projection = arrayOf(
            Telephony.Mms._ID, Telephony.Mms.THREAD_ID, Telephony.Mms.DATE, Telephony.Mms.MESSAGE_BOX, Telephony.Mms.MESSAGE_TYPE,
            Telephony.Mms.CONTENT_LOCATION, Telephony.Mms.EXPIRY, Telephony.Mms.SUBSCRIPTION_ID, Telephony.Mms.TRANSACTION_ID,
            Telephony.Mms.CONTENT_TYPE,
        )
        return query(Telephony.Mms.CONTENT_URI, projection, "${Telephony.Mms._ID}=?", arrayOf(id.toString()), null)?.use { c ->
            if (!c.moveToFirst()) return@use null
            MmsRow(
                id = c.long(Telephony.Mms._ID), threadId = c.long(Telephony.Mms.THREAD_ID), date = c.long(Telephony.Mms.DATE),
                dateSent = 0, box = c.int(Telephony.Mms.MESSAGE_BOX), read = true, messageType = c.int(Telephony.Mms.MESSAGE_TYPE),
                subject = null, subjectCharset = 0, contentLocation = c.str(Telephony.Mms.CONTENT_LOCATION),
                expiry = c.long(Telephony.Mms.EXPIRY), size = 0, subId = c.intOr(Telephony.Mms.SUBSCRIPTION_ID, -1),
                contentType = c.str(Telephony.Mms.CONTENT_TYPE),
            )
        }
    }

    fun transactionIdOf(id: Long): String? =
        query(Telephony.Mms.CONTENT_URI, arrayOf(Telephony.Mms.TRANSACTION_ID), "${Telephony.Mms._ID}=?", arrayOf(id.toString()), null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }

    /** The parts of MMS [ids], in order, by message id. */
    fun parts(ids: List<Long>): Map<Long, List<PartRow>> {
        val out = HashMap<Long, MutableList<PartRow>>()
        ids.distinct().chunked(200).forEach { chunk ->
            val projection = arrayOf(
                Telephony.Mms.Part._ID, Telephony.Mms.Part.MSG_ID, Telephony.Mms.Part.CONTENT_TYPE, Telephony.Mms.Part.NAME,
                Telephony.Mms.Part.FILENAME, Telephony.Mms.Part.CONTENT_LOCATION, Telephony.Mms.Part.TEXT, Telephony.Mms.Part.CHARSET,
            )
            val sel = "${Telephony.Mms.Part.MSG_ID} IN (${chunk.joinToString(",")})"
            query(PART_URI, projection, sel, null, "${Telephony.Mms.Part.SEQ} ASC, ${Telephony.Mms.Part._ID} ASC")?.use { c ->
                while (c.moveToNext()) {
                    val id = c.long(Telephony.Mms.Part._ID)
                    val type = c.str(Telephony.Mms.Part.CONTENT_TYPE).orEmpty()
                    var text = c.str(Telephony.Mms.Part.TEXT)
                    // Some apps keep a text part's words in its file rather than the text column.
                    if (text == null && type.equals("text/plain", true)) {
                        text = readText(id, c.int(Telephony.Mms.Part.CHARSET))
                    }
                    val row = PartRow(
                        id = id, messageId = c.long(Telephony.Mms.Part.MSG_ID), contentType = type,
                        name = c.str(Telephony.Mms.Part.NAME) ?: c.str(Telephony.Mms.Part.FILENAME) ?: c.str(Telephony.Mms.Part.CONTENT_LOCATION),
                        text = text, size = text?.length?.toLong() ?: 0,
                    )
                    out.getOrPut(row.messageId) { mutableListOf() } += row
                }
            }
        }
        return out
    }

    private fun readText(partId: Long, charset: Int): String? = runCatching {
        resolver.openInputStream(ContentUris.withAppendedId(PART_URI, partId))?.use { PduText.decode(it.readBytes(), charset) }
    }.getOrNull()

    /**
     * The other person in each one-to-one conversation among [threadIds]. Groups are left out, and so are RCS groups and
     * business chats, whose one recipient is a stand-in: their messages' own addresses say who sent them.
     */
    private fun soleRecipients(threadIds: Set<Long>): Map<Long, String> {
        val out = HashMap<Long, String>()
        val sel = "${Telephony.Threads._ID} IN (${threadIds.joinToString(",")})"
        query(SIMPLE_THREADS, arrayOf(Telephony.Threads._ID, Telephony.Threads.RECIPIENT_IDS), sel, null, null)?.use { c ->
            while (c.moveToNext()) {
                addressesOf(c.getString(1)).singleOrNull()?.takeUnless(RcsAddresses::isStandIn)?.let { out[c.getLong(0)] = it }
            }
        }
        return out
    }

    // ---- RCS groups and business chats (RcsAddresses) ---------------------------------------------

    /** The people shown for a stand-in conversation, by conversation id, with the key of its newest message then. */
    private val standIns = ConcurrentHashMap<Long, Pair<String?, List<String>>>()

    /**
     * Who stand-in conversation [threadId] (its [recipients] as stored) is with, read from its newest messages'
     * addresses: an RCS group's people ([SmsMapping.rcsGroupPeople]; the stand-in, shown as "RCS group", if none are
     * found), or a business's agent ([SmsMapping.businessAddress]). Kept until a newer message ([latestKey]) comes.
     */
    private fun standInPeople(threadId: Long, recipients: List<String>, latestKey: String?): List<String> {
        standIns[threadId]?.let { (key, people) -> if (latestKey != null && key == latestKey) return people }
        val standIn = recipients.first(RcsAddresses::isStandIn)
        val messages = addrMessages(threadsOf(threadId))
        val people = when (RcsAddresses.kind(standIn)) {
            RcsAddresses.Kind.GROUP -> SmsMapping.rcsGroupPeople(messages, sims.ownNumbers()).ifEmpty { listOf(standIn) }
            else -> listOf(SmsMapping.businessAddress(messages, standIn))
        }
        standIns[threadId] = latestKey to people
        return people
    }

    /** The addresses of the newest few MMS of [threadIds]. */
    private fun addrMessages(threadIds: List<Long>): List<SmsMapping.AddrMessage> {
        class Row(val id: Long, val date: Long, val outgoing: Boolean)
        val rows = ArrayList<Row>()
        query(
            Telephony.Mms.CONTENT_URI, arrayOf(Telephony.Mms._ID, Telephony.Mms.DATE, Telephony.Mms.MESSAGE_BOX),
            "${inThreads(Telephony.Mms.THREAD_ID, threadIds)} AND ${Telephony.Mms.MESSAGE_BOX}!=${SmsMapping.MMS_DRAFTS}", null,
            "${Telephony.Mms.DATE} DESC LIMIT $STAND_IN_SAMPLE",
        )?.use { c -> while (c.moveToNext()) rows += Row(c.getLong(0), c.getLong(1), c.getInt(2) != SmsMapping.MMS_INBOX) }
        return rows.map { SmsMapping.AddrMessage(it.outgoing, addresses(it.id, it.date, cache = true)) }
    }

    // ---- one conversation kept as several threads (SmsMapping.mergedThreads) ------------------------

    /** Found again by every [conversations]; worked out here first when something else asks before that. */
    @Volatile private var mergedCache: Map<Long, List<Long>>? = null

    private fun mergedThreads(): Map<Long, List<Long>> = mergedCache ?: run {
        val all = ArrayList<Pair<Long, List<String>>>()
        query(SIMPLE_THREADS, arrayOf(Telephony.Threads._ID, Telephony.Threads.RECIPIENT_IDS), null, null, null)?.use { c ->
            while (c.moveToNext()) all += c.getLong(0) to addressesOf(c.getString(1))
        }
        SmsMapping.mergedThreads(all).also { mergedCache = it }
    }

    /** [threadId]'s conversation as threads: just it, or all the threads of one kept as several, its own id first. */
    fun threadsOf(threadId: Long): List<Long> = mergedThreads()[threadId] ?: listOf(threadId)

    /** The id [threadId]'s conversation goes by: the lowest of its threads'. */
    fun primaryOf(threadId: Long): Long = threadsOf(threadId).first()

    private fun inThreads(column: String, ids: List<Long>) = "$column IN (${ids.joinToString(",")})"

    /** MMS addresses by message id, with the row's date to catch a reused id. A query per message adds up. */
    private val addressCache = ConcurrentHashMap<Long, Pair<Long, List<AddrRow>>>()

    /** An MMS not downloaded yet gains its addresses on download, so it isn't cached ([cache] false). */
    private fun addresses(id: Long, date: Long, cache: Boolean): List<AddrRow> {
        addressCache[id]?.let { (d, addrs) -> if (d == date) return addrs }
        val out = ArrayList<AddrRow>()
        val read = query(Uri.parse("content://mms/$id/addr"), arrayOf(Telephony.Mms.Addr.ADDRESS, Telephony.Mms.Addr.TYPE), null, null, null)?.use { c ->
            while (c.moveToNext()) out += AddrRow(SmsMapping.address(c.getString(0) ?: continue), c.getInt(1))
        } != null
        if (cache && read) addressCache[id] = date to out
        return out
    }

    // ---- canonical addresses and blocked numbers --------------------------------------------------

    @Volatile private var canonical: Map<Long, String> = emptyMap()

    /** A conversation's recipient ids ("12 40") as addresses. Read afresh when an id isn't known yet (a new conversation). */
    private fun addressesOf(recipientIds: String?): List<String> {
        val ids = recipientIds.orEmpty().split(' ').mapNotNull { it.trim().toLongOrNull() }
        if (ids.isEmpty()) return emptyList()
        if (ids.any { it !in canonical }) canonical = readCanonical()
        val map = canonical
        return ids.mapNotNull { map[it]?.let(SmsMapping::address)?.takeIf { a -> a.isNotBlank() } }
    }

    private fun readCanonical(): Map<Long, String> {
        val map = HashMap<Long, String>()
        query(Uri.parse("content://mms-sms/canonical-addresses"), arrayOf("_id", "address"), null, null, null)?.use { c ->
            while (c.moveToNext()) map[c.getLong(0)] = c.getString(1) ?: continue
        }
        return map
    }

    @Volatile private var blocked: Pair<Long, Set<String>>? = null

    /** The blocked numbers' [PhoneNumbers.matchKey]s; the default SMS app may read the list. Kept for half a minute. */
    private fun blockedKeys(): Set<String> {
        blocked?.let { (at, keys) -> if (System.currentTimeMillis() - at < 30_000) return keys }
        val keys = runCatching {
            if (!BlockedNumberContract.canCurrentUserBlockNumbers(context)) return@runCatching emptySet()
            val projection = arrayOf(BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER, BlockedNumberContract.BlockedNumbers.COLUMN_E164_NUMBER)
            resolver.query(BlockedNumberContract.BlockedNumbers.CONTENT_URI, projection, null, null, null)?.use { c ->
                val out = HashSet<String>()
                while (c.moveToNext()) {
                    c.getString(0)?.takeIf { it.isNotBlank() }?.let { out += PhoneNumbers.matchKey(it) }
                    c.getString(1)?.takeIf { it.isNotBlank() }?.let { out += PhoneNumbers.matchKey(it) }
                }
                out
            }.orEmpty()
        }.getOrDefault(emptySet())
        blocked = System.currentTimeMillis() to keys
        return keys
    }

    /** Whether Android blocks [address]: asked directly, so its own rules (such as unknown numbers) count too. */
    fun isBlocked(address: String): Boolean =
        runCatching { BlockedNumberContract.isBlocked(context, address) }.getOrDefault(false)

    // ---- writes (the role is checked first: a store write without it is refused) ------------------

    override suspend fun markThreadRead(threadId: Long): Unit = withContext(Dispatchers.IO) {
        if (!active()) return@withContext
        val values = ContentValues().apply {
            put(Telephony.Sms.READ, 1)
            put(Telephony.Sms.SEEN, 1)
        }
        val ids = threadsOf(threadId)
        runCatching { resolver.update(Telephony.Sms.CONTENT_URI, values, "${inThreads(Telephony.Sms.THREAD_ID, ids)} AND (${Telephony.Sms.READ}=0 OR ${Telephony.Sms.SEEN}=0)", null) }
        runCatching { resolver.update(Telephony.Mms.CONTENT_URI, values, "${inThreads(Telephony.Mms.THREAD_ID, ids)} AND (${Telephony.Mms.READ}=0 OR ${Telephony.Mms.SEEN}=0)", null) }
        Unit
    }

    override suspend fun deleteMessage(m: Message): Unit = withContext(Dispatchers.IO) {
        if (!active()) throw TransportException("Transmit isn't your texting app now")
        val (mms, id) = SmsMapping.parseKey(m.key) ?: return@withContext
        val uri = ContentUris.withAppendedId(if (mms) Telephony.Mms.CONTENT_URI else Telephony.Sms.CONTENT_URI, id)
        runCatching { resolver.delete(uri, null, null) }.onFailure { Log.w(TAG, "Delete failed", it) }
        Unit
    }

    override suspend fun deleteThread(threadId: Long): Unit = withContext(Dispatchers.IO) {
        if (!active()) throw TransportException("Transmit isn't your texting app now")
        val ids = threadsOf(threadId)
        ids.forEach { id ->
            runCatching { resolver.delete(ContentUris.withAppendedId(Telephony.Threads.CONTENT_URI, id), null, null) }
                .onFailure { Log.w(TAG, "Delete conversation failed", it) }
        }
        mergedCache = null
        ConversationShortcuts.remove(context, ids.first())
    }

    override suspend fun download(m: Message): Unit = withContext(Dispatchers.IO) {
        if (!active()) throw TransportException("Transmit isn't your texting app now")
        val (mms, id) = SmsMapping.parseKey(m.key)?.takeIf { it.first } ?: return@withContext
        downloads.download(m, mmsRow(id).takeIf { mms })
    }

    override fun simLabel(subId: Int): String? = if (subId < 0) null else sims.label(subId)

    // ---- helpers -------------------------------------------------------------------------------

    fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?): Cursor? =
        try {
            resolver.query(uri, projection, selection, args, order)
        } catch (e: Exception) {
            // Without the role (it was just given away), or a column a vendor's provider lacks. Not the whole URI: it
            // can hold a phone number.
            Log.w(TAG, "Query failed: ${uri.authority}/${uri.pathSegments.firstOrNull().orEmpty()} (${e.javaClass.simpleName})")
            null
        }

    companion object {
        private const val TAG = "SmsInbox"
        /** How far back a tapback's target is looked for; reactions are nearly always to recent messages. */
        private const val REACTION_WINDOW = 60
        /** How many of a stand-in conversation's newest messages its people are read from. */
        private const val STAND_IN_SAMPLE = 3
        val SIMPLE_THREADS: Uri = Telephony.Threads.CONTENT_URI.buildUpon().appendQueryParameter("simple", "true").build()
        val PART_URI: Uri = Uri.parse("content://mms/part")
    }
}

internal fun Cursor.long(col: String): Long = getColumnIndex(col).let { if (it < 0 || isNull(it)) 0L else getLong(it) }
internal fun Cursor.int(col: String): Int = getColumnIndex(col).let { if (it < 0 || isNull(it)) 0 else getInt(it) }
internal fun Cursor.intOr(col: String, default: Int): Int = getColumnIndex(col).let { if (it < 0 || isNull(it)) default else getInt(it) }
internal fun Cursor.str(col: String): String? = getColumnIndex(col).let { if (it < 0 || isNull(it)) null else getString(it) }
