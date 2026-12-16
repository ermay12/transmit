package app.transmit.ui.pairing

import androidx.compose.ui.res.stringResource
import app.transmit.R
import app.transmit.analytics.Analytics
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.PhonelinkErase
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.transmit.gm.BridgeService
import app.transmit.gm.BridgeState
import app.transmit.gm.GmBridge
import app.transmit.messaging.LinkIssue
import app.transmit.messaging.LinkState
import app.transmit.ui.components.StatusBanner

/**
 * Links Transmit to Google Messages, like Messages for Web, on the same phone: sign in to Google in the app, then
 * confirm an emoji in Google Messages. There's no QR code option: Transmit runs on the phone that would have to scan it.
 * [signInFirst] (from onboarding, whose step already explains all this) opens Google's sign-in straight away, and
 * leaving it leaves pairing.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PairingScreen(bridge: GmBridge, onDone: () -> Unit, onBack: () -> Unit, signInFirst: Boolean = false) {
    val state by bridge.state.collectAsStateWithLifecycle()
    var signingIn by rememberSaveable { mutableStateOf(signInFirst) }
    var started by remember { mutableStateOf(false) }
    var cookies by remember { mutableStateOf<Map<String, String>?>(null) }
    // The next sign-in starts signed out: Google refused the last one, or the user wants another account.
    var freshSignIn by remember { mutableStateOf(false) }
    // Google's sign-in page was done but left a session Google would refuse, so it wasn't tried.
    var signInIncomplete by remember { mutableStateOf(false) }
    val incompleteText = stringResource(R.string.pair_sign_in_incomplete)
    val pairing = if (signInIncomplete) {
        BridgeState.Pairing(google = true, error = incompleteText, signInAgain = true)
    } else {
        state as? BridgeState.Pairing
    }
    fun signInFresh() {
        bridge.cancelPairing()
        cookies = null
        signInIncomplete = false
        freshSignIn = true
        signingIn = true
    }
    var pairedCounted by remember { mutableStateOf(false) }
    LaunchedEffect(state) {
        if (started && (state is BridgeState.Connecting || state is BridgeState.Connected)) {
            if (!pairedCounted) {
                pairedCounted = true
                Analytics.paired("google", mode = "rcs")
            }
            onDone()
        }
    }
    LaunchedEffect(pairing?.emoji) {
        if (pairing?.google == true && pairing.emoji != null) Analytics.pairingEmojiShown()
    }
    DisposableEffect(Unit) {
        onDispose { bridge.cancelPairing() }
    }
    // The phone answers while the user is in Google Messages; without the connection service,
    // Android cuts a background app's network within seconds and the answer, or the step after it, is lost.
    val context = LocalContext.current
    val pairingLive = pairing != null && pairing.error == null
    LaunchedEffect(pairingLive) {
        if (pairingLive) BridgeService.start(context)
    }
    if (signingIn) {
        GoogleSignIn(
            onSignedIn = { c ->
                signingIn = false
                cookies = c
                started = true
                freshSignIn = false
                bridge.startGooglePairing(c)
            },
            onIncomplete = {
                GoogleSignInCookies.clear()
                signingIn = false
                signInIncomplete = true
            },
            fresh = freshSignIn,
            onBack = { if (signInFirst) onBack() else signingIn = false },
        )
        return
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.pair_title)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            GoogleStep(
                pairing = pairing?.takeIf { it.google },
                onSignIn = { signingIn = true },
                onRetry = { cookies?.let { started = true; bridge.startGooglePairing(it) } ?: run { signingIn = true } },
                onDifferentPhone = { cookies?.let { started = true; bridge.startGooglePairing(it, differentPhone = true) } ?: run { signingIn = true } },
                onSignInAgain = ::signInFresh,
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun GoogleStep(
    pairing: BridgeState.Pairing?,
    onSignIn: () -> Unit,
    onRetry: () -> Unit,
    onDifferentPhone: () -> Unit,
    onSignInAgain: () -> Unit,
) {
    val context = LocalContext.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    when {
        pairing == null -> {
            Text(
                stringResource(R.string.pair_intro),
                style = MaterialTheme.typography.bodyMedium, color = muted,
            )
            Spacer(Modifier.height(24.dp))
            Numbered(listOf(stringResource(R.string.pair_step_sign_in), stringResource(R.string.pair_step_confirm)))
            Spacer(Modifier.height(28.dp))
            Button(onClick = onSignIn, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.pair_sign_in)) }
        }
        pairing.error != null -> {
            Icon(Icons.Default.CloudOff, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.error)
            Spacer(Modifier.height(12.dp))
            Text(pairing.error, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
            Spacer(Modifier.height(20.dp))
            if (pairing.signInAgain) {
                Button(onClick = onSignInAgain, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.pair_sign_in_again)) }
            } else {
                Button(onClick = onRetry, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.action_try_again)) }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onSignInAgain, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.pair_sign_in_again)) }
                if (pairing.phones > 1) OtherPhones(onDifferentPhone)
            }
        }
        pairing.emoji == null -> {
            Spacer(Modifier.height(48.dp))
            CircularProgressIndicator()
            Spacer(Modifier.height(16.dp))
            Text(stringResource(R.string.pair_finding_phone), style = MaterialTheme.typography.bodyLarge)
        }
        else -> {
            Spacer(Modifier.height(16.dp))
            Text(stringResource(R.string.pair_tap_emoji), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            Spacer(Modifier.height(16.dp))
            Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Text(pairing.emoji, fontSize = 88.sp, modifier = Modifier.padding(horizontal = 36.dp, vertical = 20.dp))
            }
            Spacer(Modifier.height(16.dp))
            Text(
                stringResource(R.string.pair_emoji_explained),
                style = MaterialTheme.typography.bodyMedium, color = muted, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(24.dp))
            Button(onClick = { openGoogleMessages(context) }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.pair_open_messages))
            }
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.pair_waiting), style = MaterialTheme.typography.bodySmall, color = muted)
            }
            if (pairing.phones > 1) OtherPhones(onDifferentPhone)
        }
    }
}

/** The account is on several phones and Google doesn't say which is this one, so the request may have gone elsewhere. */
@Composable
private fun OtherPhones(onDifferentPhone: () -> Unit) {
    Spacer(Modifier.height(24.dp))
    Text(
        stringResource(R.string.pair_more_phones),
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
    )
    TextButton(onClick = onDifferentPhone) { Text(stringResource(R.string.pair_different_phone)) }
}

private fun openGoogleMessages(context: Context) {
    val intent = context.packageManager.getLaunchIntentForPackage(GOOGLE_MESSAGES)
    if (intent != null) context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

private const val GOOGLE_MESSAGES = "com.google.android.apps.messaging"

@Composable
private fun Numbered(steps: List<String>) {
    Column(Modifier.fillMaxWidth().widthIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        steps.forEachIndexed { i, step ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(26.dp)) {
                    Box(contentAlignment = Alignment.Center) { Text("${i + 1}", style = MaterialTheme.typography.labelLarge) }
                }
                Spacer(Modifier.width(12.dp))
                Text(step, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            }
        }
    }
}

/**
 * A strip explaining why messages may not be flowing, with the fix when there is one. Its copy is Google Messages':
 * only that link is ever unlinked, lost or troubled while the inbox shows (an SMS link is connected for as long as SMS
 * mode lasts, and the demo's always is), so for those this shows nothing.
 */
@Composable
fun LinkBanner(state: LinkState, onPair: () -> Unit, onUseHere: () -> Unit, modifier: Modifier = Modifier) {
    data class Content(val icon: ImageVector, val title: String, val body: String?, val action: String?, val onAction: (() -> Unit)?)
    val pair = stringResource(R.string.bridge_pair)
    val content = when (state) {
        LinkState.Unlinked -> Content(Icons.Default.Link, stringResource(R.string.pair_title), stringResource(R.string.bridge_unpaired_body), pair, onPair)
        is LinkState.Lost -> Content(Icons.Default.PhonelinkErase, stringResource(R.string.bridge_logged_out_title), state.reason, pair, onPair)
        is LinkState.Connected -> when (val issue = state.issue) {
            LinkIssue.InUseElsewhere -> Content(
                Icons.Default.Devices, stringResource(R.string.bridge_inactive_title), stringResource(R.string.bridge_inactive_body),
                stringResource(R.string.bridge_use_here), onUseHere,
            )
            LinkIssue.PhoneSilent -> Content(Icons.Default.CloudOff, stringResource(R.string.bridge_phone_title), stringResource(R.string.bridge_phone_body), null, null)
            is LinkIssue.Trouble -> Content(Icons.Default.Sync, issue.text, null, null, null)
            null -> null
        }
        LinkState.Connecting, LinkState.Linking -> null
    } ?: return
    StatusBanner(content.icon, content.title, content.body, content.action, content.onAction, modifier)
}
