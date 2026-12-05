package app.transmit.gm

import app.transmit.messaging.LinkIssue
import app.transmit.messaging.LinkState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The inbox and chats see Google Messages' state as a [LinkState], and show exactly what they showed for it before. */
class GmLinkStateTest {
    @Test
    fun unpairedAndLoggedOutAreNotLinked() {
        assertEquals(LinkState.Unlinked, linkState(BridgeState.Unpaired))
        assertEquals(LinkState.Lost("Pair again"), linkState(BridgeState.LoggedOut("Pair again")))
        assertFalse(linkState(BridgeState.Unpaired).linked)
        assertFalse(linkState(BridgeState.LoggedOut("Pair again")).linked)
    }

    /** Home never offered pairing over a pairing under way, even a failed one. */
    @Test
    fun aPairingCountsAsLinked() {
        assertEquals(LinkState.Linking, linkState(BridgeState.Pairing(google = true, emoji = "🦊")))
        assertTrue(linkState(BridgeState.Pairing(error = "Pairing failed")).linked)
        assertTrue(linkState(BridgeState.Connecting).linked)
    }

    /** The banner's order: in use elsewhere first, then the phone, then other trouble. */
    @Test
    fun connectedIssuesKeepTheirOrder() {
        assertEquals(LinkState.Connected(), linkState(BridgeState.Connected()))
        assertEquals(
            LinkState.Connected(LinkIssue.InUseElsewhere),
            linkState(BridgeState.Connected(phoneResponding = false, inactive = true, trouble = "Reconnecting…")),
        )
        assertEquals(LinkState.Connected(LinkIssue.PhoneSilent), linkState(BridgeState.Connected(phoneResponding = false, trouble = "Reconnecting…")))
        assertEquals(LinkState.Connected(LinkIssue.Trouble("Reconnecting…")), linkState(BridgeState.Connected(trouble = "Reconnecting…")))
    }

    @Test
    fun messageKeysStayGoogleMessagesOwn() {
        assertEquals("g123", GmMapping.key("123"))
        assertEquals("123", GmMapping.messageId("g123"))
        assertEquals(null, GmMapping.messageId("s123"))
        assertEquals(null, GmMapping.messageId("demo-1"))
    }
}
