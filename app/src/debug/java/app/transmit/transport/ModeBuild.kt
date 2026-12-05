package app.transmit.transport

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.transmit.app
import kotlinx.coroutines.launch

/**
 * Debug builds only: fakes for the SMS role, so SMS mode's screens (onboarding's "Make Transmit your texting app", the
 * SMS inbox's banner, Turn on RCS, Connect Google Messages) can be tried on a build whose manifest doesn't qualify it
 * for the role. From Settings (at the bottom) or adb:
 *
 *     adb shell am broadcast -n com.ermay12.transmit/app.transmit.transport.DebugModeReceiver \
 *         --es role HELD --es answer GRANT
 *
 * `role` ([FakeRole]): what [SmsRole.held] answers: HELD, NOT_HELD, or REAL (Android's answer). `answer`
 * ([FakeAnswer]): what asking for the role does: GRANT (held at once, as if the user said yes), DENY, or REAL (Android's
 * dialog). `--ez newUser true` starts over as a new install would (role not held, nothing stored, onboarding not done;
 * languages and any Google Messages pairing stay). `stored` ([TransportMode]: NONE, SMS, RCS) sets the stored mode,
 * as an existing RCS user's would be, say. Each change re-decides the mode at once.
 */
object ModeBuild {
    enum class FakeRole(val label: String) { REAL("Real"), HELD("Held"), NOT_HELD("Not held") }
    enum class FakeAnswer(val label: String) { REAL("System dialog"), GRANT("Grants"), DENY("Denies") }

    private fun prefs(context: Context) = context.getSharedPreferences("debug_mode", Context.MODE_PRIVATE)

    fun fakeRole(context: Context): FakeRole =
        prefs(context).getString("role", null)?.let { v -> FakeRole.entries.firstOrNull { it.name == v } } ?: FakeRole.REAL

    fun setFakeRole(context: Context, role: FakeRole) {
        prefs(context).edit().putString("role", role.name).apply()
        Log.i("DebugMode", "SMS role: $role")
    }

    fun fakeAnswer(context: Context): FakeAnswer =
        prefs(context).getString("answer", null)?.let { v -> FakeAnswer.entries.firstOrNull { it.name == v } } ?: FakeAnswer.REAL

    fun setFakeAnswer(context: Context, answer: FakeAnswer) {
        prefs(context).edit().putString("answer", answer.name).apply()
    }

    /** What [SmsRole.held] answers while the role is faked; null for Android's answer. */
    fun roleOverride(context: Context): Boolean? = when (fakeRole(context)) {
        FakeRole.REAL -> null
        FakeRole.HELD -> true
        FakeRole.NOT_HELD -> false
    }

    /**
     * Answers a request for the role without Android's dialog while that's faked: true (granted: the role is now held),
     * false (denied); null to ask Android.
     */
    fun answerRoleRequest(context: Context): Boolean? = when (fakeAnswer(context)) {
        FakeAnswer.REAL -> null
        FakeAnswer.GRANT -> true.also { setFakeRole(context, FakeRole.HELD) }
        FakeAnswer.DENY -> false
    }

    /** As a new install: no role, nothing stored, onboarding to do. Languages and a Google Messages pairing stay. */
    suspend fun newUser(context: Context) {
        val c = context.app.container
        setFakeRole(context, FakeRole.NOT_HELD)
        PrefsModeStore(context).mode = TransportMode.NONE
        c.settings.setOnboarded(false)
        c.modes.refresh()
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    fun DebugPanel(modifier: Modifier = Modifier) {
        val context = LocalContext.current
        val c = context.app.container
        val scope = rememberCoroutineScope()
        val mode by c.modes.state.collectAsStateWithLifecycle()
        var role by remember { mutableStateOf(fakeRole(context)) }
        var answer by remember { mutableStateOf(fakeAnswer(context)) }
        Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text("Debug · SMS mode (now $mode)", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
            Text("SMS role", style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FakeRole.entries.forEach { r ->
                    FilterChip(selected = role == r, onClick = {
                        role = r
                        setFakeRole(context, r)
                        c.modes.refresh()
                    }, label = { Text(r.label) })
                }
            }
            Text("Asking for the role", style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FakeAnswer.entries.forEach { a ->
                    FilterChip(selected = answer == a, onClick = { answer = a; setFakeAnswer(context, a) }, label = { Text(a.label) })
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = false, onClick = {
                    role = FakeRole.NOT_HELD
                    scope.launch { newUser(context) }
                }, label = { Text("Start over as a new user") })
            }
        }
    }
}

/** adb hook for [ModeBuild]'s fakes; see there. Needs the DUMP permission, which only the shell holds. */
class DebugModeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val c = context.app.container
        val pending = goAsync()
        c.scope.launch {
            try {
                intent.getStringExtra("answer")?.let { v -> ModeBuild.FakeAnswer.entries.firstOrNull { it.name == v } }
                    ?.let { ModeBuild.setFakeAnswer(context, it) }
                intent.getStringExtra("role")?.let { v -> ModeBuild.FakeRole.entries.firstOrNull { it.name == v } }
                    ?.let { ModeBuild.setFakeRole(context, it) }
                if (intent.getBooleanExtra("newUser", false)) ModeBuild.newUser(context)
                intent.getStringExtra("stored")?.let { v -> TransportMode.entries.firstOrNull { it.name == v } }
                    ?.let { PrefsModeStore(context).mode = it }
                Log.i("DebugMode", "Mode ${c.modes.refresh()}")
            } finally {
                pending.finish()
            }
        }
    }
}
