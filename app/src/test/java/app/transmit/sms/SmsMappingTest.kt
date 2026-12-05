package app.transmit.sms

import app.transmit.messaging.DeliveryStatus
import app.transmit.messaging.Message
import app.transmit.messaging.MessageKind
import app.transmit.messaging.PhoneNumbers
import app.transmit.sms.SmsMapping.AddrRow
import app.transmit.sms.SmsMapping.MmsRow
import app.transmit.sms.SmsMapping.PartRow
import app.transmit.sms.SmsMapping.SmsRow
import app.transmit.sms.pdu.MmsAddrType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmsMappingTest {
    private fun mmsRow(
        id: Long = 7, box: Int = SmsMapping.MMS_INBOX, contentType: String? = "application/vnd.wap.multipart.related",
        date: Long = 1_700_000_000, messageType: Int = 0x84,
    ) = MmsRow(
        id = id, threadId = 3, date = date, dateSent = 0, box = box, read = false, messageType = messageType,
        subject = null, subjectCharset = 0, contentLocation = null, expiry = 0, size = 0, subId = 1, contentType = contentType,
    )

    private fun noAttachment(p: PartRow): Nothing = error("No attachment expected, got ${p.contentType}")

    @Test
    fun rcsMirroredIntoTheMmsStoreShowsAsAPlainText() {
        // What Google Messages writes for 1:1 RCS: ct_t text/plain, the words in a text part.
        val parts = listOf(PartRow(70, 7, "text/plain", null, "¿Cenamos a las ocho?"))
        val m = SmsMapping.mms(mmsRow(contentType = "text/plain"), parts, listOf(AddrRow("+15550001111", MmsAddrType.FROM)), emptySet(), ::noAttachment)
        assertEquals("m7-1700000000", m.key)
        assertEquals(MessageKind.RCS, m.kind)
        assertEquals("¿Cenamos a las ocho?", m.body)
        assertEquals("+15550001111", m.sender)
        assertTrue(m.attachments.isEmpty())
        assertFalse(m.mmsPending)
        assertEquals(1_700_000_000_000L, m.date)
        assertEquals(DeliveryStatus.RECEIVED, m.status)
    }

    @Test
    fun outgoingMirroredRcsHasNoSenderAndListsTheOtherPerson() {
        val parts = listOf(PartRow(71, 8, "text/plain", null, "On my way"))
        val addrs = listOf(AddrRow("+15559990000", MmsAddrType.FROM), AddrRow("+15550001111", MmsAddrType.TO))
        val m = SmsMapping.mms(mmsRow(id = 8, box = SmsMapping.MMS_SENT, contentType = "text/plain"), parts, addrs, setOf("5559990000"), ::noAttachment)
        assertTrue(m.outgoing)
        assertNull(m.sender)
        assertEquals(listOf("+15550001111"), m.recipients)
        assertEquals(DeliveryStatus.SENT, m.status)
    }

    @Test
    fun mmsTextJoinsTextPartsAndMediaLeavesOutTextAndSmil() {
        val parts = listOf(
            PartRow(1, 7, "application/smil", "smil.xml", "<smil/>"),
            PartRow(2, 7, "image/jpeg", "image0.jpg", null),
            PartRow(3, 7, "text/plain", "text_0.txt", "Look "),
            PartRow(4, 7, "TEXT/PLAIN", "text_1.txt", "at this"),
        )
        assertEquals("Look \nat this", SmsMapping.mmsText(parts))
        assertEquals(listOf(2L), SmsMapping.mediaParts(parts).map { it.id })
    }

    @Test
    fun groupMmsLeavesOutTheUserAndTheAddressToken() {
        val addrs = listOf(
            AddrRow("+15550001111", MmsAddrType.FROM), AddrRow("+15559990000", MmsAddrType.TO),
            AddrRow("+15552223333", MmsAddrType.TO), AddrRow(SimCards.INSERT_ADDRESS_TOKEN, MmsAddrType.CC),
        )
        val m = SmsMapping.mms(mmsRow(), emptyList(), addrs, setOf("(555) 999-0000"), ::noAttachment)
        assertEquals("+15550001111", m.sender)
        assertEquals(listOf("+15552223333"), m.recipients)
    }

    @Test
    fun aNotificationNotDownloadedIsPending() {
        val m = SmsMapping.mms(mmsRow(messageType = SmsMapping.MMS_TYPE_NOTIFICATION), emptyList(), emptyList(), emptySet(), ::noAttachment)
        assertTrue(m.mmsPending)
        assertEquals("⬇", SmsMapping.snippet(m.body, emptyList(), m.mmsPending))
    }

    @Test
    fun mmsDatesAreSecondsUnlessWrittenInMilliseconds() {
        assertEquals(1_700_000_000_000L, SmsMapping.millis(1_700_000_000L))
        assertEquals(1_700_000_000_123L, SmsMapping.millis(1_700_000_000_123L))
    }

    @Test
    fun smsStatuses() {
        assertEquals(DeliveryStatus.RECEIVED, SmsMapping.smsStatus(SmsMapping.SMS_INBOX, -1))
        assertEquals(DeliveryStatus.SENT, SmsMapping.smsStatus(SmsMapping.SMS_SENT, SmsMapping.SMS_STATUS_NONE))
        assertEquals(DeliveryStatus.SENT, SmsMapping.smsStatus(SmsMapping.SMS_SENT, SmsMapping.SMS_STATUS_PENDING))
        assertEquals(DeliveryStatus.DELIVERED, SmsMapping.smsStatus(SmsMapping.SMS_SENT, SmsMapping.SMS_STATUS_COMPLETE))
        assertEquals(DeliveryStatus.FAILED, SmsMapping.smsStatus(SmsMapping.SMS_SENT, SmsMapping.SMS_STATUS_FAILED))
        assertEquals(DeliveryStatus.FAILED, SmsMapping.smsStatus(SmsMapping.SMS_FAILED, -1))
        assertEquals(DeliveryStatus.SENDING, SmsMapping.smsStatus(SmsMapping.SMS_OUTBOX, -1))
        assertEquals(DeliveryStatus.SENDING, SmsMapping.smsStatus(SmsMapping.SMS_QUEUED, -1))
        assertEquals(DeliveryStatus.FAILED, SmsMapping.mmsStatus(SmsMapping.MMS_FAILED))
        assertEquals(DeliveryStatus.SENDING, SmsMapping.mmsStatus(SmsMapping.MMS_OUTBOX))
    }

    @Test
    fun smsRowsBecomeMessages() {
        val inbound = SmsMapping.sms(SmsRow(5, 3, "+15550001111", "Hola", 1000, 900, SmsMapping.SMS_INBOX, false, -1, 2, 0))
        assertEquals("s5-1000", inbound.key)
        assertEquals("+15550001111", inbound.sender)
        assertEquals(900L, inbound.dateSent)
        assertEquals(2, inbound.subId)
        val outbound = SmsMapping.sms(SmsRow(6, 3, "+15550001111", "Hi", 2000, 0, SmsMapping.SMS_SENT, true, -1, 2, 0))
        assertNull(outbound.sender)
        assertEquals(listOf("+15550001111"), outbound.recipients)
        assertEquals(2000L, outbound.dateSent)
    }

    @Test
    fun keysAreTheTransportsOwn() {
        assertEquals(false to 12L, SmsMapping.parseKey("s12-1733400000000"))
        assertEquals(true to 12L, SmsMapping.parseKey("m12-1733400000"))
        assertEquals(false to 12L, SmsMapping.parseKey("s12"))
        assertNull(SmsMapping.parseKey("g12"))
        assertNull(SmsMapping.parseKey("demo-1"))
        assertNull(SmsMapping.parseKey("s"))
    }

    @Test
    fun utf8SubjectsAreDecoded() {
        val stored = String("Fotos 📷".toByteArray(Charsets.UTF_8), Charsets.ISO_8859_1)
        assertEquals("Fotos 📷", SmsMapping.subject(stored, 106))
        assertEquals("plain", SmsMapping.subject("plain", 0))
        assertNull(SmsMapping.subject(" ", 106))
    }

    @Test
    fun snippets() {
        assertEquals("Hi", SmsMapping.snippet("Hi", listOf("image/jpeg"), false))
        assertEquals("📷", SmsMapping.snippet("", listOf("image/jpeg"), false))
        assertEquals("🎬", SmsMapping.snippet(" ", listOf("video/mp4"), false))
        assertEquals("📎", SmsMapping.snippet("", listOf("text/x-vcard"), false))
    }

    // ---- tapbacks --------------------------------------------------------------------------------

    private fun msg(id: Long, body: String, outgoing: Boolean, from: String? = "+15550001111", date: Long = id * 1000) = Message(
        key = "s$id", id = id, kind = MessageKind.SMS, threadId = 3, sender = if (outgoing) null else from,
        recipients = emptyList(), body = body, date = date, dateSent = date, outgoing = outgoing,
        status = if (outgoing) DeliveryStatus.SENT else DeliveryStatus.RECEIVED, read = true, subId = 1,
    )

    @Test
    fun tapbackTextsBecomeReactionsOnTheirTargets() {
        val newestFirst = listOf(
            msg(4, "Loved “See you at 8”", outgoing = false),
            msg(3, "Liked “Sounds good”", outgoing = true),
            msg(2, "Sounds good", outgoing = false),
            msg(1, "See you at 8", outgoing = true),
        )
        val out = SmsMapping.withTapbacks(newestFirst)
        assertEquals(4, out.size) // the texts stay; the chat hides them
        val mine = out.single { it.key == "s1" }.reactions.single()
        assertEquals("❤️", mine.emoji)
        assertFalse(mine.mine)
        assertEquals(listOf("+15550001111"), mine.others)
        val theirs = out.single { it.key == "s2" }.reactions.single()
        assertEquals("👍", theirs.emoji)
        assertTrue(theirs.mine)
    }

    @Test
    fun aRemovalTakesTheReactionBackAndANewerOneReplacesIt() {
        val removed = SmsMapping.withTapbacks(
            listOf(msg(3, "Removed a heart from “Dinner?”", outgoing = true), msg(2, "Loved “Dinner?”", outgoing = true), msg(1, "Dinner?", outgoing = false)),
        )
        assertTrue(removed.single { it.key == "s1" }.reactions.isEmpty())
        val switched = SmsMapping.withTapbacks(
            listOf(msg(3, "Laughed at “Dinner?”", outgoing = true), msg(2, "Loved “Dinner?”", outgoing = true), msg(1, "Dinner?", outgoing = false)),
        )
        assertEquals(listOf("😂"), switched.single { it.key == "s1" }.reactions.map { it.emoji })
    }

    @Test
    fun aTapbackWithoutItsTargetStaysAText() {
        val list = listOf(msg(2, "Loved “something long gone”", outgoing = false), msg(1, "Hi", outgoing = true))
        val out = SmsMapping.withTapbacks(list)
        assertTrue(out.all { it.reactions.isEmpty() })
    }

    // ---- group MMS: who's in it, without the user ---------------------------------------------------

    @Test
    fun knownOwnNumberIsLeftOut() {
        val o = SmsMapping.others("+15550001111", listOf("+15559990000", "+15552223333"), emptyList(), setOf("5559990000"), emptyList())
        assertEquals(listOf("+15550001111", "+15552223333"), o.addresses)
        assertNull(o.learned)
    }

    @Test
    fun oneToOneMmsTeachesTheUsersNumber() {
        val o = SmsMapping.others("+15550001111", listOf("+15559990000"), emptyList(), emptySet(), emptyList())
        assertEquals(listOf("+15550001111"), o.addresses)
        assertEquals("+15559990000", o.learned)
    }

    @Test
    fun anExistingGroupTellsWhichRecipientIsTheUser() {
        val existing = listOf(setOf("5550001111", "5552223333"), setOf("5550001111"))
        val o = SmsMapping.others("+15550001111", listOf("+15559990000", "+15552223333"), emptyList(), emptySet(), existing)
        assertEquals(listOf("+15550001111", "+15552223333"), o.addresses)
        assertEquals("+15559990000", o.learned)
    }

    /** Sent to a friend with the user as BCC (or from a broadcast list): the friend isn't the user. */
    @Test
    fun aSingleToThatIsAContactIsNotLearned() {
        val friend = "+15552223333"
        val o = SmsMapping.others("+15550001111", listOf(friend), emptyList(), emptySet(), emptyList(), isContact = { PhoneNumbers.same(it, friend) })
        assertEquals(listOf("+15550001111"), o.addresses)
        assertNull(o.learned)
    }

    @Test
    fun aSingleToWithItsOwn1to1ChatIsNotLearned() {
        val existing = listOf(setOf(PhoneNumbers.matchKey("+15552223333")))
        val o = SmsMapping.others("+15550001111", listOf("+15552223333"), emptyList(), emptySet(), existing)
        assertNull(o.learned)
    }

    @Test
    fun aGroupsOddOneOutThatIsAContactKeepsEveryone() {
        val existing = listOf(setOf(PhoneNumbers.matchKey("+15550001111"), PhoneNumbers.matchKey("+15552223333")))
        val o = SmsMapping.others(
            "+15550001111", listOf("+15559990000", "+15552223333"), emptyList(), emptySet(), existing,
            isContact = { PhoneNumbers.same(it, "+15559990000") },
        )
        assertEquals(3, o.addresses.size)
        assertNull(o.learned)
    }

    @Test
    fun aSimsOwnReportWinsOverALearnedNumber() {
        // SIM 1 reports its number; SIM 2 doesn't, so its learned one stands in.
        val reported = mapOf(1 to "+15559990000")
        val learned = mapOf(1 to "+15552223333", 2 to "+15554445555", OwnNumbers.UNKNOWN_SIM to "+15556667777")
        assertEquals(setOf("+15559990000", "+15554445555"), OwnNumbers.combine(reported, learned))
        // Nothing reported: everything learned counts, the SIM-less one too.
        assertEquals(setOf("+15552223333", "+15554445555", "+15556667777"), OwnNumbers.combine(emptyMap(), learned))
        assertTrue(OwnNumbers.learnsFor(2, reported))
        assertFalse(OwnNumbers.learnsFor(1, reported))
        assertFalse(OwnNumbers.learnsFor(OwnNumbers.UNKNOWN_SIM, reported))
        assertTrue(OwnNumbers.learnsFor(OwnNumbers.UNKNOWN_SIM, emptyMap()))
    }

    @Test
    fun aLearnedNumberThatTurnsOutToBeSomeoneElsesIsForgotten() {
        val learned = mapOf(1 to "+15552223333", 2 to "+15559990000")
        val contacts = setOf(PhoneNumbers.matchKey("+15552223333"))
        val existing = listOf(setOf(PhoneNumbers.matchKey("+15550001111")))
        val kept = OwnNumbers.revise(learned) { OwnNumbers.learnable(it, { n -> PhoneNumbers.matchKey(n) in contacts }, existing) }
        assertEquals(mapOf(2 to "+15559990000"), kept)
        assertFalse(OwnNumbers.learnable("+15550001111", { false }, existing))
        assertFalse(OwnNumbers.learnable(SimCards.INSERT_ADDRESS_TOKEN, { false }, emptyList()))
        assertFalse(OwnNumbers.learnable(" ", { false }, emptyList()))
        // A group the number is in says nothing either way.
        assertTrue(OwnNumbers.learnable("+15550001111", { false }, listOf(setOf(PhoneNumbers.matchKey("+15550001111"), "x"))))
    }

    @Test
    fun anUnknownGroupKeepsEveryone() {
        val o = SmsMapping.others("+15550001111", listOf("+15559990000", "+15552223333"), listOf(SimCards.INSERT_ADDRESS_TOKEN), emptySet(), emptyList())
        assertEquals(listOf("+15550001111", "+15559990000", "+15552223333"), o.addresses)
        assertNull(o.learned)
    }
}
