package app.transmit.ui.onboarding

import androidx.compose.ui.res.stringResource
import app.transmit.R
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.transmit.access.AiAccess
import app.transmit.analytics.Analytics
import app.transmit.data.AppSettings
import app.transmit.gm.BridgeState
import app.transmit.transport.AppMode
import app.transmit.ui.modes.rememberSmsRoleRequest
import app.transmit.ui.access.GetOnPlay
import app.transmit.ui.access.PrivacyNote
import app.transmit.ui.access.managedAiDisclosure
import app.transmit.ui.access.TrialFailure
import app.transmit.ui.access.TrialUi
import app.transmit.ui.components.LanguagePickerDialog
import app.transmit.ui.settings.LevelSelector
import app.transmit.ui.settings.OwnKeyDialog
import app.transmit.ui.settings.SettingsViewModel

/**
 * Two steps: what you're practicing, then "Make Transmit your texting app" (Android's default-SMS-app dialog). Once
 * Transmit holds the role, the free week starts on its own and the inbox opens. "Use RCS with Google Messages instead"
 * swaps step 2 for pairing, which ends the same way. Only if no AI can start (the free week fails, or this copy isn't
 * from Play) does a third step offer the other ways to turn translation on. The role brings contacts and notifications
 * with it; in RCS mode they're asked for later, where they're needed (New chat and Home's banner). The step is
 * saveable, so it survives the trips to Android's dialog, Settings, the pairing screen and the demo, and rotation; an
 * install that already holds the role opens at step 2 and carries on ([OnboardingSteps.first]). Long-pressing step 2's
 * heading opens the demo ([onDemo]), for Play reviewers.
 */
@Composable
fun OnboardingScreen(vm: SettingsViewModel, onPair: () -> Unit, onPlans: () -> Unit, onDemo: () -> Unit, onDone: () -> Unit) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val trial by vm.trial.state.collectAsStateWithLifecycle()
    val access by vm.access.collectAsStateWithLifecycle()
    val mode by vm.mode.collectAsStateWithLifecycle()
    var step by rememberSaveable { mutableIntStateOf(OnboardingSteps.first(vm.mode.value)) }
    // Set when the user leaves for the pairing screen, so coming back paired moves on. Set from the start in RCS mode:
    // an install that paired before but never finished carries on from pairing, as 1.0.9 did.
    var pairingStarted by rememberSaveable { mutableStateOf(OnboardingSteps.resumesPairing(vm.mode.value)) }
    // Set when the user asks for the role, so it moves on once Transmit holds it, however it comes back: Android's
    // dialog, Settings' Default apps, or a later open of the app.
    var roleRequested by rememberSaveable { mutableStateOf(OnboardingSteps.resumesSetUp(vm.mode.value)) }
    // The free week is being started after pairing: its answer either finishes onboarding or opens step 3.
    var settingUp by rememberSaveable { mutableStateOf(false) }
    val requestRole = rememberSmsRoleRequest(from = "onboarding")
    val s = settings ?: return
    /** [ai]: how translation was set up, for [Analytics.onboardingFinished]. */
    fun finish(ai: String) {
        Analytics.onboardingFinished(ai)
        // SMS mode's "paired": the user's own texts are in Transmit. Pairing counts itself in RCS mode. Either way it's
        // sent once per install.
        if (vm.mode.value == AppMode.SMS) Analytics.paired("sms_role", mode = "sms")
        vm.setOnboarded()
        onDone()
    }
    /** Paired, or the role granted: AI the app already has, or the free week, or step 3 when neither can be. */
    fun setUp() {
        val a = vm.access.value
        when {
            a?.isManaged == true -> finish(if (a is AiAccess.Trial) "trial" else "plan")
            a == AiAccess.Byok -> finish("own_key")
            !vm.canBuy -> step = OnboardingSteps.TRANSLATION
            else -> {
                settingUp = true
                vm.trial.start()
            }
        }
    }
    // Google Messages got paired meanwhile (RCS mode): the texting-app step is never shown then, pairing is.
    LaunchedEffect(mode, step) {
        val shown = OnboardingSteps.shown(step, mode)
        if (shown != step) step = shown
    }
    // Transmit holds the role it asked for: on to the inbox. Nothing is asked in between; the role grants contacts
    // and notifications.
    LaunchedEffect(mode, roleRequested, step) {
        if (step == OnboardingSteps.TEXTING_APP && roleRequested && mode == AppMode.SMS && !settingUp) {
            roleRequested = false
            setUp()
        }
    }
    // Restored after Android ended the process mid-request: nothing is starting the free week now, so Continue returns.
    LaunchedEffect(Unit) {
        if (settingUp && vm.trial.state.value == TrialUi.Idle && vm.access.value?.isManaged != true) settingUp = false
    }
    LaunchedEffect(settingUp, trial, access) {
        if (!settingUp) return@LaunchedEffect
        val a = access
        when {
            a?.isManaged == true -> {
                settingUp = false
                finish(if (a is AiAccess.Trial) "trial" else "plan")
            }
            trial is TrialUi.Failed -> {
                settingUp = false
                step = OnboardingSteps.TRANSLATION
            }
        }
    }
    val back = { step = OnboardingSteps.back(step, vm.mode.value) }
    BackHandler(enabled = step > OnboardingSteps.LANGUAGES && !settingUp, onBack = back)
    val dot = OnboardingSteps.dot(step)
    val busy = settingUp || trial == TrialUi.Starting
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp)) {
        Box(Modifier.fillMaxWidth().height(48.dp)) {
            if (step > OnboardingSteps.LANGUAGES && !settingUp) {
                IconButton(onClick = back, modifier = Modifier.align(Alignment.CenterStart)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                }
            }
            Row(Modifier.align(Alignment.Center), horizontalArrangement = Arrangement.Center) {
                repeat(OnboardingSteps.dots(step)) { i ->
                    Box(
                        Modifier.padding(4.dp).size(if (i == dot) 24.dp else 8.dp, 8.dp).clip(CircleShape)
                            .background(if (i <= dot) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        AnimatedContent(step, modifier = Modifier.weight(1f), label = "step") { st ->
            // Step 2 has little on it, so it sits in the middle of the screen rather than leaving the bottom half empty.
            BoxWithConstraints(Modifier.fillMaxSize()) {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = maxHeight),
                    verticalArrangement = if (OnboardingSteps.dot(st) == 1) Arrangement.Center else Arrangement.Top,
                ) {
                    when (st) {
                        OnboardingSteps.LANGUAGES -> PracticeStep(vm, s)
                        OnboardingSteps.TEXTING_APP -> TextingAppStep(
                            vm, s, busy,
                            onContinue = {
                                // Back here from step 3 with the role held: no need to ask again.
                                if (vm.mode.value == AppMode.SMS) setUp()
                                else {
                                    roleRequested = true
                                    requestRole()
                                }
                            },
                            onRcs = { step = OnboardingSteps.PAIR },
                            onDemo = onDemo,
                            // After a refusal (or a dialog Android didn't show): the SMS app picked by hand.
                            onSettings = if (requestRole.denied) {
                                {
                                    roleRequested = true
                                    requestRole.chooseInSettings()
                                }
                            } else null,
                        )
                        OnboardingSteps.PAIR -> PairStep(
                            vm, pairingStarted, busy = busy,
                            onPair = { pairingStarted = true; onPair() },
                            onSetUp = { pairingStarted = false; setUp() },
                            onDemo = onDemo,
                        )
                        else -> TranslationStep(vm, onPlans, onFinish = ::finish)
                    }
                }
            }
        }
        if (step == OnboardingSteps.LANGUAGES) {
            Button(onClick = { Analytics.languagesChosen(s.targetLang, s.nativeLang, s.level.name.lowercase()); step = OnboardingSteps.afterLanguages(vm.mode.value) }, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text(stringResource(R.string.onboarding_continue)) }
        }
    }
}

/** [onLongPress] is the demo's hidden way in, on step 2's heading. */
@Composable
internal fun Title(text: String, sub: String? = null, onLongPress: (() -> Unit)? = null) {
    val haptics = LocalHapticFeedback.current
    val label = stringResource(R.string.demo_open)
    Text(
        text, style = MaterialTheme.typography.headlineMedium,
        modifier = if (onLongPress == null) Modifier else Modifier
            .pointerInput(onLongPress) {
                detectTapGestures(onLongPress = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongPress()
                })
            }
            .semantics { onLongClick(label) { onLongPress(); true } },
    )
    if (sub != null) {
        Spacer(Modifier.height(8.dp))
        Text(sub, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Spacer(Modifier.height(24.dp))
}

@Composable
private fun PracticeStep(vm: SettingsViewModel, s: AppSettings) {
    var pick by remember { mutableStateOf<String?>(null) }
    Title(stringResource(R.string.onboarding_practice_title), stringResource(R.string.onboarding_practice_body))
    LanguageCard(stringResource(R.string.onboarding_practicing), s.target.flag, s.target.nativeName, prominent = true) { pick = "target" }
    Spacer(Modifier.height(12.dp))
    LanguageCard(stringResource(R.string.onboarding_speak), s.native.flag, s.native.nativeName, prominent = false) { pick = "native" }
    Spacer(Modifier.height(28.dp))
    Text(stringResource(R.string.onboarding_level), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(8.dp))
    LevelSelector(s.level, vm::setLevel)
    when (pick) {
        "native" -> LanguagePickerDialog(stringResource(R.string.onboarding_speak), s.nativeLang, { it?.let(vm::setNative); pick = null }, { pick = null })
        "target" -> LanguagePickerDialog(stringResource(R.string.onboarding_practicing), s.targetLang, { it?.let(vm::setTarget); pick = null }, { pick = null })
    }
}

@Composable
private fun LanguageCard(label: String, flag: String, name: String, prominent: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth(),
        color = if (prominent) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(Modifier.padding(if (prominent) 22.dp else 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(flag, fontSize = if (prominent) 48.sp else 28.sp)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(name, style = if (prominent) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleMedium)
            }
            Text(stringResource(R.string.onboarding_change), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
    }
}

/**
 * Shows the one-line note "Your texts are translated · Privacy policy" under Continue on "Make Transmit your texting
 * app": tapping Continue is agreeing to it (docs/launch/sms-permissions-declaration.md). On since 2026-12-05. The
 * owner's rule: onboarding's copy never mentions AI; the privacy policy says how translation works.
 */
private const val SHOW_TRANSLATION_NOTE = true

/**
 * "Make Transmit your texting app": Continue asks Android to make Transmit the default SMS app ([onContinue]); once it
 * is, the screen moves on by itself. The other way is pairing with Google Messages ([onRcs]). [busy] while the free
 * week starts. Play Integrity warms up here, so the free week starts quickly once the role is granted.
 */
@Composable
private fun ColumnScope.TextingAppStep(
    vm: SettingsViewModel,
    s: AppSettings,
    busy: Boolean,
    onContinue: () -> Unit,
    onRcs: () -> Unit,
    onDemo: () -> Unit,
    onSettings: (() -> Unit)?,
) {
    LaunchedEffect(Unit) { if (vm.canBuy) vm.warmTrial() }
    Title(stringResource(R.string.onboarding_sms_title), stringResource(R.string.onboarding_sms_body, s.target.name), onLongPress = onDemo)
    Spacer(Modifier.height(4.dp))
    if (busy) {
        Row(Modifier.align(Alignment.CenterHorizontally).height(64.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(12.dp))
            Text(stringResource(R.string.onboarding_setting_up), style = MaterialTheme.typography.bodyLarge)
        }
        return
    }
    Button(onClick = onContinue, modifier = Modifier.fillMaxWidth().height(64.dp), shape = RoundedCornerShape(20.dp)) {
        Text(stringResource(R.string.onboarding_continue), style = MaterialTheme.typography.titleMedium)
    }
    // One line under Continue, the privacy policy linked at its end.
    if (SHOW_TRANSLATION_NOTE) PrivacyNote(stringResource(R.string.onboarding_translation_note), Modifier.fillMaxWidth().padding(top = 12.dp))
    if (onSettings != null) ChooseInSettings(onSettings, Modifier.align(Alignment.CenterHorizontally))
    Spacer(Modifier.height(8.dp))
    TextButton(onClick = onRcs, modifier = Modifier.align(Alignment.CenterHorizontally)) {
        Text(stringResource(R.string.onboarding_sms_rcs_instead))
    }
}

/**
 * Pairing, the other way through step 2 ("Use RCS with Google Messages instead"); Back returns to the texting-app
 * step. Connect goes straight to Google's sign-in. Back from pairing it moves on by itself ([onSetUp]); Continue is for
 * coming back to a step that's already paired. [busy] while the free week starts.
 */
@Composable
private fun ColumnScope.PairStep(
    vm: SettingsViewModel,
    pairingStarted: Boolean,
    busy: Boolean,
    onPair: () -> Unit,
    onSetUp: () -> Unit,
    onDemo: () -> Unit,
) {
    val bridge by vm.bridge.collectAsStateWithLifecycle()
    val paired = bridge is BridgeState.Connecting || bridge is BridgeState.Connected
    // Play Integrity takes a moment to get ready; start now so the free week starts quickly once paired.
    LaunchedEffect(Unit) { if (vm.canBuy) vm.warmTrial() }
    LaunchedEffect(paired, pairingStarted) {
        if (paired && pairingStarted) onSetUp()
    }
    Title(stringResource(R.string.pair_title), stringResource(R.string.onboarding_pair_body), onLongPress = onDemo)
    Instruction(1, stringResource(R.string.onboarding_pair_sign_in))
    Instruction(2, stringResource(R.string.onboarding_pair_emoji))
    Instruction(3, stringResource(R.string.onboarding_pair_return))
    Spacer(Modifier.height(28.dp))
    if (paired) {
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(14.dp))
                Text(stringResource(R.string.onboarding_connected), style = MaterialTheme.typography.titleMedium)
            }
        }
        Spacer(Modifier.height(20.dp))
        if (busy) {
            Row(Modifier.align(Alignment.CenterHorizontally).height(52.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
                Text(stringResource(R.string.onboarding_setting_up), style = MaterialTheme.typography.bodyLarge)
            }
        } else {
            Button(onClick = onSetUp, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text(stringResource(R.string.onboarding_continue)) }
        }
    } else {
        Button(onClick = onPair, modifier = Modifier.fillMaxWidth().height(64.dp), shape = RoundedCornerShape(20.dp)) {
            Icon(Icons.Default.Sms, null)
            Spacer(Modifier.width(12.dp))
            Text(stringResource(R.string.onboarding_pair_connect), style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun ColumnScope.TranslationStep(vm: SettingsViewModel, onPlans: () -> Unit, onFinish: (ai: String) -> Unit) {
    val trial by vm.trial.state.collectAsStateWithLifecycle()
    val access by vm.access.collectAsStateWithLifecycle()
    var ownKey by remember { mutableStateOf(false) }
    // The free week started, or a plan was bought on the plans screen.
    LaunchedEffect(access) { access?.takeIf { it.isManaged }?.let { onFinish(if (it is AiAccess.Trial) "trial" else "plan") } }
    // Play Integrity takes a moment to get ready; start now so the free week starts quickly.
    LaunchedEffect(Unit) { if (vm.canBuy) vm.warmTrial() }
    Title(stringResource(R.string.turn_on_title), stringResource(R.string.onboarding_translation_body))
    Benefit(Icons.Default.Translate, stringResource(R.string.onboarding_benefit_translate))
    Benefit(Icons.Default.School, stringResource(R.string.onboarding_benefit_tutor))
    Benefit(Icons.Default.Lightbulb, stringResource(R.string.onboarding_benefit_explain))
    Spacer(Modifier.height(28.dp))
    val failed = trial as? TrialUi.Failed
    // Under the way to turn it on: what happens to messages sent to the AI, and the privacy policy.
    val disclosure = @Composable { PrivacyNote(managedAiDisclosure(), Modifier.fillMaxWidth().padding(top = 12.dp)) }
    if (!vm.canBuy) {
        // Not installed from Play (a GitHub APK): no free week here. The Play version, then the user's own key.
        GetOnPlay(subscribe = false, onOwnKey = { ownKey = true }, buttonHeight = 56.dp)
        PrivacyNote(null, Modifier.fillMaxWidth().padding(top = 4.dp))
    } else if (failed != null) {
        TrialFailure(failed.error, onSubscribe = onPlans, onOwnKey = { ownKey = true }, onRetry = { vm.trial.start() })
        disclosure()
    } else {
        Button(
            onClick = { vm.trial.start() }, enabled = trial != TrialUi.Starting,
            modifier = Modifier.fillMaxWidth().height(56.dp),
        ) {
            if (trial == TrialUi.Starting) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
            else Text(stringResource(R.string.access_start_trial), style = MaterialTheme.typography.titleMedium)
        }
        Text(
            stringResource(R.string.access_trial_subtext), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        )
        disclosure()
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = { ownKey = true }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text(stringResource(R.string.access_own_key)) }
    }
    TextButton(
        onClick = { vm.turnOffAi(); onFinish("none") }, enabled = trial != TrialUi.Starting,
        modifier = Modifier.align(Alignment.CenterHorizontally),
    ) { Text(stringResource(R.string.action_not_now)) }
    if (ownKey) OwnKeyDialog(vm, onDismiss = { ownKey = false }, onDone = { ownKey = false; onFinish("own_key") })
}

/**
 * "Choose in Settings": a small link under a role request that came back without the role, opening Default apps
 * ([app.transmit.ui.modes.SmsRoleRequest.chooseInSettings]).
 */
@Composable
internal fun ChooseInSettings(onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(onClick = onClick, modifier = modifier) {
        Text(stringResource(R.string.sms_role_choose_in_settings), style = MaterialTheme.typography.bodyMedium)
    }
}

/** A numbered step, laid out like [Benefit]. */
@Composable
internal fun Instruction(number: Int, text: String) {
    Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
            Text("$number", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Spacer(Modifier.width(16.dp))
        Text(text, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun Benefit(icon: ImageVector, text: String) {
    Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(16.dp))
        Text(text, style = MaterialTheme.typography.titleMedium)
    }
}
