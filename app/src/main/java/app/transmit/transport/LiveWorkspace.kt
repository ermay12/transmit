package app.transmit.transport

import app.transmit.Workspace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * The user's own messages as the inbox, chats, notifications and share targets work on them: the [Workspace] of the
 * transport the mode picks ([ModeRules.transport]). It changes while the app runs (the SMS role granted or lost,
 * Google Messages paired), so read [current] at the moment of use, or follow [workspace]; never keep one. Screens'
 * view models are the exception: MainActivity starts them afresh from the inbox when the workspace changes.
 *
 * Each transport's workspace is made once per process and kept: RCS mode's at start, since the Google Messages bridge
 * is there anyway; SMS mode's ([makeSms]) the first time SMS mode is in use.
 */
class LiveWorkspace(modes: StateFlow<AppMode>, private val rcs: Workspace, makeSms: () -> Workspace, scope: CoroutineScope) {
    private val sms: Workspace by lazy(makeSms)

    val workspace: StateFlow<Workspace> = modes.map(::forMode).stateIn(scope, SharingStarted.Eagerly, forMode(modes.value))

    val current: Workspace get() = workspace.value

    /** Whose conversations [current] is: what a notification about one of them was posted under. */
    val transport: TransportMode get() = transportOf(current)

    fun transportOf(w: Workspace): TransportMode = if (w === rcs) TransportMode.RCS else TransportMode.SMS

    /** [mode]'s workspace, for a screen that routes on the mode and must show the same one in the same frame. */
    fun forMode(mode: AppMode): Workspace = when (ModeRules.transport(mode)) {
        TransportMode.SMS -> sms
        TransportMode.RCS, TransportMode.NONE -> rcs
    }
}
