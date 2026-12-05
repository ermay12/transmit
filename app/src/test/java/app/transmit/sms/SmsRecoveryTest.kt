package app.transmit.sms

import app.transmit.sms.SmsModeEntries.Entry
import app.transmit.sms.pdu.MmsMessageType
import app.transmit.sms.pdu.PduParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sends left "Sending" when the role went, and the one acknowledgement a downloaded MMS gets. */
class SmsRecoveryTest {
    @Test
    fun smsModeComingBackIsToldFromTheFirstStart() {
        val e = SmsModeEntries()
        assertEquals(Entry.FIRST, e.next(sms = true))
        assertNull(e.next(sms = true))
        assertNull(e.next(sms = false)) // the role went: Connect Google Messages
        assertEquals(Entry.RETURN, e.next(sms = true)) // "Keep using SMS in Transmit"
        assertNull(e.next(sms = true))
    }

    @Test
    fun aProcessThatStartsOutsideSmsModeComesBackIntoIt() {
        val e = SmsModeEntries()
        assertNull(e.next(sms = false)) // opened on Connect Google Messages, or onboarding
        assertEquals(Entry.RETURN, e.next(sms = true))
    }

    @Test
    fun afterTheRoleCameBackEverySendFromBeforeIsStuck() {
        val now = 1_733_400_000_000L
        // Back from another texting app: nothing could finish them meanwhile.
        assertEquals(now, StuckSends.cutoff(now, afterRoleLoss = true))
        // A fresh start: only ones too old to still be on their way.
        assertEquals(now - StuckSends.GRACE_MS, StuckSends.cutoff(now, afterRoleLoss = false))
    }

    @Test
    fun aDownloadedMmsGetsOneNotifyResponse() {
        val ack = MmsAck.choose("T-notification", "T-retrieve")
        assertTrue(ack is MmsAck.NotifyResp)
        assertEquals("T-notification", ack!!.transactionId)
        val pdu = PduParser.parse(ack.pdu())
        assertEquals(MmsMessageType.NOTIFYRESP_IND, pdu.messageType)
        assertEquals("T-notification", pdu.transactionId)
    }

    @Test
    fun withoutTheNotificationsIdTheRetrievedOneIsAcknowledged() {
        val ack = MmsAck.choose(null, "T-retrieve")
        assertTrue(ack is MmsAck.Acknowledge)
        assertEquals(MmsMessageType.ACKNOWLEDGE_IND, PduParser.parse(ack!!.pdu()).messageType)
        assertNull(MmsAck.choose(null, null))
        assertNull(MmsAck.choose("", " "))
    }
}
