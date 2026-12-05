package app.transmit.sms

import app.transmit.messaging.Attachment
import app.transmit.messaging.DeliveryStatus
import app.transmit.messaging.Message
import app.transmit.messaging.MessageKind
import app.transmit.messaging.PhoneNumbers
import app.transmit.messaging.RcsAddresses
import app.transmit.messaging.Reactions
import app.transmit.sms.pdu.MmsAddrType
import app.transmit.sms.pdu.PduText

/**
 * Rows of the phone's message store (`content://sms`, `content://mms` and its parts and addresses), as read, and how
 * they become [Message]s. Pure, so the rules are tested without a phone; [SmsInbox] does the reading.
 */
internal object SmsMapping {
    // Telephony.Sms.MESSAGE_TYPE_*: the values are fixed by the provider.
    const val SMS_INBOX = 1
    const val SMS_SENT = 2
    const val SMS_DRAFT = 3
    const val SMS_OUTBOX = 4
    const val SMS_FAILED = 5
    const val SMS_QUEUED = 6

    // Telephony.Sms.STATUS_*.
    const val SMS_STATUS_NONE = -1
    const val SMS_STATUS_COMPLETE = 0
    const val SMS_STATUS_PENDING = 32
    const val SMS_STATUS_FAILED = 64

    // Telephony.Mms.MESSAGE_BOX_*.
    const val MMS_INBOX = 1
    const val MMS_SENT = 2
    const val MMS_DRAFTS = 3
    const val MMS_OUTBOX = 4
    const val MMS_FAILED = 5

    /** M-Notification.ind: an MMS the phone was told about and hasn't downloaded. */
    const val MMS_TYPE_NOTIFICATION = 0x82

    /**
     * Set as an SMS's error code when Transmit marks it failed because it was left in the outbox (the app was stopped
     * while sending). A late "sent" for it still counts, unlike for a part the radio refused.
     */
    const val ERROR_LEFT_IN_OUTBOX = -4242

    /**
     * A message's key: its row's id and date as stored ("s412-1733412345678"; an MMS's date is in seconds). The store
     * reuses ids (its tables have no AUTOINCREMENT): delete the newest texts and the next one gets the same id, so the id
     * alone would hand a new text an old one's translation. A row's date never changes once it's written, except
     * when Transmit sends an SMS again ([SmsSender.retry] moves its translation to the new key).
     */
    fun smsKey(id: Long, date: Long) = "s$id-$date"
    fun mmsKey(id: Long, date: Long) = "m$id-$date"

    /** A key this transport made: whether it's an MMS row, and the row's id. Null for anyone else's key. */
    fun parseKey(key: String): Pair<Boolean, Long>? {
        if (key.length < 2) return null
        val id = key.substring(1).substringBefore('-').toLongOrNull() ?: return null
        return when (key[0]) {
            's' -> false to id
            'm' -> true to id
            else -> null
        }
    }

    data class SmsRow(
        val id: Long,
        val threadId: Long,
        val address: String,
        val body: String,
        val date: Long,
        val dateSent: Long,
        val type: Int,
        val read: Boolean,
        val status: Int,
        val subId: Int,
        val errorCode: Int,
    )

    data class MmsRow(
        val id: Long,
        val threadId: Long,
        /** As stored: seconds, as the MMS store keeps them (milliseconds are accepted too, see [millis]). */
        val date: Long,
        val dateSent: Long,
        val box: Int,
        val read: Boolean,
        val messageType: Int,
        val subject: String?,
        val subjectCharset: Int,
        val contentLocation: String?,
        /** Seconds. */
        val expiry: Long,
        val size: Long,
        val subId: Int,
        /** `ct_t`: "application/vnd.wap.multipart.related" for an MMS; "text/plain" for RCS that Google Messages kept here. */
        val contentType: String?,
    ) {
        val pending get() = messageType == MMS_TYPE_NOTIFICATION
        val dateMs get() = millis(date)
    }

    data class PartRow(
        val id: Long,
        val messageId: Long,
        val contentType: String,
        val name: String?,
        val text: String?,
        val size: Long = 0,
    ) {
        val isText get() = contentType.equals("text/plain", ignoreCase = true)
        val isSmil get() = contentType.equals("application/smil", ignoreCase = true)
    }

    data class AddrRow(val address: String, val type: Int)

    /**
     * The MMS store keeps seconds; a row some app wrote in milliseconds (no date after 1973 is under 10^11 ms, and
     * no date before 5138 is over 10^11 s) is taken as it is.
     */
    fun millis(stored: Long): Long = if (stored > 100_000_000_000L) stored else stored * 1000

    fun smsStatus(type: Int, status: Int): DeliveryStatus = when (type) {
        SMS_INBOX -> DeliveryStatus.RECEIVED
        SMS_SENT -> when {
            status == SMS_STATUS_COMPLETE -> DeliveryStatus.DELIVERED
            status >= SMS_STATUS_FAILED -> DeliveryStatus.FAILED
            else -> DeliveryStatus.SENT
        }
        SMS_FAILED -> DeliveryStatus.FAILED
        else -> DeliveryStatus.SENDING
    }

    fun mmsStatus(box: Int): DeliveryStatus = when (box) {
        MMS_INBOX -> DeliveryStatus.RECEIVED
        MMS_SENT -> DeliveryStatus.SENT
        MMS_FAILED -> DeliveryStatus.FAILED
        else -> DeliveryStatus.SENDING
    }

    fun sms(r: SmsRow): Message {
        val outgoing = r.type != SMS_INBOX
        val status = smsStatus(r.type, r.status)
        return Message(
            key = smsKey(r.id, r.date), id = r.id, kind = MessageKind.SMS, threadId = r.threadId,
            sender = if (outgoing) null else r.address,
            recipients = if (outgoing) listOf(r.address) else emptyList(),
            body = r.body, date = r.date, dateSent = r.dateSent.takeIf { it > 0 } ?: r.date,
            outgoing = outgoing, status = status, read = r.read, subId = r.subId,
            errorCode = errorCode(status, r.errorCode),
        )
    }

    /**
     * The error worth showing for a message of [status] whose row says [stored]: only a failed one's, and only a real
     * code. Some phones store -1 for every received text, and [ERROR_LEFT_IN_OUTBOX] is Transmit's own marker.
     */
    fun errorCode(status: DeliveryStatus, stored: Int): Int =
        if (status == DeliveryStatus.FAILED && stored > 0) stored else 0

    /** An MMS's text: its text parts in order. RCS that Google Messages mirrored (`ct_t=text/plain`) keeps it there too. */
    fun mmsText(parts: List<PartRow>): String =
        parts.filter { it.isText }.mapNotNull { it.text }.joinToString("\n").trim()

    /** The parts shown as attachments: everything but text and the SMIL layout. */
    fun mediaParts(parts: List<PartRow>): List<PartRow> = parts.filter { !it.isText && !it.isSmil }

    /** RCS that Google Messages mirrored into the MMS store: one text part, shown as an ordinary text. */
    fun isRcsMirror(contentType: String?) = contentType.equals("text/plain", ignoreCase = true)

    /**
     * [r] as a message. [addrs] are its addresses, or, in a one-to-one conversation, just the other person ([sole]);
     * [own] are the user's numbers, left out of the recipients.
     */
    fun mms(
        r: MmsRow,
        parts: List<PartRow>,
        addrs: List<AddrRow>,
        own: Set<String>,
        attachment: (PartRow) -> Attachment,
    ): Message {
        val outgoing = r.box != MMS_INBOX
        val from = addrs.firstOrNull { it.type == MmsAddrType.FROM }?.address?.takeIf { usable(it) }
        val recipients = addrs.filter { it.type == MmsAddrType.TO || it.type == MmsAddrType.CC }
            .map { it.address }.filter { a -> usable(a) && own.none { PhoneNumbers.same(it, a) } }
            .distinctBy(PhoneNumbers::matchKey)
        val media = mediaParts(parts)
        return Message(
            key = mmsKey(r.id, r.date), id = r.id,
            kind = if (isRcsMirror(r.contentType)) MessageKind.RCS else MessageKind.MMS,
            threadId = r.threadId,
            sender = if (outgoing) null else from,
            recipients = recipients,
            body = mmsText(parts),
            date = r.dateMs,
            dateSent = r.dateSent.takeIf { it > 0 }?.let(::millis) ?: r.dateMs,
            outgoing = outgoing,
            status = mmsStatus(r.box),
            read = r.read,
            subId = r.subId,
            attachments = media.map(attachment),
            subject = subject(r.subject, r.subjectCharset),
            mmsPending = r.pending,
            sizeBytes = if (r.size > 0) r.size else parts.sumOf { it.size },
        )
    }

    private fun usable(address: String) = address.isNotBlank() && address != SimCards.INSERT_ADDRESS_TOKEN

    /** An address as some apps store it ("+15551234567/TYPE=PLMN"), plain. */
    fun address(stored: String): String = PduText.stripAddressType(stored)

    /**
     * MMS subjects (and thread snippets taken from them) are stored as ISO-8859-1 views of their bytes, with the real
     * charset beside them (106 is UTF-8).
     */
    fun subject(stored: String?, charset: Int): String? {
        if (stored.isNullOrBlank()) return null
        val s = if (charset == 106) String(stored.toByteArray(Charsets.ISO_8859_1), Charsets.UTF_8) else stored
        return s.takeIf { it.isNotBlank() }
    }

    /** A conversation's preview for a message of [body] and attachments of [media] types. */
    fun snippet(body: String, media: List<String>, pending: Boolean): String = when {
        body.isNotBlank() -> body
        media.any { it.startsWith("image/") } -> "📷"
        media.any { it.startsWith("video/") } -> "🎬"
        media.any { it.startsWith("audio/") } -> "🎵"
        media.isNotEmpty() -> "📎"
        pending -> "⬇"
        else -> ""
    }

    /**
     * Tapback texts in [newestFirst] as reactions on the messages they quote, the way Google Messages tracks the ones it
     * recognizes, so the user can take their own back (the chat shows the texts as reactions either way, see
     * [Reactions.Tally]). The texts themselves stay in the list.
     */
    fun withTapbacks(newestFirst: List<Message>): List<Message> {
        if (newestFirst.none { it.attachments.isEmpty() && Reactions.parse(it.body) != null }) return newestFirst
        val tally = Reactions.Tally()
        val earlier = ArrayList<Message>(newestFirst.size)
        for (m in newestFirst.asReversed()) {
            val r = if (m.attachments.isEmpty()) Reactions.parse(m.body) else null
            if (r != null) {
                val target = Reactions.target(r, earlier.asReversed())
                if (target != null) {
                    tally.add(r, from = m, to = target)
                    continue
                }
            }
            earlier += m
        }
        return newestFirst.map { m -> tally.on(m).let { if (it === m.reactions || it == m.reactions) m else m.copy(reactions = it) } }
    }

    /**
     * The other people of a received MMS: its sender and recipients without the user. [own] are the user's known
     * numbers. When none of them is among the recipients of a group MMS, the one recipient whose removal gives a
     * conversation the phone already has ([existing], each a set of [PhoneNumbers.matchKey]s) is taken as the user's, and
     * returned as [Others.learned]; a one-to-one MMS's sole recipient is the user.
     *
     * Only a number that could be the user's is taken ([OwnNumbers.learnable]): never a contact ([isContact]) or the one
     * other person of a 1:1 conversation. A single "To" that is someone else's is a message the user got as BCC or from
     * a broadcast list: it goes to the sender's conversation, and that friend is never dropped from a group later.
     */
    fun others(
        from: String?,
        to: List<String>,
        cc: List<String>,
        own: Set<String>,
        existing: List<Set<String>>,
        isContact: (String) -> Boolean = { false },
    ): Others {
        fun mine(a: String) = own.any { PhoneNumbers.same(it, a) }
        fun couldBeMine(a: String) = OwnNumbers.learnable(a, isContact, existing)
        val all = (listOfNotNull(from) + to + cc).filter { usable(it) }.distinctBy(PhoneNumbers::matchKey)
        val recipients = (to + cc).filter { usable(it) }.distinctBy(PhoneNumbers::matchKey)
        if (recipients.any(::mine)) return Others(all.filterNot(::mine), learned = null)
        // One-to-one: the only recipient is the user, unless it's plainly someone else.
        if (from != null && recipients.size == 1 && !PhoneNumbers.same(from, recipients.single())) {
            return Others(listOf(from), learned = recipients.single().takeIf(::couldBeMine))
        }
        val keys = all.map(PhoneNumbers::matchKey)
        val candidates = recipients.filter { r ->
            val without = keys.filter { it != PhoneNumbers.matchKey(r) }.toSet()
            without.isNotEmpty() && existing.any { it == without }
        }
        val me = candidates.singleOrNull()?.takeIf(::couldBeMine) ?: return Others(all, learned = null)
        return Others(all.filterNot { PhoneNumbers.same(it, me) }, learned = me)
    }

    data class Others(val addresses: List<String>, val learned: String?)

    // ---- RCS conversations Google Messages mirrored into the store (RcsAddresses) ---------------------

    /** An MMS row's addresses, and whether the user sent it: what the people of an RCS conversation are read from. */
    data class AddrMessage(val outgoing: Boolean, val addrs: List<AddrRow>)

    /** A conversation whose recipients include an RCS stand-in: it can be read, but nothing can be sent to it by SMS. */
    fun readOnly(recipients: List<String>) = recipients.any(RcsAddresses::isStandIn)

    /**
     * The people of an RCS group, from the addresses of some of its newest messages ([messages]), since the
     * conversation's own recipient is the group's stand-in. Google Messages writes a received one as FROM the sender, TO
     * the user and CC everyone else in the group, and a sent one FROM the user, TO everyone. So the user is: [own], the
     * sender of a sent one, and the TO of a received one that has CCs. Phone numbers only, each once, in order of
     * appearance.
     */
    fun rcsGroupPeople(messages: List<AddrMessage>, own: Set<String>): List<String> {
        val me = own.toMutableSet()
        for (m in messages) {
            if (m.outgoing) m.addrs.filter { it.type == MmsAddrType.FROM }.forEach { me += it.address }
            else if (m.addrs.any { it.type == MmsAddrType.CC }) m.addrs.filter { it.type == MmsAddrType.TO }.forEach { me += it.address }
        }
        val meKeys = me.filter { usable(it) }.map(PhoneNumbers::matchKey).toSet()
        return messages.flatMap { it.addrs }.map { it.address }
            .filter { a -> usable(a) && !RcsAddresses.isStandIn(a) && PhoneNumbers.matchKey(a) !in meKeys }
            .distinctBy(PhoneNumbers::matchKey)
    }

    /**
     * Who a business chat is with: the agent address its messages came from or went to (`…@rbm.goog`, which may name
     * the business), else [standIn], the conversation's own (`…@bot.rcs.google.com`).
     */
    fun businessAddress(messages: List<AddrMessage>, standIn: String): String {
        val agents = messages.flatMap { it.addrs }.map { it.address }
            .filter { RcsAddresses.kind(it) == RcsAddresses.Kind.BUSINESS && it != standIn }
        return agents.firstOrNull { RcsAddresses.businessName(it) != null } ?: agents.firstOrNull() ?: standIn
    }

    /**
     * Conversations that are one: Android's store can keep the same RCS stand-in address twice (two canonical
     * addresses with the same text, seen for an RCS group on a Pixel), giving one RCS group two threads. [threads] are
     * (thread id, recipients); threads whose recipients are exactly one and the same stand-in are merged. Each merged
     * thread maps to all its threads' ids, the lowest (oldest, and so stable) first; others aren't listed.
     */
    fun mergedThreads(threads: List<Pair<Long, List<String>>>): Map<Long, List<Long>> {
        val byStandIn = threads
            .filter { (_, r) -> r.size == 1 && RcsAddresses.isStandIn(r.single()) }
            .groupBy({ (_, r) -> r.single() }, { (id, _) -> id })
        val out = HashMap<Long, List<Long>>()
        for (ids in byStandIn.values) {
            if (ids.size < 2) continue
            val sorted = ids.distinct().sorted()
            sorted.forEach { out[it] = sorted }
        }
        return out
    }
}

/** How a text goes out: decided from what's in it, who it's for, and what the carrier allows ([MmsLimits]). */
internal object SendPlan {
    enum class Way {
        /** One SMS, in parts if long. */
        SMS,

        /** One MMS to everyone. */
        MMS,

        /** An SMS to each person: a group text where the carrier has no group MMS, or a text to an emergency number. */
        SMS_EACH,
    }

    /**
     * [recipients] people, [attachments] attachments, a text that takes [smsParts] SMS. A text to an emergency number
     * always goes as SMS (emergency services take SMS only); its attachments, if any, follow as an MMS.
     */
    fun way(recipients: Int, attachments: Int, smsParts: Int, limits: MmsLimits, emergency: Boolean = false): Way = when {
        emergency -> if (recipients == 1) Way.SMS else Way.SMS_EACH
        attachments > 0 -> Way.MMS
        recipients > 1 -> if (limits.groupMms && limits.mmsEnabled) Way.MMS else Way.SMS_EACH
        !limits.mmsEnabled -> Way.SMS
        smsParts > limits.smsToMmsAfterParts -> Way.MMS
        smsParts > 1 && !limits.multipartSms -> Way.MMS
        else -> Way.SMS
    }

    /** Room for each of [count] attachments in an MMS of at most [maxBytes] with [textBytes] of text. */
    fun bytesPerAttachment(maxBytes: Int, textBytes: Int, count: Int): Int {
        if (count <= 0) return 0
        return ((maxBytes - MMS_OVERHEAD_BYTES - textBytes) / count).coerceAtLeast(MIN_ATTACHMENT_BYTES)
    }

    /** Headers and the SMIL layout. */
    private const val MMS_OVERHEAD_BYTES = 6_000
    private const val MIN_ATTACHMENT_BYTES = 40_000
}
