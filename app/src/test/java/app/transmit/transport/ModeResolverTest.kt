package app.transmit.transport

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The mode rules of docs/product/sms-mode.md, and the migration that keeps existing users where they are. */
class ModeResolverTest {
    private class FakeStore(override var mode: TransportMode? = null) : ModeStore

    private var role = false
    private var paired = false
    /** Whether the pairing works (the phone answered); a pairing does unless a test says otherwise. */
    private var connected: Boolean? = null
    private var onboarded = false

    private fun resolver(store: ModeStore) = ModeResolver(store, { role }, { paired }, { connected ?: paired }, { onboarded })

    // ---- the rules, in order ---------------------------------------------------------------------

    @Test
    fun holdingTheRoleIsSmsModeWhateverElse() {
        for (stored in TransportMode.entries) {
            assertEquals(AppMode.SMS, ModeRules.resolve(roleHeld = true, gmPaired = false, gmConnected = false, stored))
            assertEquals(AppMode.SMS, ModeRules.resolve(roleHeld = true, gmPaired = true, gmConnected = false, stored))
            assertEquals(AppMode.SMS, ModeRules.resolve(roleHeld = true, gmPaired = true, gmConnected = true, stored))
        }
    }

    @Test
    fun withoutTheRoleAPairingIsRcsMode() {
        for (stored in TransportMode.entries) assertEquals(AppMode.RCS, ModeRules.resolve(roleHeld = false, gmPaired = true, gmConnected = true, stored))
        // Still connecting, or not connected at all: RCS users and new installs are in RCS mode as always.
        for (stored in listOf(TransportMode.NONE, TransportMode.RCS)) {
            assertEquals(AppMode.RCS, ModeRules.resolve(roleHeld = false, gmPaired = true, gmConnected = false, stored))
        }
    }

    /** Leaving SMS mode, a stored pairing has to work first: it may have expired while SMS mode had it closed. */
    @Test
    fun leavingSmsModeAPairingCountsOnlyOnceConnected() {
        assertEquals(AppMode.CONNECT_GOOGLE_MESSAGES, ModeRules.resolve(roleHeld = false, gmPaired = true, gmConnected = false, TransportMode.SMS))
        assertEquals(AppMode.RCS, ModeRules.resolve(roleHeld = false, gmPaired = true, gmConnected = true, TransportMode.SMS))
    }

    @Test
    fun smsModeWithoutTheRoleAsksToConnectGoogleMessages() {
        assertEquals(AppMode.CONNECT_GOOGLE_MESSAGES, ModeRules.resolve(roleHeld = false, gmPaired = false, gmConnected = false, TransportMode.SMS))
    }

    /** Unpaired or logged out since: the inbox offers pairing again, as it always has. No onboarding for them. */
    @Test
    fun rcsModeWithoutAPairingStaysRcs() {
        assertEquals(AppMode.RCS, ModeRules.resolve(roleHeld = false, gmPaired = false, gmConnected = false, TransportMode.RCS))
    }

    @Test
    fun nothingSetUpIsOnboarding() {
        assertEquals(AppMode.ONBOARDING, ModeRules.resolve(roleHeld = false, gmPaired = false, gmConnected = false, TransportMode.NONE))
    }

    @Test
    fun onlySmsModeReadsTheSmsProvider() {
        assertEquals(TransportMode.SMS, ModeRules.transport(AppMode.SMS))
        for (mode in AppMode.entries - AppMode.SMS) assertEquals(TransportMode.RCS, ModeRules.transport(mode))
    }

    // ---- what's stored ---------------------------------------------------------------------------

    @Test
    fun theModeInUseIsStored() {
        val store = FakeStore(TransportMode.NONE)
        role = true
        assertEquals(AppMode.SMS, resolver(store).state.value)
        assertEquals(TransportMode.SMS, store.mode)
    }

    /** The role given away keeps SMS stored, so every open asks to connect Google Messages until something's set up. */
    @Test
    fun losingTheRoleKeepsSmsStored() {
        val store = FakeStore(TransportMode.NONE)
        role = true
        val modes = resolver(store)
        role = false
        assertEquals(AppMode.CONNECT_GOOGLE_MESSAGES, modes.refresh())
        assertEquals(AppMode.CONNECT_GOOGLE_MESSAGES, modes.state.value)
        assertEquals(TransportMode.SMS, store.mode)
        // Twice: still asking.
        assertEquals(AppMode.CONNECT_GOOGLE_MESSAGES, modes.refresh())
    }

    /** Pairing from Connect Google Messages switches to RCS mode for good; an old session still valid does it at once. */
    @Test
    fun pairingAfterTheRoleWentIsRcsMode() {
        val store = FakeStore(TransportMode.SMS)
        val modes = resolver(store)
        assertEquals(AppMode.CONNECT_GOOGLE_MESSAGES, modes.state.value)
        paired = true
        assertEquals(AppMode.RCS, modes.refresh())
        assertEquals(TransportMode.RCS, store.mode)
        // Unpairing later doesn't send them back to Connect Google Messages.
        paired = false
        assertEquals(AppMode.RCS, modes.refresh())
    }

    /**
     * The role given away while an old Google Messages pairing is still stored: SMS stays stored, and the user is on
     * Connect Google Messages, until the phone answers. If the session had expired, the bridge logs out and the user
     * is still there, with "Keep using SMS in Transmit", never in RCS mode's Disconnected inbox.
     */
    @Test
    fun anExpiredPairingAfterTheRoleWentStillAsksToConnect() {
        val store = FakeStore(TransportMode.NONE)
        role = true
        paired = true
        connected = false
        val modes = resolver(store)
        assertEquals(AppMode.SMS, modes.state.value)
        role = false
        // Connecting with the old session.
        assertEquals(AppMode.CONNECT_GOOGLE_MESSAGES, modes.refresh())
        assertEquals(TransportMode.SMS, store.mode)
        // It had expired: Google Messages ended it, so the pairing is gone.
        paired = false
        assertEquals(AppMode.CONNECT_GOOGLE_MESSAGES, modes.refresh())
        assertEquals(TransportMode.SMS, store.mode)
        // A new process (days later): still asked.
        assertEquals(AppMode.CONNECT_GOOGLE_MESSAGES, resolver(store).state.value)
        // Keep using SMS in Transmit.
        role = true
        assertEquals(AppMode.SMS, modes.refresh())
    }

    /** A stored pairing that still works: RCS mode, and stored as such, once the phone answers; for good after that. */
    @Test
    fun aWorkingPairingAfterTheRoleWentIsRcsOnceConnected() {
        val store = FakeStore(TransportMode.SMS)
        paired = true
        connected = false
        val modes = resolver(store)
        assertEquals(AppMode.CONNECT_GOOGLE_MESSAGES, modes.state.value)
        assertEquals(TransportMode.SMS, store.mode)
        connected = true
        assertEquals(AppMode.RCS, modes.refresh())
        assertEquals(TransportMode.RCS, store.mode)
        // Offline later, or logged out: RCS mode's inbox (with its Pair banner), as for any RCS user.
        connected = false
        assertEquals(AppMode.RCS, modes.refresh())
        paired = false
        assertEquals(AppMode.RCS, modes.refresh())
    }

    @Test
    fun takingTheRoleBackIsSmsModeAgain() {
        val store = FakeStore(TransportMode.SMS)
        val modes = resolver(store)
        role = true
        assertEquals(AppMode.SMS, modes.refresh())
        assertEquals(TransportMode.SMS, store.mode)
    }

    @Test
    fun anRcsUserGivenTheRoleIsSmsMode() {
        val store = FakeStore(TransportMode.RCS)
        paired = true
        val modes = resolver(store)
        assertEquals(AppMode.RCS, modes.state.value)
        role = true
        assertEquals(AppMode.SMS, modes.refresh())
        assertEquals(TransportMode.SMS, store.mode)
    }

    // ---- migration -------------------------------------------------------------------------------

    @Test
    fun migrationKeepsAnyoneWhoPairedInRcsMode() {
        assertEquals(TransportMode.RCS, ModeRules.migrated(gmPaired = true, onboarded = false))
        assertEquals(TransportMode.RCS, ModeRules.migrated(gmPaired = false, onboarded = true))
        assertEquals(TransportMode.RCS, ModeRules.migrated(gmPaired = true, onboarded = true))
        assertEquals(TransportMode.NONE, ModeRules.migrated(gmPaired = false, onboarded = false))
    }

    /** Paired now: RCS at once, before the migration has even run. */
    @Test
    fun aPairedExistingInstallIsRcsFromTheStart() = runTest {
        val store = FakeStore(null)
        paired = true
        val modes = resolver(store)
        assertEquals(AppMode.RCS, modes.state.value)
        assertEquals(TransportMode.RCS, store.mode)
        modes.migrate()
        assertEquals(AppMode.RCS, modes.state.value)
    }

    /** Onboarded, then logged out or unpaired: still RCS mode, with the inbox offering pairing, as before. */
    @Test
    fun anOnboardedExistingInstallWithoutAPairingStaysRcs() = runTest {
        val store = FakeStore(null)
        onboarded = true
        val modes = resolver(store)
        // Not migrated yet: nothing is stored, and it shows Google Messages' workspace either way.
        assertNull(store.mode)
        assertEquals(TransportMode.RCS, ModeRules.transport(modes.state.value))
        modes.migrate()
        assertEquals(TransportMode.RCS, store.mode)
        assertEquals(AppMode.RCS, modes.state.value)
    }

    /** Never got past pairing: the new onboarding. Their languages are in settings, which nothing here touches. */
    @Test
    fun anInstallThatNeverPairedGetsOnboarding() = runTest {
        val store = FakeStore(null)
        val modes = resolver(store)
        modes.migrate()
        assertEquals(TransportMode.NONE, store.mode)
        assertEquals(AppMode.ONBOARDING, modes.state.value)
        // It ran once: finishing onboarding later doesn't make it RCS by itself.
        onboarded = true
        modes.migrate()
        assertEquals(TransportMode.NONE, store.mode)
    }

    @Test
    fun migrationLeavesAStoredModeAlone() = runTest {
        val store = FakeStore(TransportMode.SMS)
        onboarded = true
        val modes = resolver(store)
        modes.migrate()
        assertEquals(TransportMode.SMS, store.mode)
        assertEquals(AppMode.CONNECT_GOOGLE_MESSAGES, modes.state.value)
    }
}
