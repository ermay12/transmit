package app.transmit.transport

import app.transmit.analytics.Analytics
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The mode's user property, `sms_role_lost`, and the trip to Google Messages from Turn on RCS. */
class ModeAnalyticsTest {
    private class FakeStore(override var lastMode: AppMode? = null, override var rcsSetupPending: Boolean = false) : ModeAnalyticsStore

    private val events = mutableListOf<Pair<String, Map<String, String>>>()
    private val properties = mutableListOf<Pair<String, String?>>()

    @Before
    fun record() {
        Analytics.sink = object : Analytics.Sink {
            override fun event(name: String, params: Map<String, String>) {
                events += name to params
            }

            override fun property(name: String, value: String?) {
                properties += name to value
            }
        }
    }

    @After
    fun stop() {
        Analytics.sink = null
    }

    private fun names() = events.map { it.first }

    @Test
    fun theModeIsAUserProperty() {
        val a = ModeAnalytics(FakeStore())
        a.onMode(AppMode.ONBOARDING)
        a.onMode(AppMode.SMS)
        a.onMode(AppMode.CONNECT_GOOGLE_MESSAGES)
        a.onMode(AppMode.RCS)
        assertEquals(listOf("mode" to "none", "mode" to "sms", "mode" to "connect", "mode" to "rcs"), properties)
    }

    @Test
    fun losingTheRoleIsCountedOnce() {
        val store = FakeStore()
        val a = ModeAnalytics(store)
        a.onMode(AppMode.SMS)
        a.onMode(AppMode.SMS)
        assertTrue(events.isEmpty())
        a.onMode(AppMode.CONNECT_GOOGLE_MESSAGES)
        a.onMode(AppMode.CONNECT_GOOGLE_MESSAGES)
        assertEquals(listOf("sms_role_lost"), names())
    }

    /** The role went while Transmit wasn't running: the next start, a new process, still counts it. */
    @Test
    fun losingTheRoleWhileClosedCountsAtTheNextStart() {
        val store = FakeStore()
        ModeAnalytics(store).onMode(AppMode.SMS)
        ModeAnalytics(store).onMode(AppMode.CONNECT_GOOGLE_MESSAGES)
        assertEquals(listOf("sms_role_lost"), names())
        // Straight to RCS mode (a Google Messages pairing was still stored) counts as losing it too.
        events.clear()
        ModeAnalytics(store).onMode(AppMode.SMS)
        ModeAnalytics(store).onMode(AppMode.RCS)
        assertEquals(listOf("sms_role_lost"), names())
    }

    @Test
    fun rcsModeComingAndGoingIsNoLoss() {
        val a = ModeAnalytics(FakeStore())
        a.onMode(AppMode.ONBOARDING)
        a.onMode(AppMode.RCS)
        a.onMode(AppMode.ONBOARDING)
        a.onMode(AppMode.RCS)
        assertTrue(events.isEmpty())
    }

    @Test
    fun comingBackFromGoogleMessagesIsCountedOnceWithWhetherTheUserSwitched() {
        val store = FakeStore()
        val a = ModeAnalytics(store)
        a.resumed(AppMode.SMS)
        assertTrue("no trip, nothing to count", events.isEmpty())
        a.rcsSetupOpened(from = "inbox", opened = "messages")
        assertEquals("rcs_setup_opened_messages" to mapOf("from" to "inbox", "opened" to "messages"), events.last())
        // Days later, a new process: still the return from that trip. The role went meanwhile.
        ModeAnalytics(store).resumed(AppMode.CONNECT_GOOGLE_MESSAGES)
        assertEquals("rcs_setup_returned" to mapOf("switched" to "yes"), events.last())
        ModeAnalytics(store).resumed(AppMode.CONNECT_GOOGLE_MESSAGES)
        assertEquals(2, events.size)
        assertFalse(store.rcsSetupPending)
    }

    @Test
    fun comingBackStillInSmsModeIsNotASwitch() {
        val a = ModeAnalytics(FakeStore())
        a.rcsSetupOpened(from = "settings", opened = "play")
        a.resumed(AppMode.SMS)
        assertEquals("rcs_setup_returned" to mapOf("switched" to "no"), events.last())
    }
}
