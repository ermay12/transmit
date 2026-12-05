package app.transmit.sms

import app.transmit.messaging.EmergencyNumbers
import app.transmit.sms.SendPlan.Way
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SendPlanTest {
    private val usual = MmsLimits()

    @Test
    fun oneTextToOnePersonIsAnSmsInPartsIfLong() {
        assertEquals(Way.SMS, SendPlan.way(recipients = 1, attachments = 0, smsParts = 1, limits = usual))
        assertEquals(Way.SMS, SendPlan.way(recipients = 1, attachments = 0, smsParts = 5, limits = usual))
    }

    @Test
    fun picturesAndGroupsGoAsOneMms() {
        assertEquals(Way.MMS, SendPlan.way(recipients = 1, attachments = 1, smsParts = 1, limits = usual))
        assertEquals(Way.MMS, SendPlan.way(recipients = 3, attachments = 0, smsParts = 1, limits = usual))
    }

    @Test
    fun withoutGroupMmsAGroupTextIsAnSmsToEach() {
        assertEquals(Way.SMS_EACH, SendPlan.way(3, 0, 1, usual.copy(groupMms = false)))
        assertEquals(Way.SMS_EACH, SendPlan.way(3, 0, 1, usual.copy(mmsEnabled = false)))
    }

    @Test
    fun theCarrierCanTurnLongTextsIntoMms() {
        val threshold = usual.copy(smsToMmsAfterParts = 4)
        assertEquals(Way.SMS, SendPlan.way(1, 0, 4, threshold))
        assertEquals(Way.MMS, SendPlan.way(1, 0, 5, threshold))
        assertEquals(Way.MMS, SendPlan.way(1, 0, 2, usual.copy(multipartSms = false)))
        // No MMS at all: a long text still goes, in parts.
        assertEquals(Way.SMS, SendPlan.way(1, 0, 9, usual.copy(multipartSms = false, mmsEnabled = false)))
    }

    @Test
    fun emergencyTextsAlwaysGoAsSms() {
        assertEquals(Way.SMS, SendPlan.way(1, 1, 1, usual, emergency = true))
        assertEquals(Way.SMS, SendPlan.way(1, 0, 12, usual.copy(smsToMmsAfterParts = 2), emergency = true))
        assertEquals(Way.SMS_EACH, SendPlan.way(2, 0, 1, usual, emergency = true))
    }

    @Test
    fun attachmentsShareTheMmsLimit() {
        assertEquals((300 * 1024 - 6_000 - 1_000) / 2, SendPlan.bytesPerAttachment(300 * 1024, 1_000, 2))
        // Never below a size a photo can be squeezed into.
        assertEquals(40_000, SendPlan.bytesPerAttachment(100 * 1024, 0, 10))
        assertEquals(0, SendPlan.bytesPerAttachment(300 * 1024, 0, 0))
    }

    @Test
    fun wellKnownEmergencyNumbers() {
        assertTrue(EmergencyNumbers.isWellKnown("911"))
        assertTrue(EmergencyNumbers.isWellKnown("112"))
        assertFalse(EmergencyNumbers.isWellKnown("5551234567"))
        assertFalse(EmergencyNumbers.isWellKnown("911-555"))
    }
}
