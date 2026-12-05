package app.transmit.ui.modes

import app.transmit.R
import org.junit.Assert.assertEquals
import org.junit.Test

/** Turn on RCS's step 1 and its button say the same thing: open Google Messages, or get it first. */
class GoogleMessagesTest {
    @Test
    fun installedOpensMessages() {
        assertEquals(R.string.rcs_open_messages, GoogleMessages.openLabel(installed = true))
    }

    @Test
    fun notOpenableGetsItFromPlay() {
        assertEquals(R.string.rcs_get_messages, GoogleMessages.openLabel(installed = false))
    }
}
