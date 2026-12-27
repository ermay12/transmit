package app.transmit

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.IntentCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.transmit.analytics.Analytics
import app.transmit.data.ModelSlot
import app.transmit.transport.Root
import app.transmit.transport.Roots
import app.transmit.transport.TransportMode
import app.transmit.ui.modes.ConnectGoogleMessagesScreen
import app.transmit.ui.modes.TurnOnRcsScreen
import app.transmit.demo.DemoViewModel
import app.transmit.gm.BridgeService
import app.transmit.messaging.OutgoingAttachment
import app.transmit.notify.ConversationShortcuts
import app.transmit.ui.access.PlansScreen
import app.transmit.ui.access.PlansViewModel
import app.transmit.ui.chat.ChatScreen
import app.transmit.ui.chat.ChatViewModel
import app.transmit.ui.home.HomeScreen
import app.transmit.ui.home.HomeViewModel
import app.transmit.ui.newchat.NewChatScreen
import app.transmit.ui.newchat.NewChatViewModel
import app.transmit.ui.onboarding.OnboardingScreen
import app.transmit.ui.pairing.PairingScreen
import app.transmit.ui.settings.ModelPickerScreen
import app.transmit.ui.settings.SettingsScreen
import app.transmit.ui.settings.SettingsViewModel
import app.transmit.ui.settings.UsageScreen
import app.transmit.ui.share.SharePickerScreen
import app.transmit.ui.share.SharePickerViewModel
import app.transmit.ui.theme.TransmitTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.withContext

/** Content handed to Transmit by another app (share sheet, sms: links). */
data class Share(
    val text: String?,
    val attachments: List<OutgoingAttachment>,
    /** Cancelling returns to the app it came from; false when Transmit shared to itself. */
    val fromOtherApp: Boolean = true,
) {
    val isEmpty get() = text.isNullOrBlank() && attachments.isEmpty()
}

sealed interface NavRequest {
    data class Thread(val threadId: Long) : NavRequest
    data class Compose(val recipients: List<String>, val share: Share) : NavRequest
    /** A share sent straight to a conversation: its shortcut was picked in the system share sheet. */
    data class ShareToThread(val threadId: Long, val share: Share) : NavRequest
    data class PickRecipient(val share: Share) : NavRequest
    /** From a subscription notification. */
    data object Plans : NavRequest
}

/** A share on its way to a conversation; [threadId] is null while the user picks one. */
private data class PendingShare(val threadId: Long?, val share: Share)

/** Keeps a pending share when the activity is recreated; the files' read grants belong to the activity, not the process. */
private val PendingShareSaver = Saver<PendingShare?, ArrayList<Any?>>(
    save = { p ->
        p?.let {
            arrayListOf(
                it.threadId ?: -1L, it.share.text, it.share.fromOtherApp,
                ArrayList(it.share.attachments.map { a -> a.uri.toString() }),
                ArrayList(it.share.attachments.map { a -> a.mimeType }),
            )
        }
    },
    restore = { v ->
        val uris = v[3] as List<*>
        val types = v[4] as List<*>
        PendingShare(
            (v[0] as Long).takeIf { it >= 0 },
            Share(v[1] as String?, uris.indices.map { i -> OutgoingAttachment(Uri.parse(uris[i] as String), types[i] as String) }, v[2] as Boolean),
        )
    },
)

class MainActivity : ComponentActivity() {
    private val requests = MutableSharedFlow<NavRequest>(extraBufferCapacity = 4)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val initial = if (savedInstanceState == null) parse(intent) else null
        setContent {
            TransmitTheme {
                Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
                    TransmitNav(app.container, initial, requests, onExit = ::finish, onLeave = { moveTaskToBack(true) })
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // Android only lets a visible app start the connection service; make sure it's running.
        BridgeService.start(this)
    }

    override fun onResume() {
        super.onResume()
        // The same checks whichever way the app came back: the launcher, Recents, a notification, Google Play, or
        // Settings, where the default SMS app may have changed.
        val mode = app.container.modes.refresh()
        app.container.modeAnalytics.resumed(mode)
        app.container.checkAccess()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // So the referrer read while parsing is this intent's.
        setIntent(intent)
        parse(intent)?.let { requests.tryEmit(it) }
    }

    private fun parse(intent: Intent?): NavRequest? {
        intent ?: return null
        return when (intent.action) {
            ACTION_VIEW_THREAD -> intent.getLongExtra(EXTRA_THREAD, -1).takeIf { it > 0 }
                // A notification from the transport just left (SMS mode, say): its thread is another transport's.
                ?.takeUnless { app.container.notifier.isStale(intent.getStringExtra(EXTRA_POSTED_UNDER)) }
                ?.let { NavRequest.Thread(it) }
            ACTION_OPEN_PLANS -> NavRequest.Plans
            Intent.ACTION_SENDTO, Intent.ACTION_VIEW, Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
                val data = intent.data?.takeIf { it.scheme in SMS_SCHEMES }
                val recipients = data?.let(::recipientsOf).orEmpty()
                val text = intent.getStringExtra("sms_body")
                    ?: data?.let(::bodyOf)
                    ?: intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                val streams = when (intent.action) {
                    // IntentCompat: the typed getters are API 33, and Android 12 (31) is supported.
                    Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
                    Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
                    else -> emptyList()
                }
                val share = Share(
                    text?.takeIf { it.isNotBlank() },
                    streams.map { OutgoingAttachment(it, contentResolver.getType(it) ?: intent.type ?: "application/octet-stream") },
                    fromOtherApp = referrer?.host != packageName,
                )
                // Set when the user picked one of the conversations in the system share sheet.
                val shortcutThread = ConversationShortcuts.threadIdOf(intent.getStringExtra(ShortcutManagerCompat.EXTRA_SHORTCUT_ID))
                when {
                    recipients.isNotEmpty() -> NavRequest.Compose(recipients, share)
                    shortcutThread != null && !share.isEmpty -> NavRequest.ShareToThread(shortcutThread, share)
                    !share.isEmpty || intent.action == Intent.ACTION_SENDTO -> NavRequest.PickRecipient(share)
                    else -> null
                }
            }
            else -> null
        }
    }

    companion object {
        const val ACTION_VIEW_THREAD = "app.transmit.VIEW_THREAD"
        const val ACTION_OPEN_PLANS = "app.transmit.OPEN_PLANS"
        const val EXTRA_THREAD = "thread_id"
        private const val EXTRA_POSTED_UNDER = "posted_under"
        private val SMS_SCHEMES = setOf("sms", "smsto", "mms", "mmsto")

        /** Opens [threadId]. [postedUnder]: from a notification, the transport it was posted under ([app.transmit.notify.PostedUnder]). */
        fun threadIntent(context: Context, threadId: Long, postedUnder: TransportMode? = null): Intent =
            Intent(context, MainActivity::class.java)
                .setAction(ACTION_VIEW_THREAD)
                .putExtra(EXTRA_THREAD, threadId)
                .apply { postedUnder?.let { putExtra(EXTRA_POSTED_UNDER, it.name) } }
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

        fun plansIntent(context: Context): Intent =
            Intent(context, MainActivity::class.java)
                .setAction(ACTION_OPEN_PLANS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

        /** `smsto:+1555,+1666?body=hi` → numbers. */
        fun recipientsOf(uri: Uri): List<String> =
            Uri.decode(uri.schemeSpecificPart.orEmpty()).substringBefore('?')
                .split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }

        fun bodyOf(uri: Uri): String? =
            uri.schemeSpecificPart?.substringAfter('?', "")?.split('&')
                ?.firstOrNull { it.startsWith("body=") }?.removePrefix("body=")?.let(Uri::decode)
    }
}

private object Routes {
    const val ONBOARDING = "onboarding"
    const val HOME = "home"
    const val CHAT = "chat/{threadId}"
    const val NEW = "new?group={group}"
    const val SHARE = "share"
    const val SETTINGS = "settings?ownKey={ownKey}"
    const val MODELS = "models/{slot}"
    /** The paywall: plans, prices and purchase. */
    const val PLANS = "plans"
    const val USAGE = "usage"
    /** [signIn]: straight to Google's sign-in, from onboarding. */
    const val PAIR = "pair?signIn={signIn}"
    /** The reviewer demo's inbox and chats, entered from onboarding. Leaving the inbox ends the demo. */
    const val DEMO = "demo"
    const val DEMO_CHAT = "demo/chat/{threadId}"
    /** SMS mode without the role: pair with Google Messages, or take the role back. A root, like the inbox. */
    const val CONNECT = "connect"
    /** SMS mode's way to RCS, from the inbox's banner or Settings ([from]: "inbox" or "settings", for analytics). */
    const val TURN_ON_RCS = "rcs?from={from}"
    fun turnOnRcs(from: String) = "rcs?from=$from"
    fun chat(id: Long) = "chat/$id"
    fun root(root: Root) = when (root) {
        Root.ONBOARDING -> ONBOARDING
        Root.INBOX -> HOME
        Root.CONNECT_GOOGLE_MESSAGES -> CONNECT
    }
    fun pair(signIn: Boolean = false) = if (signIn) "pair?signIn=true" else "pair"
    fun demoChat(id: Long) = "demo/chat/$id"
    fun newChat(group: Boolean = false) = if (group) "new?group=true" else "new"
    fun models(slot: ModelSlot) = "models/${slot.name}"
    fun settings(ownKey: Boolean = false) = if (ownKey) "settings?ownKey=true" else "settings"
}

@Composable
private fun TransmitNav(c: AppContainer, initial: NavRequest?, requests: Flow<NavRequest>, onExit: () -> Unit, onLeave: () -> Unit) {
    val settings by c.settings.settings.collectAsState(initial = null)
    val loaded = settings ?: run {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface))
        return
    }
    // SMS or RCS mode, Connect Google Messages, or nothing set up: re-decided on every resume, so it follows the SMS
    // role and the pairing however long the user was away.
    val mode by c.modes.state.collectAsStateWithLifecycle()
    // Onboarding, the inbox, or Connect Google Messages (Roots has the rules).
    val root = Roots.of(mode, loaded.onboarded)
    val start = remember { Routes.root(root) }
    val nav = rememberNavController()
    // The user's own messages, through the transport the mode picks: in the same frame as the root, so a screen that
    // opens for a new mode never gets the old mode's workspace.
    val live = c.live.forMode(mode)
    // Saved, so a root that changed while Android had ended the process is still seen as a change.
    var shownRoot by rememberSaveable { mutableStateOf(root) }
    var shownLive by remember { mutableStateOf(live) }
    LaunchedEffect(root, live) {
        val rootChanged = root != shownRoot
        val liveChanged = live !== shownLive
        shownRoot = root
        shownLive = live
        when {
            // The mode moved the app elsewhere (the role granted or given away, Google Messages paired): start again there.
            rootChanged -> nav.navigate(Routes.root(root)) { popUpTo(nav.graph.id) { inclusive = true } }
            // The transport changed under the open screens (SMS mode started or ended): their view models hold the
            // other transport's workspace and conversations, so the app starts again from the inbox. Onboarding (and
            // the demo, which is entered from it) looks after itself.
            liveChanged && runCatching { nav.getBackStackEntry(Routes.HOME) }.isSuccess ->
                nav.navigate(Routes.HOME) { popUpTo(nav.graph.id) { inclusive = true } }
        }
    }
    var pendingShare by rememberSaveable(stateSaver = PendingShareSaver) { mutableStateOf<PendingShare?>(null) }

    /** Opens [threadId] with [share] in the compose box. */
    fun openWithShare(threadId: Long, share: Share) {
        pendingShare = PendingShare(threadId, share).takeUnless { share.isEmpty }
        // A fresh screen even if the chat is already open, so it picks up the share.
        nav.openChat(threadId, fresh = !share.isEmpty)
    }

    /** Asks where [share] goes, replacing an earlier share still waiting in the picker. */
    fun pickFor(share: Share) {
        pendingShare = PendingShare(null, share)
        nav.navigate(Routes.SHARE) { popUpTo(Routes.SHARE) { inclusive = true } }
    }

    suspend fun handle(r: NavRequest) {
        when (r) {
            is NavRequest.Thread -> nav.openChat(r.threadId)
            is NavRequest.Compose -> {
                val inbox = c.live.current.messaging
                val id = runCatching { withContext(Dispatchers.IO) { inbox.threadIdFor(r.recipients) } }.getOrNull()
                if (id != null) {
                    openWithShare(id, r.share)
                } else {
                    // Not connected to the phone yet: let the user pick (and retry) from the new-chat screen.
                    pendingShare = PendingShare(null, r.share).takeUnless { r.share.isEmpty }
                    nav.navigate(Routes.newChat()) { launchSingleTop = true }
                }
            }
            is NavRequest.ShareToThread -> {
                // A shortcut can outlive its conversation; then the user picks another.
                val inbox = c.live.current.messaging
                val exists = runCatching { withContext(Dispatchers.IO) { inbox.recipientsForThread(r.threadId).isNotEmpty() } }.getOrDefault(false)
                if (exists) openWithShare(r.threadId, r.share) else pickFor(r.share)
            }
            NavRequest.Plans -> nav.navigate(Routes.PLANS) { launchSingleTop = true }
            is NavRequest.PickRecipient -> {
                if (!r.share.isEmpty) {
                    pickFor(r.share)
                } else {
                    pendingShare = null
                    nav.navigate(Routes.newChat()) { launchSingleTop = true }
                }
            }
        }
    }
    LaunchedEffect(Unit) {
        initial?.let { handle(it) }
        requests.collect { handle(it) }
    }
    // A subscription that ends while the app is open, with no free plan to go on with, brings up the plans in RCS mode. In SMS
    // mode Transmit is the phone's texting app, so nothing gets in the way of texting: the inbox's banner offers them.
    val ended by c.access.pendingEnd.collectAsStateWithLifecycle()
    LaunchedEffect(ended) {
        if (ended) {
            if (Roots.plansOpenOnEnd(c.modes.state.value)) nav.navigate(Routes.PLANS) { launchSingleTop = true }
            c.access.acknowledgeEnd()
        }
    }
    val openPlans = { nav.navigate(Routes.PLANS) { launchSingleTop = true } }

    NavHost(nav, startDestination = start) {
        composable(Routes.ONBOARDING) {
            OnboardingScreen(
                viewModel { SettingsViewModel(c) }, onPair = { nav.navigate(Routes.pair(signIn = true)) }, onPlans = openPlans,
                onDemo = { nav.navigate(Routes.DEMO) { launchSingleTop = true } },
            ) {
                // Onboarded from here on: the root this leads to, so it isn't navigated to twice.
                shownRoot = Root.INBOX
                nav.navigate(Routes.HOME) { popUpTo(Routes.ONBOARDING) { inclusive = true } }
            }
        }
        composable(Routes.HOME) {
            val turnOnRcs = { Analytics.rcsBannerTapped(); nav.navigate(Routes.turnOnRcs("inbox")) }
            HomeScreen(
                vm = viewModel { HomeViewModel(live) },
                onOpen = { nav.navigate(Routes.chat(it)) },
                onNew = { nav.navigate(Routes.newChat()) },
                onSettings = { nav.navigate(Routes.settings()) },
                onUsage = { nav.navigate(Routes.USAGE) },
                onPair = { nav.navigate(Routes.pair()) },
                onPlans = openPlans,
                onOwnKey = { nav.navigate(Routes.settings(ownKey = true)) },
                onTurnOnRcs = turnOnRcs.takeIf { Roots.rcsBanner(mode) },
            )
        }
        composable(Routes.CONNECT) {
            ConnectGoogleMessagesScreen(onConnect = { nav.navigate(Routes.pair(signIn = true)) })
        }
        composable(Routes.TURN_ON_RCS, arguments = listOf(navArgument("from") { type = NavType.StringType; defaultValue = "inbox" })) { entry ->
            TurnOnRcsScreen(from = entry.arguments?.getString("from") ?: "inbox", onBack = { if (!nav.popBackStack()) onExit() })
        }
        composable(Routes.DEMO) {
            // Holds the demo while its inbox is on the back stack; leaving the inbox discards it.
            val demo = viewModel { DemoViewModel(c) }
            HomeScreen(
                vm = viewModel { HomeViewModel(demo.workspace) },
                onOpen = { nav.navigate(Routes.demoChat(it)) },
                onNew = {},
                onSettings = { nav.navigate(Routes.settings()) },
                onUsage = {},
                onPair = {},
                onPlans = openPlans,
                onOwnKey = { nav.navigate(Routes.settings(ownKey = true)) },
                onExitDemo = { nav.popBackStack(Routes.DEMO, inclusive = true) },
            )
        }
        composable(Routes.DEMO_CHAT, arguments = listOf(navArgument("threadId") { type = NavType.LongType })) { entry ->
            val threadId = entry.arguments?.getLong("threadId") ?: return@composable
            // The open demo's, or after the process was restarted here, a fresh one that the inbox below picks up.
            val workspace = remember { c.startDemo() }
            ChatScreen(
                viewModel { ChatViewModel(workspace, threadId, null, emptyList()) },
                onBack = { if (!nav.popBackStack()) onExit() }, onPair = {},
                onPlans = openPlans, onOwnKey = { nav.navigate(Routes.settings(ownKey = true)) },
            )
        }
        composable(Routes.PAIR, arguments = listOf(navArgument("signIn") { type = NavType.BoolType; defaultValue = false })) { entry ->
            val context = androidx.compose.ui.platform.LocalContext.current
            PairingScreen(
                c.bridge,
                onDone = {
                    BridgeService.start(context)
                    // Pairing from Connect Google Messages changes the mode, which may already have taken the app to
                    // the inbox: pop only this screen, never the one that replaced it.
                    if (nav.currentBackStackEntry?.id == entry.id) nav.popBackStack()
                },
                onBack = { if (nav.currentBackStackEntry?.id == entry.id) nav.popBackStack() },
                signInFirst = entry.arguments?.getBoolean("signIn") == true,
            )
        }
        composable(Routes.CHAT, arguments = listOf(navArgument("threadId") { type = NavType.LongType })) { entry ->
            val threadId = entry.arguments?.getLong("threadId") ?: return@composable
            // Only a share meant for this conversation, so one still being placed can't leak into it.
            val share = remember { pendingShare?.takeIf { it.threadId == threadId }?.share?.also { pendingShare = null } }
            val vm = viewModel { ChatViewModel(live, threadId, share?.text, share?.attachments.orEmpty()) }
            ChatScreen(
                vm, onBack = { if (!nav.popBackStack()) onExit() }, onPair = { nav.navigate(Routes.pair()) },
                onPlans = openPlans, onOwnKey = { nav.navigate(Routes.settings(ownKey = true)) },
                onTurnOnRcs = { nav.navigate(Routes.turnOnRcs("chat")); Unit }.takeIf { Roots.rcsBanner(mode) },
                onOpenChat = { nav.openChat(it, fresh = true) },
            )
        }
        composable(Routes.NEW, arguments = listOf(navArgument("group") { type = NavType.BoolType; defaultValue = false })) { entry ->
            // "New group" in the share picker: backing out returns there, share and all.
            val fromPicker = remember { nav.previousBackStackEntry?.destination?.route == Routes.SHARE }
            NewChatScreen(
                viewModel { NewChatViewModel(live) },
                share = pendingShare?.takeIf { it.threadId == null }?.share,
                startInGroupMode = entry.arguments?.getBoolean("group") == true,
                onBack = {
                    // Otherwise backing out abandons the share, so it can't leak into the next chat opened.
                    if (!fromPicker) pendingShare = null
                    if (!nav.popBackStack()) onExit()
                },
            ) { id ->
                pendingShare?.let { pendingShare = it.copy(threadId = id) }
                nav.openChat(id, fresh = true)
            }
        }
        composable(Routes.SHARE) {
            val share = pendingShare?.share
            // Nothing to place (it couldn't be restored): there's nothing to pick a chat for.
            val orphaned = remember { share == null }
            if (orphaned) {
                LaunchedEffect(Unit) { if (!nav.popBackStack()) onExit() }
                return@composable
            }
            SharePickerScreen(
                vm = viewModel { SharePickerViewModel(live) },
                share = share,
                onCancel = {
                    val external = pendingShare?.share?.fromOtherApp != false
                    pendingShare = null
                    if (!nav.popBackStack()) onExit()
                    // Like closing a share sheet: back to the app the share came from.
                    else if (external) onLeave()
                },
                onPick = { id ->
                    pendingShare?.let { pendingShare = it.copy(threadId = id) }
                    nav.openChat(id, fresh = true)
                },
                onNewGroup = { nav.navigate(Routes.newChat(group = true)) },
            )
        }
        composable(Routes.SETTINGS, arguments = listOf(navArgument("ownKey") { type = NavType.BoolType; defaultValue = false })) { entry ->
            SettingsScreen(
                vm = viewModel { SettingsViewModel(c) },
                onBack = { nav.popBackStack() },
                onModels = { nav.navigate(Routes.models(it)) },
                onUsage = { nav.navigate(Routes.USAGE) },
                onPair = { nav.navigate(Routes.pair()) },
                onPlans = openPlans,
                openOwnKey = entry.arguments?.getBoolean("ownKey") == true,
                onTurnOnRcs = { nav.navigate(Routes.turnOnRcs("settings")) },
            )
        }
        composable(Routes.PLANS) {
            PlansScreen(
                viewModel { PlansViewModel(c) },
                onBack = { if (!nav.popBackStack()) onExit() },
                onOwnKey = { nav.navigate(Routes.settings(ownKey = true)) { popUpTo(Routes.PLANS) { inclusive = true } } },
            )
        }
        composable(Routes.MODELS, arguments = listOf(navArgument("slot") { type = NavType.StringType })) { entry ->
            val slot = runCatching { ModelSlot.valueOf(entry.arguments?.getString("slot").orEmpty()) }.getOrDefault(ModelSlot.TRANSLATE)
            ModelPickerScreen(viewModel { SettingsViewModel(c) }, slot, onBack = { nav.popBackStack() })
        }
        composable(Routes.USAGE) {
            UsageScreen(viewModel { SettingsViewModel(c) }, onBack = { nav.popBackStack() })
        }
    }
}

/** [fresh] replaces the conversation's screen even when it's already open. */
private fun NavHostController.openChat(threadId: Long, fresh: Boolean = false) {
    navigate(Routes.chat(threadId)) {
        launchSingleTop = !fresh
        // Replace whatever was open above the conversation list.
        graph.findNode(Routes.HOME)?.let { popUpTo(Routes.HOME) }
    }
}
