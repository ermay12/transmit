package app.transmit.gm

import app.transmit.messaging.Capabilities
import app.transmit.messaging.Inbox
import app.transmit.messaging.LinkIssue
import app.transmit.messaging.LinkState
import app.transmit.messaging.Outbox
import app.transmit.messaging.Transport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * RCS mode: Google Messages for Web as the inbox ([GmInbox]), sending ([GmSender]) and connection ([GmBridge]). The
 * pairing screens and the connection service work on [bridge] itself; everything else sees only the [Transport].
 */
class GmTransport(
    val bridge: GmBridge,
    inbox: GmInbox,
    outbox: GmSender,
    scope: CoroutineScope,
) : Transport, Inbox by inbox, Outbox by outbox {
    override val capabilities = CAPABILITIES

    override val connection: StateFlow<LinkState> =
        bridge.state.map(::linkState).stateIn(scope, SharingStarted.Eagerly, linkState(bridge.state.value))

    override val synced: StateFlow<Boolean> get() = bridge.synced

    override fun useHere() = bridge.useHere()

    companion object {
        val CAPABILITIES = Capabilities(
            nativeReactions = true,
            photomoji = true,
            replies = true,
            archiveOnPhone = true,
            downloadsMms = false,
            newChats = true,
            doubleAlerts = true,
        )
    }
}

/** How the inbox and chats show [state]. A pairing under way counts as linked, as the pairing screen is over them. */
internal fun linkState(state: BridgeState): LinkState = when (state) {
    BridgeState.Unpaired -> LinkState.Unlinked
    is BridgeState.LoggedOut -> LinkState.Lost(state.reason)
    is BridgeState.Pairing -> LinkState.Linking
    BridgeState.Connecting -> LinkState.Connecting
    is BridgeState.Connected -> LinkState.Connected(
        when {
            state.inactive -> LinkIssue.InUseElsewhere
            !state.phoneResponding -> LinkIssue.PhoneSilent
            state.trouble != null -> LinkIssue.Trouble(state.trouble)
            else -> null
        },
    )
}
