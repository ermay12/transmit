package app.transmit.access

import app.transmit.ai.str
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

/** A problem that's going on, in the developer's words, as the Worker reports it (`GET /v1/status`). */
data class Incident(
    val title: String,
    val message: String?,
    /** Which incident, and which update of it: dismissing the banner hides it until this changes. */
    val version: String,
) {
    companion object {
        // The Worker's own limits (backend/scripts/incident.mjs), so a mistake there can't fill the screen.
        private const val MAX_TITLE = 80
        private const val MAX_MESSAGE = 300

        /** The incident in a `/v1/status` 200; null when nothing is going on, or it makes no sense. */
        fun from(body: JsonObject): Incident? {
            val i = body["incident"] as? JsonObject ?: return null
            val title = i["title"].str()?.trim()?.ifEmpty { null } ?: return null
            return Incident(
                title.take(MAX_TITLE),
                i["message"].str()?.trim()?.ifEmpty { null }?.take(MAX_MESSAGE),
                "${i["id"].str()}@${i["updatedAt"].str()}",
            )
        }
    }
}

/**
 * Asks the Worker whether there's an incident users should know about, while the app is on screen ([watch]), for the
 * banner in the inbox, in chats and during setup ([current]). The call says nothing about the user or the phone. A
 * call that fails changes nothing: the last answer stands, and a Worker that can't be reached isn't shown as an
 * incident.
 */
class IncidentMonitor(
    private val ask: suspend () -> WorkerReply,
    dismissed: Flow<String?>,
    private val saveDismissed: suspend (version: String) -> Unit,
    private val scope: CoroutineScope,
    /** A clock that only goes forward. */
    private val now: () -> Long,
) {
    private val reported = MutableStateFlow<Incident?>(null)
    private var answeredAt: Long? = null

    /** The incident to show: null when there's none, or the user dismissed this update of it. */
    val current: StateFlow<Incident?> = combine(reported, dismissed) { incident, hidden -> incident?.takeIf { it.version != hidden } }
        .stateIn(scope, SharingStarted.Eagerly, null)

    /** Asks now and then every [POLL_MS]; run it while the app is on screen. */
    suspend fun watch() {
        while (true) {
            check()
            delay(POLL_MS)
        }
    }

    private suspend fun check() {
        // Leaving the app and coming straight back doesn't ask again.
        answeredAt?.let { if (now() - it < GAP_MS) return }
        val reply = ask()
        if (reply is WorkerReply.Ok) {
            answeredAt = now()
            reported.value = Incident.from(reply.body)
        }
    }

    fun dismiss(incident: Incident) {
        scope.launch { saveDismissed(incident.version) }
    }

    internal companion object {
        const val POLL_MS = 5 * 60_000L
        const val GAP_MS = 60_000L
    }
}
