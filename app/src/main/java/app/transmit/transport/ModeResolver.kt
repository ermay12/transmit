package app.transmit.transport

import android.app.role.RoleManager
import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Where the [TransportMode] is kept. Null until first stored: an install from before modes existed, or a new one. */
interface ModeStore {
    var mode: TransportMode?
}

/**
 * In plain shared preferences rather than the settings DataStore: it's read synchronously at process start, by the
 * boot receiver and before the connection service starts.
 */
class PrefsModeStore(context: Context) : ModeStore {
    private val prefs: SharedPreferences = context.getSharedPreferences("transport", Context.MODE_PRIVATE)

    override var mode: TransportMode?
        get() = prefs.getString(KEY, null)?.let { name -> TransportMode.entries.firstOrNull { it.name == name } }
        set(value) {
            prefs.edit().apply { if (value == null) remove(KEY) else putString(KEY, value.name) }.apply()
        }

    private companion object {
        const val KEY = "mode"
    }
}

/** Whether Transmit is the default SMS app now. The user can change it in Settings, or Google Messages can ask. */
object SmsRole {
    /**
     * What the mode rules go by: Android's answer, unless a debug build fakes it ([ModeBuild], only once set there;
     * always Android's in release builds).
     */
    fun held(context: Context): Boolean = ModeBuild.roleOverride(context) ?: heldByAndroid(context)

    /**
     * Android's answer, never faked: what the SMS transport checks before it reads, writes, sends or notifies, since
     * the phone's message store refuses an app that isn't the default SMS app.
     */
    fun heldByAndroid(context: Context): Boolean = runCatching {
        val roles = context.getSystemService(RoleManager::class.java) ?: return false
        roles.isRoleAvailable(RoleManager.ROLE_SMS) && roles.isRoleHeld(RoleManager.ROLE_SMS)
    }.getOrDefault(false)
}

/**
 * Applies the mode rules ([ModeRules]) and keeps the stored mode in step. [state] is what the app shows and runs on;
 * [refresh] re-decides it, on every resume, at cold start, when the default SMS app changes
 * ([DefaultSmsAppReceiver]) and when the Google Messages pairing changes. The role or the pairing can change while
 * Transmit isn't looking, so nothing caches the answer.
 */
class ModeResolver(
    private val store: ModeStore,
    private val roleHeld: () -> Boolean,
    private val gmPaired: () -> Boolean,
    /** The pairing works: the phone answered on the current connection ([ModeRules.resolve]). */
    private val gmConnected: () -> Boolean,
    /** Whether onboarding was finished, for [migrate]. */
    private val onboarded: suspend () -> Boolean,
) {
    private val lock = Any()
    private val _state = MutableStateFlow(AppMode.ONBOARDING)
    val state: StateFlow<AppMode> = _state

    init {
        refresh()
    }

    /** The mode as stored: [TransportMode.NONE] until one is set up. */
    val stored: TransportMode get() = store.mode ?: TransportMode.NONE

    /** Re-reads the role and the pairing and applies the rules. Cheap: call it whenever something may have changed. */
    fun refresh(): AppMode = synchronized(lock) {
        val saved = store.mode
        val mode = ModeRules.resolve(roleHeld(), gmPaired(), gmConnected(), saved ?: TransportMode.NONE)
        val keep = ModeRules.remembered(mode, saved ?: TransportMode.NONE)
        // Nothing stored and nothing to store leaves the install to [migrate].
        if (keep != (saved ?: TransportMode.NONE)) store.mode = keep
        _state.value = mode
        mode
    }

    /**
     * Once, on the first start of a version with modes: an existing install that paired or finished onboarding stays
     * in RCS mode ([ModeRules.migrated]). Until it has run, an unpaired existing user resolves as onboarding, which
     * shows the same (Google Messages') workspace, so there's nothing to see.
     */
    suspend fun migrate() {
        if (store.mode != null) return
        val done = onboarded()
        synchronized(lock) {
            if (store.mode == null) store.mode = ModeRules.migrated(gmPaired(), done)
        }
        refresh()
    }
}
