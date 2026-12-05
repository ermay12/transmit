package app.transmit.ui.modes

import android.app.Activity
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.transmit.analytics.Analytics
import app.transmit.app
import app.transmit.transport.AppMode
import app.transmit.transport.ModeBuild

/** What [rememberSmsRoleRequest] gives a screen: the request itself, and the way round a refusal. */
class SmsRoleRequest internal constructor(
    private val ask: () -> Unit,
    private val openSettings: () -> Unit,
    private val deniedState: State<Boolean>,
) {
    /** Asks Android to make Transmit the default SMS app. */
    operator fun invoke() = ask()

    /**
     * The user came back without the role at least once: the screen shows "Choose in Settings" ([chooseInSettings]).
     * Android's dialog may not have shown at all (a slow phone can take longer than [SmsRoleIntents.SKIPPED_WITHIN_MS]
     * to skip it), and then Continue would seem to do nothing.
     */
    val denied: Boolean get() = deniedState.value

    /** Settings' Default apps, where the SMS app is picked by hand. */
    fun chooseInSettings() = openSettings()
}

/**
 * "Make Transmit your texting app": asks Android to make Transmit the default SMS app (`ROLE_SMS`). [from] says where,
 * for analytics ("onboarding", or "connect" for Keep using SMS in Transmit).
 *
 * After the user denies a couple of times Android may stop showing its dialog (the "Don't ask again" box): the request
 * then comes straight back, too fast for anyone to have seen it, and Settings' Default apps opens instead, where the
 * SMS app can be picked by hand. A phone too slow for that rule shows the dialog's refusal like any other; after any
 * refusal the screen offers Settings itself ([SmsRoleRequest.denied]).
 *
 * Whichever way the user comes back, the mode is re-decided at once and [onResult] says whether Transmit now holds the
 * role. The mode follows the role on its own too ([app.transmit.transport.ModeResolver] on every resume, and the
 * default-SMS-app broadcast), so a screen that only needs the result to move on can watch the mode instead.
 */
@Composable
fun rememberSmsRoleRequest(from: String, onResult: (granted: Boolean) -> Unit = {}): SmsRoleRequest {
    val context = LocalContext.current
    val result by rememberUpdatedState(onResult)
    // When the dialog was asked for, to tell an answer from Android skipping the dialog. Kept if the process restarts.
    var askedAt by rememberSaveable { mutableLongStateOf(0L) }
    val denied = rememberSaveable { mutableStateOf(false) }

    fun finish() {
        val granted = context.app.container.modes.refresh() == AppMode.SMS
        if (granted) Analytics.smsRoleGranted(from) else Analytics.smsRoleDenied(from)
        denied.value = SmsRoleIntents.offerSettings(held = granted)
        result(granted)
    }

    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { finish() }
    val dialog = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { answer ->
        val held = context.app.container.modes.refresh() == AppMode.SMS
        val skipped = SmsRoleIntents.dialogSkipped(answer.resultCode, held, SystemClock.elapsedRealtime() - askedAt)
        if (skipped && runCatching { settings.launch(SmsRoleIntents.defaultApps()) }.isSuccess) {
            Analytics.smsRoleRequested(from, via = "settings")
        } else {
            finish()
        }
    }

    val ask: () -> Unit = request@{
        // Debug builds can answer for Android: this build's manifest may not qualify it for the role.
        ModeBuild.answerRoleRequest(context)?.let {
            Analytics.smsRoleRequested(from, via = "dialog")
            finish()
            return@request
        }
        val intent = SmsRoleIntents.request(context)
        if (intent == null) {
            Analytics.smsRoleRequested(from, via = "settings")
            runCatching { settings.launch(SmsRoleIntents.defaultApps()) }.onFailure { finish() }
            return@request
        }
        Analytics.smsRoleRequested(from, via = "dialog")
        askedAt = SystemClock.elapsedRealtime()
        runCatching { dialog.launch(intent) }.onFailure { finish() }
    }
    val openSettings: () -> Unit = {
        Analytics.smsRoleRequested(from, via = "settings")
        runCatching { settings.launch(SmsRoleIntents.defaultApps()) }.onFailure { finish() }
    }
    return SmsRoleRequest(ask, openSettings, denied)
}

/** The intents and the timing rule behind [rememberSmsRoleRequest]. */
object SmsRoleIntents {
    /**
     * An answer sooner than this after asking came without the dialog showing: nobody reads and denies it that fast.
     * Android answers at once when it no longer shows the dialog for Transmit.
     */
    const val SKIPPED_WITHIN_MS = 700L

    /** Android's own dialog for the SMS role; null where the role doesn't exist (a phone without SMS). */
    fun request(context: Context): Intent? = runCatching {
        val roles = context.getSystemService(RoleManager::class.java) ?: return null
        if (!roles.isRoleAvailable(RoleManager.ROLE_SMS)) return null
        roles.createRequestRoleIntent(RoleManager.ROLE_SMS)
    }.getOrNull()

    /** Settings' Default apps, where the SMS app is picked by hand. */
    fun defaultApps(): Intent = Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)

    /**
     * Whether "Choose in Settings" shows after an answer: whenever the user came back without the role. The quick
     * answer rule ([dialogSkipped]) can miss on a slow phone, and a refusal may have been Android's, not the user's.
     */
    fun offerSettings(held: Boolean): Boolean = !held

    /** The dialog didn't show: refused without the role, faster than a person could have refused it. */
    fun dialogSkipped(resultCode: Int, held: Boolean, elapsedMs: Long): Boolean =
        !held && resultCode != Activity.RESULT_OK && elapsedMs in 0 until SKIPPED_WITHIN_MS
}
