package app.transmit.ui.modes

import android.content.Intent
import app.transmit.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    /** Opened afresh at its main screen, where it asks to be the default, not resumed wherever it was left. */
    @Test
    fun messagesOpensAfreshAtItsMainScreen() {
        assertTrue(GoogleMessages.LAUNCH_FLAGS and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        assertTrue(GoogleMessages.LAUNCH_FLAGS and Intent.FLAG_ACTIVITY_CLEAR_TASK != 0)
    }
}
