package app.transmit.ui.modes

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.transmit.R
import app.transmit.app
import app.transmit.gm.BridgeState
import app.transmit.ui.GoogleMessagesAlerts
import app.transmit.ui.onboarding.ChooseInSettings
import app.transmit.ui.onboarding.Instruction
import app.transmit.ui.onboarding.Title

/**
 * SMS mode, after the user made another app (Google Messages, usually) the default SMS app: without the role or a
 * pairing there's nothing to read, so every open of the app shows this until one of them is back. The layout and
 * steps are onboarding's pairing step. "Connect" pairs with Google Messages ([onConnect], RCS mode from then on);
 * "Keep using SMS in Transmit" asks for the role again. Neither has to happen now: the user can leave and come back
 * any time, and the app routes here again ([app.transmit.transport.Roots]).
 */
@Composable
fun ConnectGoogleMessagesScreen(onConnect: () -> Unit) {
    val requestRole = rememberSmsRoleRequest(from = "connect")
    val bridge = LocalContext.current.app.container.bridge
    val state by bridge.state.collectAsStateWithLifecycle()
    // A pairing kept from before is being tried: if it still works, the inbox opens by itself.
    val reconnecting = bridge.isPaired && (state is BridgeState.Connecting || state is BridgeState.Connected)
    Centered {
        Title(stringResource(R.string.connect_gm_title), stringResource(R.string.connect_gm_body))
        Instruction(1, stringResource(R.string.onboarding_pair_sign_in))
        Instruction(2, stringResource(R.string.onboarding_pair_emoji))
        Instruction(3, stringResource(R.string.onboarding_pair_return))
        Spacer(Modifier.height(28.dp))
        Button(onClick = onConnect, modifier = Modifier.fillMaxWidth().height(64.dp), shape = RoundedCornerShape(20.dp)) {
            Icon(Icons.Default.Sms, null)
            Spacer(Modifier.width(12.dp))
            Text(stringResource(R.string.onboarding_pair_connect), style = MaterialTheme.typography.titleMedium)
        }
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = { requestRole() }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text(stringResource(R.string.connect_gm_keep_sms))
        }
        if (requestRole.denied) ChooseInSettings(requestRole::chooseInSettings, Modifier.align(Alignment.CenterHorizontally))
        if (reconnecting) {
            Spacer(Modifier.height(8.dp))
            Row(Modifier.align(Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text(
                    stringResource(R.string.connect_gm_reconnecting), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Turn on RCS, from the SMS inbox's banner or Settings ([from]: "inbox" or "settings"). An app can't hand the SMS
 * role back itself, so this sends the user to Google Messages, which asks to become the default. Coming back without
 * the role shows Connect Google Messages ([app.transmit.transport.Roots]); "Not now" ([onBack]) returns.
 */
@Composable
fun TurnOnRcsScreen(from: String, onBack: () -> Unit) {
    val context = LocalContext.current
    // Checked again on every return: the user may have gone to Google Play to install it.
    var installed by remember { mutableStateOf(GoogleMessages.installed(context)) }
    LifecycleResumeEffect(Unit) {
        installed = GoogleMessages.installed(context)
        onPauseOrDispose {}
    }
    Centered(onBack = onBack) {
        Title(stringResource(R.string.rcs_title))
        // Step 1 says what the button does: open Google Messages, or get it from Google Play.
        val open = stringResource(GoogleMessages.openLabel(installed))
        Instruction(1, open)
        Instruction(2, stringResource(R.string.rcs_step_default))
        Instruction(3, stringResource(R.string.onboarding_pair_return))
        Spacer(Modifier.height(28.dp))
        Button(
            onClick = { GoogleMessages.open(context)?.let { opened -> context.app.container.modeAnalytics.rcsSetupOpened(from, opened) } },
            modifier = Modifier.fillMaxWidth().height(64.dp), shape = RoundedCornerShape(20.dp),
        ) {
            Icon(Icons.AutoMirrored.Filled.OpenInNew, null)
            Spacer(Modifier.width(12.dp))
            Text(open, style = MaterialTheme.typography.titleMedium)
        }
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = onBack, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text(stringResource(R.string.action_not_now))
        }
    }
}

/**
 * The SMS inbox's one sentence at the top: RCS texts don't reach Transmit in SMS mode. Tapping it opens Turn on RCS.
 * It wraps to a second line where the screen is too narrow for it, rather than cutting off how to fix it.
 */
@Composable
fun RcsBanner(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = RoundedCornerShape(16.dp),
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Info, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
            Spacer(Modifier.width(12.dp))
            Text(
                stringResource(R.string.rcs_banner), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
        }
    }
}

/** Onboarding's look: a back arrow when there's somewhere to go back to, the content in the middle of the screen. */
@Composable
private fun Centered(onBack: (() -> Unit)? = null, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp)) {
        Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
        }
        Spacer(Modifier.height(12.dp))
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = maxHeight),
                verticalArrangement = Arrangement.Center,
                content = content,
            )
        }
    }
}

/** Google Messages, where SMS mode's user goes to turn RCS back on. */
object GoogleMessages {
    private fun launchIntent(context: Context): Intent? =
        runCatching { context.packageManager.getLaunchIntentForPackage(GoogleMessagesAlerts.PACKAGE) }.getOrNull()

    /** Installed and enabled, so [open] opens it rather than its Play listing ("Get Google Messages" otherwise). */
    fun installed(context: Context): Boolean = launchIntent(context) != null

    /** Turn on RCS's step 1 and button: "Open Messages" when [installed], else "Get Google Messages" (its Play listing). */
    @StringRes
    fun openLabel(installed: Boolean): Int = if (installed) R.string.rcs_open_messages else R.string.rcs_get_messages

    /**
     * How Google Messages is opened: afresh at its main screen, where it asks to be made the default SMS app. Resuming
     * it would show whatever it was on last (its settings, say), which doesn't ask (real phone, 2026-12-05).
     */
    const val LAUNCH_FLAGS = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK

    /**
     * Opens Google Messages at its main screen ([LAUNCH_FLAGS]), which asks to be made the default SMS app; if it isn't
     * installed, its Play listing. What opened, for analytics ("messages" or "play"), or null if nothing could.
     */
    fun open(context: Context): String? {
        fun start(intent: Intent) = runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        val launch = launchIntent(context)
        if (launch != null && start(launch.addFlags(LAUNCH_FLAGS))) return "messages"
        val listing = "details?id=${GoogleMessagesAlerts.PACKAGE}"
        return if (start(Intent(Intent.ACTION_VIEW, Uri.parse("market://$listing"))) ||
            start(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/$listing")))
        ) "play" else null
    }
}
