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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.transmit.analytics.Analytics
import app.transmit.app
import app.transmit.transport.AppMode
import app.transmit.transport.ModeBuild

/**
 * "Make Transmit your texting app": asks Android to make Transmit the default SMS app (`ROLE_SMS`), and returns the
 * function that asks. [from] says where, for analytics ("onboarding", or "connect" for Keep using SMS in Transmit).
 *
 * After the user denies a couple of times Android may stop showing its dialog (the "Don't ask again" box): the request
 * then comes straight back, too fast for anyone to have seen it, and Settings' Default apps opens instead, where the
 * SMS app can be picked by hand.
 *
 * Whichever way the user comes back, the mode is re-decided at once and [onResult] says whether Transmit now holds the
 * role. The mode follows the role on its own too ([app.transmit.transport.ModeResolver] on every resume, and the
 * default-SMS-app broadcast), so a screen that only needs the result to move on can watch the mode instead.
 */
@Composable
fun rememberSmsRoleRequest(from: String, onResult: (granted: Boolean) -> Unit = {}): () -> Unit {
    val context = LocalContext.current
    val result by rememberUpdatedState(onResult)
    // When the dialog was asked for, to tell an answer from Android skipping the dialog. Kept if the process restarts.
    var askedAt by rememberSaveable { mutableLongStateOf(0L) }

    fun finish() {
        val granted = context.app.container.modes.refresh() == AppMode.SMS
        if (granted) Analytics.smsRoleGranted(from) else Analytics.smsRoleDenied(from)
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

    return request@{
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

    /** The dialog didn't show: refused without the role, faster than a person could have refused it. */
    fun dialogSkipped(resultCode: Int, held: Boolean, elapsedMs: Long): Boolean =
        !held && resultCode != Activity.RESULT_OK && elapsedMs in 0 until SKIPPED_WITHIN_MS
}
