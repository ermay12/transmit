package app.transmit.transport

import app.transmit.Workspace
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The user's own messages as the inbox, chats, notifications and share targets work on them: the [Workspace] of the
 * transport in use. Read [current] at the moment of use, or follow [workspace]; never keep a workspace from it.
 */
class LiveWorkspace(rcs: Workspace) {
    val workspace: StateFlow<Workspace> = MutableStateFlow(rcs)

    val current: Workspace get() = workspace.value
}
