package app.transmit.messaging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Google Messages' stand-in addresses for RCS groups and businesses are never shown raw. Made-up ids throughout. */
class RcsAddressesTest {
    private val group = "r1abcdefgh2ijklmno3pqrstuvwxyz0123456789abcdefghijklmnopqrstuvwxyz012345678==@rcs.google.com"
    private val bot = "a1bc2d3efgh4ijkl5mnopqrstu678vw90x1y2z3abcdefgh4ijkl5mnop@bot.rcs.google.com"
    private val agent = "acme-bank_x1y2z3w4_agent@rbm.goog"

    @Test
    fun standInsAreToldApart() {
        assertEquals(RcsAddresses.Kind.GROUP, RcsAddresses.kind(group))
        assertEquals(RcsAddresses.Kind.BUSINESS, RcsAddresses.kind(bot))
        assertEquals(RcsAddresses.Kind.BUSINESS, RcsAddresses.kind(agent))
        assertEquals(RcsAddresses.Kind.GROUP, RcsAddresses.kind(group.uppercase()))
        // Phone numbers, short codes and real email addresses (an email-to-SMS gateway) aren't stand-ins.
        assertNull(RcsAddresses.kind("+15550001111"))
        assertNull(RcsAddresses.kind("93557"))
        assertNull(RcsAddresses.kind("someone@example.com"))
        assertNull(RcsAddresses.kind("alerts@tmobile.net"))
        assertNull(RcsAddresses.kind("@rcs.google.com"))
    }

    @Test
    fun aBusinessIsNamedFromItsAgentIdWhereItHasOne() {
        assertEquals("Acme Bank", RcsAddresses.businessName(agent))
        assertEquals("Pizza Place", RcsAddresses.businessName("pizza_place_abcdefgh_agent@rbm.goog"))
        assertEquals("Acme", RcsAddresses.businessName("sip:acme_a1b2c3d4_agent@rbm.goog"))
        // No readable name: an opaque id, the conversation's own stand-in, or nothing but digits.
        assertNull(RcsAddresses.businessName("abcdefgh@rbm.goog"))
        assertNull(RcsAddresses.businessName(bot))
        assertNull(RcsAddresses.businessName("1234_a1b2c3d4_agent@rbm.goog"))
        assertNull(RcsAddresses.businessName("acme_a1b2c3d4_agent@example.com"))
    }

    @Test
    fun standInsShowAsLabels() {
        assertEquals("RCS group", PhoneNumbers.format(group))
        assertEquals("Business chat", PhoneNumbers.format(bot))
        assertEquals("Business chat", PhoneNumbers.format("abcdefgh@rbm.goog"))
        assertEquals("Acme Bank", PhoneNumbers.format(agent))
        assertFalse(PhoneNumbers.format(group).contains('@'))
        // An email address still shows as it is.
        assertEquals("someone@example.com", PhoneNumbers.format("someone@example.com"))
        assertTrue(RcsAddresses.isStandIn(group))
    }
}
