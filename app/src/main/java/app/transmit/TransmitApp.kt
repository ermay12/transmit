package app.transmit

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.Configuration
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.video.VideoFrameDecoder
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.transmit.access.AccessBuild
import app.transmit.access.AccessListener
import app.transmit.access.AccessManager
import app.transmit.access.AccessStore
import app.transmit.access.AccessWork
import app.transmit.access.IncidentMonitor
import app.transmit.access.PlayAccessBackend
import app.transmit.analytics.Analytics
import app.transmit.access.PlanRefresher
import app.transmit.access.PurchaseQueue
import app.transmit.access.Purchases
import app.transmit.access.RefreshTrigger
import app.transmit.access.WorkerApi
import app.transmit.ai.AiService
import app.transmit.ui.pairing.GoogleSignInCookies
import app.transmit.ui.pairing.WebViewBotGuard
import app.transmit.ai.ProviderType
import app.transmit.data.ContactsRepository
import app.transmit.demo.DemoSession
import app.transmit.data.SecretStore
import app.transmit.data.SettingsRepository
import app.transmit.data.db.AppDatabase
import app.transmit.notify.ConversationShortcuts
import app.transmit.notify.IncomingWorker
import app.transmit.notify.Notifier
import app.transmit.smart.SmartLinks
import app.transmit.gm.BridgeService
import app.transmit.gm.GmBridge
import app.transmit.gm.GmInbox
import app.transmit.gm.GmSender
import app.transmit.gm.GmTransport
import app.transmit.messaging.NewReaction
import app.transmit.messaging.TransportEvents
import app.transmit.sms.SmsModeEntries
import app.transmit.sms.SmsTransport
import app.transmit.transport.AppMode
import app.transmit.transport.ChatCarryOver
import app.transmit.transport.LiveWorkspace
import app.transmit.transport.ModeAnalytics
import app.transmit.transport.ModeResolver
import app.transmit.transport.PrefsModeAnalyticsStore
import app.transmit.transport.PrefsModeStore
import app.transmit.transport.SmsRole
import app.transmit.transport.TransportMode
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private val Context.accessDataStore: DataStore<Preferences> by preferencesDataStore(name = "access")

/** Manual dependency graph; one instance per process. */
@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class AppContainer(val context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val contacts = ContactsRepository(context)
    val db = AppDatabase.build(context)
    val dao = db.dao()
    val settings = SettingsRepository(context)
    val secrets = SecretStore(context)
    /** Kept warm so language pickers open already sorted. */
    val recentLanguages: StateFlow<List<String>> = settings.recentLanguages.stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** What every transport reports as messages come and go: alerts, translations and notification updates. */
    private val events = object : TransportEvents {
        override suspend fun incoming(threadId: Long, keys: List<String>) {
            notifier.showThread(threadId, alert = true)
            keys.forEach { IncomingWorker.enqueue(context, threadId, it) }
        }

        override suspend fun reacted(threadId: Long, reactions: List<NewReaction>) {
            notifier.reacted(threadId, reactions)
            reactions.map { it.target }.distinct().forEach { IncomingWorker.enqueueReactedTo(context, threadId, it) }
        }

        override suspend fun readElsewhere(threadId: Long) {
            notifier.readElsewhere(threadId)
        }

        override suspend fun sendFailed(threadId: Long) {
            notifier.notifySendFailed(threadId)
        }

        override fun isOnScreen(threadId: Long) = notifier.activeThreadId == threadId
    }

    /** The connection to Google Messages on the phone, which does the messaging in RCS mode. */
    val bridge: GmBridge = GmBridge(
        secrets, db.gmDao(), dao, contacts, File(context.cacheDir, "gm-media"), scope,
        onIncoming = events::incoming,
        onReacted = events::reacted,
        onReadElsewhere = events::readElsewhere,
        isOnScreen = events::isOnScreen,
        // Only in RCS mode: leaving SMS mode, an old pairing that turns out to have expired just leaves the user on
        // Connect Google Messages, which already asks.
        onLoggedOut = { reason -> if (modes.state.value == AppMode.RCS) notifier.notifyLoggedOut(reason) },
        clearWebSignIn = {
            // Only where the in-app sign-in was ever opened (QR pairing never loads a WebView); CookieManager wants the
            // main thread, and throws while the WebView package is updating.
            if (File(context.dataDir, "app_webview").exists()) {
                Handler(Looper.getMainLooper()).post { runCatching { GoogleSignInCookies.clear() } }
            }
        },
        botGuard = WebViewBotGuard(context),
    )
    /**
     * SMS or RCS mode, from the SMS role, the Google Messages pairing and what was stored (docs/product/sms-mode.md).
     * Re-decided on every resume (MainActivity), when the default SMS app changes and when the pairing does.
     */
    val modes = ModeResolver(
        PrefsModeStore(context), roleHeld = { SmsRole.held(context) }, gmPaired = { bridge.isPaired }, gmConnected = { bridge.isLinked },
        onboarded = { settings.current().onboarded },
    )
    /** The mode's user property and events: the role lost, the trip to Google Messages from Turn on RCS. */
    val modeAnalytics = ModeAnalytics(PrefsModeAnalyticsStore(context))

    /** RCS mode's inbox, sending and connection. */
    private val gm = GmTransport(
        bridge, GmInbox(context, db, bridge), GmSender(context, db.gmDao(), dao, bridge, scope, events::sendFailed), scope,
    )

    private val accessServices = AccessBuild.services(context, secrets, scope)
    /** Where AI comes from: the free plan, a subscription, the user's own key, or none. */
    val access = AccessManager(
        store = AccessStore(context.accessDataStore) { ProviderType.entries.any { secrets.has(it.secretName) } },
        vault = secrets,
        backend = accessServices.backend,
        allowanceSource = accessServices.allowance,
        managedSpend = { since -> dao.managedSpentSinceFlow(since) },
        scope = scope,
        isForeground = { ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) },
        autoStart = false,
    )
    /** Play's purchase sheet, and getting every purchase's key from the Worker. */
    val purchases = Purchases(
        accessServices.store, access, PurchaseQueue(secrets), scope,
        // A purchase the Worker answered for brings the plan with it; otherwise the plan may have changed unseen.
        onFlowReturned = { sent -> if (sent) planRefresh.upToDate() else planRefresh.request(RefreshTrigger.PURCHASE_FLOW) },
    ) { AccessWork.scheduleDelivery(context) }
    /**
     * Keeps the plan current while the app stays open: the Plans and Settings screens ask when they show, and a
     * purchase flow that sent nothing to the Worker asks when it returns.
     */
    val planRefresh: PlanRefresher = PlanRefresher.forPlan(scope, purchases, access)
    /** Play Integrity for the free plan; warmed when a screen that can turn it on opens. */
    val deviceCheck = accessServices.attestation
    /** A problem the Worker says is going on, for the banner; asked for while the app is on screen. */
    val incidents = IncidentMonitor(
        WorkerApi()::status, settings.dismissedIncident, settings::setDismissedIncident, scope, SystemClock::elapsedRealtime,
    )
    val ai = AiService(settings, secrets, accessServices.managedAi)
    /**
     * SMS mode's inbox, sending and receiving: the phone's own SMS/MMS, while Transmit is the default SMS app. Made on
     * first use, by SMS mode or by a text arriving (the receivers reach it here). Declared before [live], which makes
     * it at once when the app starts in SMS mode.
     */
    val sms: SmsTransport by lazy {
        SmsTransport.create(
            context, events, scope,
            enterSmsMode = ::enterSmsMode,
            copyTranslations = { from, to -> dao.copyTranslations(from, to) },
        )
    }

    /**
     * The user's own messages, as the inbox, chats, notifications and share targets work on them: Google Messages', or
     * in SMS mode the phone's own SMS/MMS. Read `live.current` when it's needed; it changes with the mode.
     */
    val live = LiveWorkspace(modes.state, rcs = Workspace.live(this, gm), makeSms = { Workspace.live(this, sms) }, scope = scope)

    /**
     * A text arrived for Transmit as the default SMS app: SMS mode is on, or comes on now if the role came a moment ago
     * and nothing has re-decided the mode yet. False once the role has gone, so nothing is announced.
     */
    private suspend fun enterSmsMode(): Boolean {
        if (modes.state.value != AppMode.SMS) modes.refresh()
        if (modes.state.value != AppMode.SMS) return false
        // The workspace follows the mode on the app's scope; wait for it so the alert reads SMS mode's conversations.
        return withTimeoutOrNull(2_000) { live.workspace.first { it.transport === sms } } != null
    }

    /** Per-chat settings, drafts and names follow the user between SMS and RCS mode. */
    private val carryOver = ChatCarryOver(ChatCarryOver.PrefsStore(context), dao)
    /** Recent conversations in the system share sheet and launcher, and behind notifications. */
    val shortcuts = ConversationShortcuts(context, live, contacts, dao)
    val notifier: Notifier = Notifier(context, live, contacts, dao, settings, shortcuts)
    val smart = SmartLinks()

    private val demoLock = Any()
    private var demo: DemoSession? = null

    /** The reviewer demo's sample chats: the open demo's, or a fresh one. */
    fun startDemo(): Workspace = synchronized(demoLock) {
        (demo ?: DemoSession(this).also { demo = it; Analytics.demoOpened() }).workspace
    }

    /** Leaves the demo that [workspace] belongs to, discarding everything in it. */
    fun endDemo(workspace: Workspace) = synchronized(demoLock) {
        if (demo?.workspace === workspace) {
            demo?.close()
            demo = null
        }
    }

    init {
        // Before anything is posted: notifications from the transport this process didn't start in go.
        runCatching { notifier.checkTransportAtStart() }.onFailure { Log.w("AppContainer", "Notification check failed", it) }
        scope.launch { modes.migrate() }
        // `paired` counts once per install: one that paired or finished setup in an earlier version sent it then.
        scope.launch { if (bridge.isPaired || settings.current().onboarded) Analytics.pairedBefore() }
        scope.launch { modes.state.collect(modeAnalytics::onMode) }
        // Pairing, unpairing or a pairing that ended can change the mode.
        scope.launch { bridge.state.collect { modes.refresh() } }
        // The transport changed: the other one's notifications go, and Google Messages connects only outside SMS mode.
        scope.launch {
            live.workspace.drop(1).collect { w ->
                notifier.transportChanged()
                if (w.transport === gm) BridgeService.start(context) else bridge.disconnect()
            }
        }
        // SMS mode's checks (messages left sending, MMS left to download) each time SMS mode comes on: a send whose
        // result came while the role was away would otherwise show as sending for good.
        scope.launch {
            val entries = SmsModeEntries()
            modes.state.collect { mode ->
                when (entries.next(mode == AppMode.SMS)) {
                    SmsModeEntries.Entry.FIRST -> sms.entered(afterRoleLoss = false)
                    SmsModeEntries.Entry.RETURN -> sms.entered(afterRoleLoss = true)
                    null -> Unit
                }
            }
        }
        // Chats carry over between modes once the new one has its conversations, and their people are noted meanwhile.
        scope.launch {
            live.workspace.flatMapLatest { w ->
                combine(
                    w.link.synced, dao.allChatSettings(), dao.drafts(),
                    w.messaging.changes.debounce(2_000).onStart { emit(Unit) },
                ) { synced, chatSettings, drafts, _ -> Triple(w, synced, (chatSettings.map { it.threadId } + drafts.map { it.threadId }).toSet()) }
            }.debounce(500).collect { (w, synced, threadIds) ->
                if (!synced) return@collect
                val sms = w.transport !== gm
                val mode = if (sms) TransportMode.SMS else TransportMode.RCS
                runCatching {
                    carryOver.arrive(mode, w.transport, previous = if (sms) gm else this@AppContainer.sms, threadIds)
                    carryOver.record(mode, w.transport, threadIds)
                }.onFailure { Log.w("AppContainer", "Carrying chats over failed", it) }
            }
        }
        // Back online after an outage, reconnect now rather than when the retry's wait runs out.
        context.getSystemService(ConnectivityManager::class.java)?.registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = bridge.networkAvailable()
            },
        )
        access.listener = object : AccessListener {
            override fun onEndedInBackground() = notifier.notifySubscriptionEnded(purchases.available)
            override fun onInUseElsewhereInBackground() = notifier.notifyInUseElsewhere()
        }
        access.start()
    }

    /**
     * The first run after an update from before the free plan (1.2.0), and until the user has been told: what the free
     * week left behind goes, and [FreeNewsWorker] takes it from there.
     */
    suspend fun announceFreePlan() {
        if (!access.freeNewsDue()) return
        notifier.cancelPlan()
        AccessWork.cancelOldReminder(context)
        AccessWork.scheduleFreeNews(context)
    }

    @Volatile private var accessCheckedAt = 0L

    /**
     * Each time the app's screen comes back (MainActivity resumed), the same whether it's from the launcher, Recents,
     * a notification or another app: the free plan's key if it's still to come, a subscription that ended meanwhile
     * (OpenRouter refuses a key the Worker turned off), OpenRouter's figure for the allowance, and purchases still to be
     * delivered. Not while Play's purchase sheet is open or its token is on its way: that answer is the plan. The
     * Worker itself is asked daily, near the limit and after the paid period's end ([AccessManager.watchPeriodEnd]).
     */
    fun checkAccess() {
        if (purchases.flowOpen) return
        val now = System.currentTimeMillis()
        synchronized(this) {
            // One resume can come with another a moment later (a permission prompt closing, say).
            if (now - accessCheckedAt < ACCESS_CHECK_GAP_MS) return
            accessCheckedAt = now
        }
        scope.launch {
            access.reconcile()
            purchases.sync()
        }
    }

    private companion object {
        const val ACCESS_CHECK_GAP_MS = 2_000L
    }
}

class TransmitApp : Application(), Configuration.Provider, SingletonImageLoader.Factory {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // The setup funnel: only the Play copy counts it (a GitHub APK sends nothing), and debug builds for testing,
        // marked as a tester's so they never count as a real user. The smstest build ("Transmit Test") never does.
        Analytics.start(
            this,
            enabled = BuildConfig.ANALYTICS && (BuildConfig.DEBUG || PlayAccessBackend.installedFromPlay(this)),
            alwaysTester = BuildConfig.DEBUG,
        )
        container = AppContainer(this)
        container.notifier.createChannels()
        container.shortcuts.start(container.scope)
        BridgeService.start(this)
        AccessWork.scheduleDailyRefresh(this)
        container.scope.launch { container.announceFreePlan() }
        // Coming back is checked in MainActivity.onResume (container.checkAccess); while a screen of the app shows,
        // the end of the paid period is watched for, so a lapse or a renewal shows without leaving the app.
        val process = ProcessLifecycleOwner.get()
        process.lifecycleScope.launch {
            process.repeatOnLifecycle(Lifecycle.State.STARTED) {
                container.access.watchPeriodEnd(busy = { container.purchases.flowOpen })
            }
        }
        process.lifecycleScope.launch {
            process.repeatOnLifecycle(Lifecycle.State.STARTED) { container.incidents.watch() }
        }
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().build()

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context).components {
            add(VideoFrameDecoder.Factory())
            // Group pictures load from the web; registered here rather than trusting service discovery after R8.
            add(OkHttpNetworkFetcherFactory())
        }.build()
}

val Context.app: TransmitApp get() = applicationContext as TransmitApp
