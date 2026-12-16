package app.transmit.transport

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Where every open of the app lands (docs/product/sms-mode.md): the mode rules ([ModeResolver]) and the routing on top
 * of them ([Roots]), for each combination of the SMS role, a Google Messages pairing, the stored mode and onboarding.
 */
class RootsTest {
    private class FakeStore(override var mode: TransportMode? = null) : ModeStore

    private var role = false
    private var paired = false
    /** Whether the pairing works (the phone answered); a pairing does unless a test says otherwise. */
    private var connected: Boolean? = null
    private var onboarded = false

    private fun resolver(store: ModeStore) = ModeResolver(store, { role }, { paired }, { connected ?: paired }, { onboarded })

    /** Opening the app: the resolver re-decides (MainActivity.onResume) and the root follows. */
    private fun open(modes: ModeResolver) = Roots.of(modes.refresh(), onboarded)

    // ---- every combination -----------------------------------------------------------------------

    @Test
    fun everyCombinationRoutesByTheRules() {
        val bools = listOf(false, true)
        for (stored in TransportMode.entries) for (r in bools) for (p in bools) for (k in bools) for (o in bools) {
            // Connected without a pairing can't happen.
            if (k && !p) continue
            val root = Roots.of(ModeRules.resolve(r, p, k, stored), o)
            val expected = when {
                // Ready to text: the inbox, or onboarding still to finish (translation to turn on). Leaving SMS mode,
                // a pairing counts once it's connected.
                r || (p && (k || stored != TransportMode.SMS)) -> if (o) Root.INBOX else Root.ONBOARDING
                stored == TransportMode.SMS -> Root.CONNECT_GOOGLE_MESSAGES
                stored == TransportMode.RCS -> if (o) Root.INBOX else Root.ONBOARDING
                // Nothing stored: a new install, or an onboarded one waiting for its one-time migration (it becomes RCS).
                else -> if (o) Root.INBOX else Root.ONBOARDING
            }
            assertEquals("stored=$stored role=$r paired=$p connected=$k onboarded=$o", expected, root)
        }
    }

    @Test
    fun aNewInstallOnboards() {
        val modes = resolver(FakeStore(null))
        assertEquals(Root.ONBOARDING, open(modes))
    }

    /** Granting the role mid-onboarding doesn't jump to the inbox: onboarding turns translation on first. */
    @Test
    fun theRoleGrantedDuringOnboardingStaysInOnboardingUntilItFinishes() {
        val store = FakeStore(TransportMode.NONE)
        val modes = resolver(store)
        role = true
        assertEquals(Root.ONBOARDING, open(modes))
        assertEquals(TransportMode.SMS, store.mode)
        onboarded = true
        assertEquals(Root.INBOX, open(modes))
        assertEquals(AppMode.SMS, modes.state.value)
    }

    /** Left after granting the role, before translation was turned on; back days later (a new process): onboarding again. */
    @Test
    fun leavingOnboardingAfterTheRoleComesBackToOnboarding() {
        val store = FakeStore(TransportMode.NONE)
        role = true
        resolver(store)
        val later = resolver(store)
        assertEquals(Root.ONBOARDING, Roots.of(later.state.value, onboarded = false))
        assertEquals(AppMode.SMS, later.state.value)
    }

    @Test
    fun theRcsPathOnboardsThenOpensTheInbox() {
        val store = FakeStore(TransportMode.NONE)
        val modes = resolver(store)
        paired = true
        assertEquals(Root.ONBOARDING, open(modes))
        onboarded = true
        assertEquals(Root.INBOX, open(modes))
        assertEquals(TransportMode.RCS, store.mode)
    }

    // ---- existing users see nothing new ----------------------------------------------------------

    @Test
    fun existingRcsUsersGoStraightToTheInboxPairedOrNot() = runTest {
        onboarded = true
        for (p in listOf(true, false)) {
            paired = p
            assertEquals(Root.INBOX, open(resolver(FakeStore(TransportMode.RCS))))
            // From before modes existed: the inbox before and after the one-time migration, never onboarding.
            val fresh = resolver(FakeStore(null))
            assertEquals(Root.INBOX, Roots.of(fresh.state.value, onboarded))
            fresh.migrate()
            assertEquals(Root.INBOX, open(fresh))
            assertFalse(Roots.rcsBanner(fresh.state.value))
        }
    }

    // ---- Connect Google Messages, however long the user is away -----------------------------------

    @Test
    fun losingTheRoleShowsConnectGoogleMessagesOnEveryOpen() {
        val store = FakeStore(TransportMode.NONE)
        onboarded = true
        role = true
        val modes = resolver(store)
        assertEquals(Root.INBOX, open(modes))
        // Made Google Messages the default while away.
        role = false
        repeat(3) { assertEquals(Root.CONNECT_GOOGLE_MESSAGES, open(modes)) }
        // Days later, after Android ended the process: still asked.
        val later = resolver(store)
        assertEquals(Root.CONNECT_GOOGLE_MESSAGES, Roots.of(later.state.value, onboarded))
        assertEquals(Root.CONNECT_GOOGLE_MESSAGES, open(later))
        assertEquals(TransportMode.SMS, store.mode)
    }

    /** Even when the role went before onboarding finished: there's nothing to read without it. */
    @Test
    fun connectGoogleMessagesDoesNotDependOnOnboarding() {
        assertEquals(Root.CONNECT_GOOGLE_MESSAGES, Roots.of(AppMode.CONNECT_GOOGLE_MESSAGES, onboarded = false))
        assertEquals(Root.CONNECT_GOOGLE_MESSAGES, Roots.of(AppMode.CONNECT_GOOGLE_MESSAGES, onboarded = true))
    }

    @Test
    fun connectingGoogleMessagesOpensTheRcsInboxForGood() {
        val store = FakeStore(TransportMode.SMS)
        onboarded = true
        val modes = resolver(store)
        assertEquals(Root.CONNECT_GOOGLE_MESSAGES, open(modes))
        // Left Connect Google Messages half-way (signed in, never tapped the emoji), came back: still asked.
        assertEquals(Root.CONNECT_GOOGLE_MESSAGES, open(modes))
        paired = true
        assertEquals(Root.INBOX, open(modes))
        assertEquals(AppMode.RCS, modes.state.value)
        assertFalse(Roots.rcsBanner(modes.state.value))
        // Unpaired later: RCS mode's inbox with its Pair banner, not Connect Google Messages.
        paired = false
        assertEquals(Root.INBOX, open(modes))
    }

    /**
     * An old Google Messages session that's still stored reconnects without asking: Connect Google Messages shows while
     * it connects, then the inbox opens by itself.
     */
    @Test
    fun aStoredPairingThatWorksReconnectsWithoutAsking() {
        val store = FakeStore(TransportMode.SMS)
        onboarded = true
        paired = true
        connected = false
        val modes = resolver(store)
        assertEquals(Root.CONNECT_GOOGLE_MESSAGES, open(modes))
        connected = true
        assertEquals(Root.INBOX, open(modes))
        assertEquals(TransportMode.RCS, store.mode)
    }

    /** One that had expired: Connect Google Messages stays, with Keep using SMS, never the Disconnected inbox. */
    @Test
    fun aStoredPairingThatExpiredKeepsConnectGoogleMessages() {
        val store = FakeStore(TransportMode.SMS)
        onboarded = true
        paired = true
        connected = false
        val modes = resolver(store)
        assertEquals(Root.CONNECT_GOOGLE_MESSAGES, open(modes))
        // The bridge was told the pairing ended, and dropped it.
        paired = false
        repeat(2) { assertEquals(Root.CONNECT_GOOGLE_MESSAGES, open(modes)) }
        assertEquals(Root.CONNECT_GOOGLE_MESSAGES, Roots.of(resolver(store).state.value, onboarded))
        assertEquals(TransportMode.SMS, store.mode)
        role = true
        assertEquals(Root.INBOX, open(modes))
        assertTrue(Roots.rcsBanner(modes.state.value))
    }

    @Test
    fun keepingSmsTakesTheRoleBackToTheSmsInbox() {
        val store = FakeStore(TransportMode.SMS)
        onboarded = true
        val modes = resolver(store)
        assertEquals(Root.CONNECT_GOOGLE_MESSAGES, open(modes))
        role = true
        assertEquals(Root.INBOX, open(modes))
        assertTrue(Roots.rcsBanner(modes.state.value))
    }

    // ---- SMS mode's inbox ------------------------------------------------------------------------

    @Test
    fun onlySmsModeShowsTheRcsBanner() {
        assertTrue(Roots.rcsBanner(AppMode.SMS))
        for (mode in AppMode.entries - AppMode.SMS) assertFalse(Roots.rcsBanner(mode))
    }

    /** After a subscription, SMS mode keeps texting: the plans never open by themselves over the inbox or a chat. */
    @Test
    fun aSubscriptionEndingOpensThePlansOnlyOutsideSmsMode() {
        assertFalse(Roots.plansOpenOnEnd(AppMode.SMS))
        // RCS mode keeps today's behavior.
        assertTrue(Roots.plansOpenOnEnd(AppMode.RCS))
        assertTrue(Roots.plansOpenOnEnd(AppMode.ONBOARDING))
        assertTrue(Roots.plansOpenOnEnd(AppMode.CONNECT_GOOGLE_MESSAGES))
    }
}
