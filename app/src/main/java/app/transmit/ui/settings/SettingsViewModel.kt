package app.transmit.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.transmit.AppContainer
import app.transmit.access.AiAccess
import app.transmit.access.RefreshTrigger
import app.transmit.ui.access.AccessText
import app.transmit.ui.access.TrialStarter
import app.transmit.ai.AiException
import app.transmit.ai.Effort
import app.transmit.ai.ModelInfo
import app.transmit.ai.Price
import app.transmit.ai.ProviderType
import app.transmit.data.AppSettings
import app.transmit.data.ChatDefaults
import app.transmit.data.Level
import app.transmit.data.ModelSlot
import app.transmit.data.NotificationContent
import app.transmit.data.Romanization
import app.transmit.data.ScriptDisplay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface KeyCheck {
    data object Idle : KeyCheck
    data object Checking : KeyCheck
    data class Ok(val models: Int) : KeyCheck
    data class Failed(val message: String) : KeyCheck
}

data class ModelsState(val loading: Boolean = false, val models: List<ModelInfo> = emptyList(), val error: String? = null)

data class SpendRow(val label: String, val cost: Double, val calls: Int)

data class UsageUi(
    val total: Double = 0.0,
    val limit: Double = 0.0,
    val resetsAt: Long = 0,
    val byPurpose: List<SpendRow> = emptyList(),
    val byChat: List<SpendRow> = emptyList(),
)

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModel(private val c: AppContainer) : ViewModel() {
    val settings: StateFlow<AppSettings?> = c.settings.settings.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val keyCheck = MutableStateFlow<KeyCheck>(KeyCheck.Idle)
    val models = MutableStateFlow(ModelsState())
    val keyVersion = c.secrets.version
    val spent: StateFlow<Double> = c.dao.spentSinceFlow(c.live.current.budget.periodStart())
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0.0)

    val bridge = c.bridge.state
    val isPaired get() = c.bridge.isPaired

    /** SMS or RCS mode, or not set up yet: SMS mode has no Google Messages row, and onboarding asks for the role. */
    val mode = c.modes.state

    // ---- AI access -----------------------------------------------------------------------------

    val accessManager get() = c.access
    val access = c.access.access
    val allowance = c.access.allowance
    val trial = TrialStarter(viewModelScope, c.access)
    val restoring = MutableStateFlow(false)

    /** The user's own key from now on; a trial or subscription stays for a switch back. */
    fun useOwnKey() = launch { c.access.useOwnKey() }

    /** "Not now". */
    fun turnOffAi() = launch { c.access.turnOff() }

    /** Back to the trial or subscription; [onNoPlan] when there's none left (show the plans). */
    fun switchToManaged(onNoPlan: () -> Unit) = launch { if (!c.access.useManaged()) onNoPlan() }

    fun restore(onResult: (String) -> Unit) {
        if (restoring.value) return
        restoring.value = true
        launch {
            val error = c.access.restore()
            restoring.value = false
            onResult(AccessText.restoreResult(error, c.access.current()).resolve(c.context))
        }
    }

    /** Settings is showing: bring the plan up to date (at most every 30 s), while the last known state stays. */
    fun shown() = c.planRefresh.request(RefreshTrigger.SETTINGS_OPENED)

    /** Installed from Google Play: only then are the free week and subscriptions offered. */
    val canBuy get() = c.purchases.available

    /** Gets Play Integrity ready while the user reads about the free week. */
    fun warmTrial() = c.trialCheck.warm()

    fun unpair() {
        viewModelScope.launch { c.bridge.unpair() }
    }
    fun hasKey(p: ProviderType) = c.ai.hasKey(p)

    /** Key preview that never reveals more than the last four characters. */
    fun maskedKey(p: ProviderType): String? = c.ai.apiKey(p)?.takeIf { it.isNotBlank() }?.let { "••••" + it.takeLast(4) }

    private fun launch(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }

    fun setNative(code: String) = launch {
        val s = c.settings.current()
        // Keep native and practice languages distinct by swapping when they collide.
        if (code == s.targetLang) c.settings.setLanguages(code, s.nativeLang) else c.settings.setNativeLang(code)
    }

    fun setTarget(code: String) = launch {
        val s = c.settings.current()
        if (code == s.nativeLang) c.settings.setLanguages(s.targetLang, code) else c.settings.setTargetLang(code)
    }

    fun setLevel(level: Level) = launch { c.settings.setLevel(level) }

    fun setProvider(p: ProviderType) = launch {
        c.settings.setProvider(p)
        keyCheck.value = KeyCheck.Idle
        models.value = ModelsState()
    }

    fun setCustomBaseUrl(url: String) = launch { c.settings.setCustomBaseUrl(url) }

    /** Validates then stores a key. The key is only ever kept in the encrypted store. */
    fun saveKey(p: ProviderType, key: String, onSaved: () -> Unit = {}) {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) return
        keyCheck.value = KeyCheck.Checking
        launch {
            try {
                val n = c.ai.testKey(p, trimmed)
                c.ai.setApiKey(p, trimmed)
                c.settings.pickStartingModels(p, c.ai.listModels(p).mapTo(HashSet()) { it.id })
                keyCheck.value = KeyCheck.Ok(n)
                onSaved()
            } catch (e: AiException) {
                keyCheck.value = KeyCheck.Failed(e.message ?: "Key check failed")
            } catch (e: Exception) {
                keyCheck.value = KeyCheck.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    /**
     * Removing the key the app translates with also leaves own-key mode, which has nothing to use without it: back to
     * the free week or plan if one still gives AI, otherwise to no AI (or "ended"), so the app offers the way back.
     */
    fun removeKey(p: ProviderType) {
        c.ai.setApiKey(p, null)
        keyCheck.value = KeyCheck.Idle
        models.value = ModelsState()
        launch {
            if (c.access.current() == AiAccess.Byok && c.settings.current().provider == p) c.access.turnOff()
        }
    }

    fun loadModels(refresh: Boolean = false) {
        models.value = models.value.copy(loading = true, error = null)
        launch {
            val p = c.settings.current().provider
            models.value = try {
                ModelsState(models = c.ai.listModels(p, refresh))
            } catch (e: AiException) {
                ModelsState(models = models.value.models, error = e.message)
            } catch (e: Exception) {
                ModelsState(models = models.value.models, error = e.message ?: e.javaClass.simpleName)
            }
        }
    }

    fun setModel(slot: ModelSlot, id: String) = launch {
        val s = c.settings.current()
        c.settings.setModel(s.provider, slot, id)
        // Drop an effort the new model can't use.
        val info = models.value.models.firstOrNull { it.id == id }
        if (info != null && info.efforts.isNotEmpty() && s.effort(slot) !in info.efforts && s.effort(slot) != Effort.DEFAULT) {
            c.settings.setEffort(s.provider, slot, Effort.DEFAULT)
        }
    }

    fun setEffort(slot: ModelSlot, effort: Effort) = launch { c.settings.setEffort(c.settings.current().provider, slot, effort) }

    fun setPriceOverride(model: String, price: Price?) = launch { c.settings.setPriceOverride(c.settings.current().provider, model, price) }

    fun setMonthlyBudget(v: Double) = launch { c.settings.setMonthlyBudget(v) }
    fun setContactDefaults(d: ChatDefaults) = launch { c.settings.setContactDefaults(d) }
    fun setUnknownDefaults(d: ChatDefaults) = launch { c.settings.setUnknownDefaults(d) }
    fun setContextMessages(n: Int) = launch { c.settings.setContextMessages(n) }
    fun setTranslateOutgoing(v: Boolean) = launch { c.settings.setTranslateOutgoing(v) }
    fun setNotificationContent(v: NotificationContent) = launch { c.settings.setNotificationContent(v) }
    fun setDeliveryReports(v: Boolean) = launch { c.settings.setDeliveryReports(v) }
    fun setScriptDisplay(r: Romanization, v: ScriptDisplay) = launch { c.settings.setScriptDisplay(r, v) }
    fun setOnboarded() = launch { c.settings.setOnboarded(true) }
    /** Opened from Settings: Home needn't offer it too. */
    fun doubleAlertsTipSeen() = launch { c.settings.setDoubleAlertsTipSeen() }

    suspend fun price(model: String): Price? {
        val s = c.settings.current()
        return c.ai.price(s.provider, model, s)
    }

    // ---- usage ---------------------------------------------------------------------------------

    val usage: StateFlow<UsageUi> = c.settings.settings.flatMapLatest { s ->
        val since = c.live.current.budget.periodStart()
        combine(c.dao.spentSinceFlow(since), c.dao.spendByPurpose(since), c.dao.spendByThread(since)) { total, purposes, threads ->
            val chats = withContext(Dispatchers.IO) {
                threads.map { t ->
                    val label = t.threadId?.let { id ->
                        val r = c.live.current.messaging.recipientsForThread(id)
                        if (r.isEmpty()) "Deleted chat"
                        else c.dao.chatSettings(id)?.name ?: r.joinToString(", ") { c.contacts.lookup(it).displayName }
                    } ?: "Drafts & tools"
                    SpendRow(label, t.cost, t.calls)
                }
            }
            UsageUi(
                total = total,
                limit = s.monthlyBudgetUsd,
                resetsAt = c.live.current.budget.nextReset(),
                byPurpose = purposes.map { SpendRow(purposeLabel(it.purpose), it.cost, it.calls) },
                byChat = chats,
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UsageUi())

    private fun purposeLabel(p: String) = when (p) {
        "TRANSLATE_INCOMING" -> "Incoming translations"
        "TRANSLATE_OUTGOING" -> "Sent-message translations"
        "TRANSLATE_DRAFT" -> "Compose translations"
        "ROMANIZE" -> "Pinyin & romaji"
        "EXPLAIN" -> "Explanations"
        "FEEDBACK" -> "Feedback"
        "SPEAK" -> "Listen"
        else -> p
    }
}
