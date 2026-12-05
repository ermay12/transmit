package app.transmit.sms

import app.transmit.messaging.DeliveryStatus
import app.transmit.sms.SmsMapping.AddrMessage
import app.transmit.sms.SmsMapping.AddrRow
import app.transmit.sms.SmsMapping.SmsRow
import app.transmit.sms.pdu.MmsAddrType.CC
import app.transmit.sms.pdu.MmsAddrType.FROM
import app.transmit.sms.pdu.MmsAddrType.TO
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * RCS groups and business chats that Google Messages kept in the phone's store (seen on a Pixel, Android 17), the
 * error codes of received texts, and message keys over reused ids. Made-up numbers and ids throughout.
 */
class SmsStandInsTest {
    private val me = "+15550000000"
    private val ana = "+15551110000"
    private val ben = "+15552220000"
    private val group = "r1abcdefgh2ijkl==@rcs.google.com"
    private val bot = "a1bc2d3efgh4ijkl5mnop@bot.rcs.google.com"
    private val agent = "acme_x1y2z3w4_agent@rbm.goog"

    // How Google Messages writes a group's messages: received FROM the sender, TO the user, CC the whole group; sent
    // FROM the user, TO everyone else.
    private fun received(from: String) = AddrMessage(false, listOf(AddrRow(ana, CC), AddrRow(ben, CC), AddrRow(from, FROM), AddrRow(me, TO)))
    private val sent = AddrMessage(true, listOf(AddrRow(me, FROM), AddrRow(ana, TO), AddrRow(ben, TO)))

    @Test
    fun anRcsGroupsPeopleComeFromItsMessagesWithoutTheUser() {
        assertEquals(listOf(ana, ben), SmsMapping.rcsGroupPeople(listOf(received(ana), sent), own = setOf(me)))
    }

    @Test
    fun theUserIsKnownFromTheMessagesWhenTheSimDoesntSay() {
        // A sent one's sender is the user.
        assertEquals(listOf(ana, ben), SmsMapping.rcsGroupPeople(listOf(sent), own = emptySet()))
        // So is a received one's TO, beside the CCs.
        assertEquals(listOf(ana, ben), SmsMapping.rcsGroupPeople(listOf(received(ben)), own = emptySet()))
        // Differently written numbers are one person.
        assertEquals(listOf(ana, ben), SmsMapping.rcsGroupPeople(listOf(received(ana)), own = setOf("(555) 000-0000")))
    }

    @Test
    fun anRcsGroupsPeopleAreNumbersOnly() {
        val odd = AddrMessage(false, listOf(AddrRow(group, FROM), AddrRow(SimCards.INSERT_ADDRESS_TOKEN, TO), AddrRow(ana, CC)))
        assertEquals(listOf(ana), SmsMapping.rcsGroupPeople(listOf(odd), own = setOf(me)))
        assertEquals(emptyList<String>(), SmsMapping.rcsGroupPeople(emptyList(), own = setOf(me)))
    }

    @Test
    fun aBusinessChatIsWithItsAgent() {
        val messages = listOf(
            AddrMessage(false, listOf(AddrRow(agent, CC), AddrRow(agent, FROM), AddrRow(me, TO))),
            AddrMessage(true, listOf(AddrRow(me, FROM), AddrRow(agent, TO))),
        )
        assertEquals(agent, SmsMapping.businessAddress(messages, bot))
        // No messages to go by: the conversation's own stand-in, shown as "Business chat".
        assertEquals(bot, SmsMapping.businessAddress(emptyList(), bot))
    }

    @Test
    fun standInConversationsAreReadOnly() {
        assertTrue(SmsMapping.readOnly(listOf(group)))
        assertTrue(SmsMapping.readOnly(listOf(bot)))
        assertFalse(SmsMapping.readOnly(listOf(ana)))
        assertFalse(SmsMapping.readOnly(listOf(ana, ben)))
        assertFalse(SmsMapping.readOnly(listOf("someone@example.com")))
    }

    @Test
    fun oneRcsGroupKeptAsTwoThreadsIsOneConversation() {
        val merged = SmsMapping.mergedThreads(
            listOf(
                748L to listOf(group), 7L to listOf(group),
                // A different group, a business, a 1:1 and an MMS group: each its own.
                9L to listOf("z9==@rcs.google.com"), 10L to listOf(bot), 11L to listOf(ana), 12L to listOf(ana, ben), 13L to listOf(ana, ben),
            ),
        )
        assertEquals(mapOf(7L to listOf(7L, 748L), 748L to listOf(7L, 748L)), merged)
        // Only the same text: two groups whose ids differ only in case are two groups.
        assertEquals(emptyMap<Long, List<Long>>(), SmsMapping.mergedThreads(listOf(1L to listOf("aB==@rcs.google.com"), 2L to listOf("Ab==@rcs.google.com"))))
    }

    @Test
    fun onlyAFailedMessageHasAnError() {
        // A Pixel's store says -1 for every received text.
        val received = SmsMapping.sms(SmsRow(5, 3, ana, "Hola", 1000, 900, SmsMapping.SMS_INBOX, false, -1, 2, errorCode = -1))
        assertEquals(0, received.errorCode)
        assertEquals(0, SmsMapping.sms(SmsRow(6, 3, ana, "Hi", 1000, 900, SmsMapping.SMS_SENT, true, -1, 2, errorCode = 7)).errorCode)
        assertEquals(21, SmsMapping.sms(SmsRow(7, 3, ana, "Hi", 1000, 900, SmsMapping.SMS_FAILED, true, -1, 2, errorCode = 21)).errorCode)
        // Transmit's own marker for a message left in the outbox isn't a radio error.
        assertEquals(0, SmsMapping.errorCode(DeliveryStatus.FAILED, SmsMapping.ERROR_LEFT_IN_OUTBOX))
        assertEquals(0, SmsMapping.errorCode(DeliveryStatus.FAILED, -1))
    }

    @Test
    fun aReusedIdIsAnotherMessagesKey() {
        // The store has no AUTOINCREMENT: delete the newest text and the next one gets its id.
        val old = SmsMapping.sms(SmsRow(40, 3, ana, "Old one. With two sentences.", 1_733_400_000_000, 0, SmsMapping.SMS_INBOX, true, -1, 1, 0))
        val new = SmsMapping.sms(SmsRow(40, 3, ana, "New one", 1_733_400_090_000, 0, SmsMapping.SMS_INBOX, false, -1, 1, 0))
        assertNotEquals(old.key, new.key)
        assertEquals(false to 40L, SmsMapping.parseKey(new.key))
        assertNotEquals(SmsMapping.mmsKey(40, 1_733_400_000), SmsMapping.mmsKey(40, 1_733_400_090))
        assertEquals(true to 40L, SmsMapping.parseKey(SmsMapping.mmsKey(40, 1_733_400_090)))
        // SMS and MMS rows with the same id and date stay apart.
        assertNotEquals(SmsMapping.smsKey(40, 5), SmsMapping.mmsKey(40, 5))
    }
}
