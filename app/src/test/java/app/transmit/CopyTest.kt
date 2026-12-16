package app.transmit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Product decisions about wording, checked across every string resource. */
class CopyTest {
    @Test
    fun theFreeWeekIsGoneAndOnlyTheNewsMentionsATrial() {
        assertEquals(emptyMap<String, String>(), TestStrings.all.filterValues { it.contains("free week", ignoreCase = true) })
        assertEquals(setOf("notify_free_body"), TestStrings.all.filterValues { it.contains("trial", ignoreCase = true) }.keys)
        // The owner's wording (2026-12-16).
        assertEquals("Transmit is now free for everyone", TestStrings.all["notify_free_title"])
        assertEquals("No subscription or trial needed anymore", TestStrings.all["notify_free_body"])
    }

    /** The app never says it's free, which only makes people think of cost (owner, 2026-12-16), except in the news. */
    @Test
    fun onlyTheNewsSaysFree() {
        val free = TestStrings.all.filterValues { Regex("\\bfree\\b", RegexOption.IGNORE_CASE).containsMatchIn(it) }.keys
        assertEquals(setOf("notify_free_title"), free)
    }

    /**
     * Moving down from Plus is "Switch to Transmit", offered calmly beside Manage subscription: never called a
     * downgrade, and with no new words about cancelling (only the auto-renew line the Subscriptions policy asks for,
     * "…until you cancel in Google Play", and the dialogs' Cancel).
     */
    @Test
    fun plusMovesDownBySwitchingToTransmitAndNothingNewTalksAboutCancelling() {
        val downgrade = TestStrings.all.filterValues { v -> listOf("downgrad", "move down").any { v.contains(it, ignoreCase = true) } }
        assertEquals(emptyMap<String, String>(), downgrade)
        assertEquals("Switch to Transmit", TestStrings.all["plan_switch"])
        assertEquals("Paying too much? Switch to Transmit instead", TestStrings.all["plan_switch_instead"])
        assertEquals("Switches to Transmit on %1\$s", TestStrings.all["plan_switches_on"])
        // No Keep Plus: the way back to Plus is an upgrade once the switch has happened.
        assertEquals(emptyMap<String, String>(), TestStrings.all.filterKeys { it.startsWith("plan_keep_plus") })
        assertEquals(
            "Switching to Transmit on %1\$s. Changed your mind? You can upgrade back to Plus anytime after the switch.",
            TestStrings.all["plan_switch_pending_note"],
        )
        val cancelling = TestStrings.all.filterValues { it.contains("cancel", ignoreCase = true) }.keys
        assertEquals(setOf("action_cancel", "plan_auto_renew", "plan_auto_renew_no_price"), cancelling)
    }

    @Test
    fun theStringsAreRead() {
        assertTrue(TestStrings.all.size > 100)
    }
}
