package app.transmit.ui.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CanTextTest {
    @Test
    fun onlyPeopleWithPhoneNumbers() {
        assertTrue(canText(listOf("+15555550102", "(555) 555-0103")))
        assertFalse("not known yet", canText(emptyList()))
        assertFalse("a group whose people aren't known", canText(listOf("abc123==@rcs.google.com")))
        assertFalse("a business", canText(listOf("acme_x1y2z3w4_agent@rbm.goog")))
        assertFalse("someone without a number", canText(listOf("+15555550102", "someone@example.com")))
    }
}
