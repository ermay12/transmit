package app.transmit.transport

import android.content.Context
import app.transmit.analytics.Analytics

/** What [ModeAnalytics] has seen, kept across process restarts: the role can go while Transmit isn't running. */
interface ModeAnalyticsStore {
    /** The mode last decided. */
    var lastMode: AppMode?

    /** "Open Messages" on Turn on RCS was tapped, and the user hasn't come back to Transmit since. */
    var rcsSetupPending: Boolean
}

class PrefsModeAnalyticsStore(context: Context) : ModeAnalyticsStore {
    private val prefs = context.getSharedPreferences("mode_analytics", Context.MODE_PRIVATE)

    override var lastMode: AppMode?
        get() = prefs.getString("last", null)?.let { v -> AppMode.entries.firstOrNull { it.name == v } }
        set(value) = prefs.edit().putString("last", value?.name).apply()

    override var rcsSetupPending: Boolean
        get() = prefs.getBoolean("rcs_setup", false)
        set(value) = prefs.edit().putBoolean("rcs_setup", value).apply()
}

/**
 * The mode's analytics: the user property `mode`, `sms_role_lost`, and the trip to Google Messages from Turn on RCS
 * (`rcs_setup_opened_messages`, then `rcs_setup_returned` on the next return, however much later).
 */
class ModeAnalytics(private val store: ModeAnalyticsStore) {
    /** Every mode decided ([ModeResolver.state]). Losing the role counts once, even if it went while Transmit was closed. */
    fun onMode(mode: AppMode) {
        Analytics.setMode(value(mode))
        val last = store.lastMode
        if (last == AppMode.SMS && mode != AppMode.SMS) Analytics.smsRoleLost()
        if (last != mode) store.lastMode = mode
    }

    /** "Open Messages" on Turn on RCS opened [opened] ("messages", or "play" for its listing). [from]: "inbox" or "settings". */
    fun rcsSetupOpened(from: String, opened: String) {
        Analytics.rcsSetupOpenedMessages(from, opened)
        store.rcsSetupPending = true
    }

    /** Transmit's screen is back, with the mode re-decided as [mode]. */
    fun resumed(mode: AppMode) {
        if (!store.rcsSetupPending) return
        store.rcsSetupPending = false
        Analytics.rcsSetupReturned(switched = mode != AppMode.SMS)
    }

    companion object {
        /** The user property's value for [mode]. */
        fun value(mode: AppMode): String = when (mode) {
            AppMode.SMS -> "sms"
            AppMode.RCS -> "rcs"
            AppMode.CONNECT_GOOGLE_MESSAGES -> "connect"
            AppMode.ONBOARDING -> "none"
        }
    }
}
