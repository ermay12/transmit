package app.transmit.analytics

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.util.Log
import com.google.firebase.analytics.FirebaseAnalytics
import java.net.URI

/**
 * The setup funnel, counted with Google Analytics for Firebase, so we can see where new users stop and Google Ads can
 * count the new users its ads lead to ([trialStarted] is the conversion). After setup, three once-per-install
 * milestones ([firstChatOpened], [firstTranslationSeen], [firstMessageSent]) show whether people get to the point of
 * the app.
 *
 * Event names can't start with "google_", "firebase_" or "ga_": Firebase drops them (it logs "reserved prefix").
 *
 * Only the events below are sent, and their parameters are fixed words, never message text, names, phone numbers,
 * email addresses or contacts. The manifest turns off the Advertising ID, ANDROID_ID, ad personalization and automatic
 * screen events. [start] turns collection on only for copies installed from Google Play (and debug builds, for
 * testing); a GitHub APK sends nothing, and neither does the smstest build ("Transmit Test").
 *
 * Firebase adds its automatic events (first_open, session_start, user_engagement, app_update, os_update, app_remove,
 * in_app_purchase) with the device model, Android version, app version, language and a country from the IP address.
 * The privacy policy and docs/launch/data-safety.md describe all of it: change them with this file. Parameters that
 * reports should show are registered as custom dimensions in Google Analytics (Admin → Custom definitions); one sent
 * but not registered is collected yet never shown.
 */
object Analytics {
    private const val TAG = "Analytics"

    @Volatile
    private var firebase: FirebaseAnalytics? = null

    /** Which milestones this install has sent, and whether it's a tester's phone. */
    @Volatile
    private var prefs: SharedPreferences? = null

    /** What was sent once per install ([once], [paired]): the app's preferences, or a unit test's own. */
    internal interface Flags {
        fun isSet(key: String): Boolean

        /** Sets [key]; false when it was set already. */
        fun claim(key: String): Boolean
    }

    private class PrefsFlags(private val prefs: SharedPreferences) : Flags {
        override fun isSet(key: String) = prefs.getBoolean(key, false)

        override fun claim(key: String): Boolean = synchronized(this) {
            if (prefs.getBoolean(key, false)) return false
            prefs.edit().putBoolean(key, true).apply()
            true
        }
    }

    /** Null until [start], and in unit tests unless they set it: then once-per-install events aren't sent. */
    @Volatile
    internal var flags: Flags? = null

    @Volatile
    private var alwaysTester = false

    /**
     * From [android.app.Application.onCreate]. Until then, and in unit tests, every event is dropped. [alwaysTester]:
     * a debug build, which only the developer runs, so its events never count as a real user's.
     */
    fun start(context: Context, enabled: Boolean, alwaysTester: Boolean = false) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).also { flags = PrefsFlags(it) }
        this.alwaysTester = alwaysTester
        firebase = runCatching {
            FirebaseAnalytics.getInstance(context).also { it.setAnalyticsCollectionEnabled(enabled) }
        }.onFailure { Log.w(TAG, "Firebase Analytics unavailable", it) }.getOrNull()?.takeIf { enabled }
        // Firebase keeps user properties itself; set every start so a change of build (debug to Play) is seen.
        setTesterProperty(isTester)
    }

    /**
     * This phone is the developer's or a family member's (or a debug build): its events carry the user property
     * `tester` = "yes", so reports can leave them out. Set from the hidden switch on the version line in Settings.
     */
    val isTester: Boolean get() = alwaysTester || prefs?.getBoolean(TESTER, false) == true

    /** Turns [isTester] on or off for this install. A debug build stays a tester. */
    fun setTester(on: Boolean) {
        prefs?.edit()?.putBoolean(TESTER, on)?.apply()
        setTesterProperty(isTester)
    }

    private fun setTesterProperty(on: Boolean) {
        // Null removes the property, so everyone else simply has none.
        setProperty(TESTER, if (on) "yes" else null)
    }

    private fun setProperty(name: String, value: String?) {
        sink?.property(name, value)
        val fa = firebase ?: return
        runCatching { fa.setUserProperty(name, value) }.onFailure { Log.w(TAG, "setUserProperty failed", it) }
    }

    /** What would be sent, for unit tests, which have no Firebase. Never set in the app. */
    internal interface Sink {
        fun event(name: String, params: Map<String, String>)
        fun property(name: String, value: String?)
    }

    @Volatile
    internal var sink: Sink? = null

    /**
     * Onboarding: the languages step is done, with what was picked, to see which languages are in demand. [practice] and
     * [native] are language codes from [app.transmit.data.Languages] (such as "es" or "zh-Hans"); [level] is a
     * [app.transmit.data.Level] name in lower case.
     */
    fun languagesChosen(practice: String, native: String, level: String) =
        log("languages_chosen", "practice_language" to practice, "native_language" to native, "level" to level)

    /** Google's sign-in page opened inside the app. */
    fun googleSignInOpened() = log("signin_opened")

    /** Left Google's sign-in page before it finished. [lastUrl] says which step, as [signInStep] and [signInPage]. */
    fun googleSignInLeft(lastUrl: String?) = log("signin_left", "step" to signInStep(lastUrl), "page" to signInPage(lastUrl))

    /** Signed in to Google: the cookies for Messages for Web are there. */
    fun googleSignInDone() = log("signin_done")

    /** Google-account pairing reached the emoji to confirm in Google Messages. */
    fun pairingEmojiShown() = log("pairing_emoji_shown")

    /**
     * The user's messages are connected: the Google Ads conversion for a working setup. [mode]: "rcs" when linked to
     * Google Messages ([method] "google"; versions with QR pairing also sent "qr"; versions before 1.1.0 sent no mode),
     * or "sms" when a new user who made Transmit their texting app reaches the inbox ([method] "sms_role").
     *
     * Sent once per install (from 1.1.0): connecting Google Messages after SMS mode, or pairing again from Settings,
     * isn't a new setup. An install that paired or finished setup in an earlier version counted it then
     * ([pairedBefore]).
     */
    fun paired(method: String, mode: String) {
        // So this event, and every one after it, carries the mode as a user property too.
        setMode(mode)
        val f = flags ?: return
        if (!f.claim(DONE + PAIRED)) return
        log("paired", "method" to method, "mode" to mode)
    }

    /** This install paired or finished setup before `paired` was counted once per install: it was sent then. */
    fun pairedBefore() {
        flags?.claim(DONE + PAIRED)
    }

    /**
     * User property `mode`: "sms" (Transmit is the texting app), "rcs" (Google Messages for Web), "connect" (was in SMS
     * mode, and the role went elsewhere: Connect Google Messages shows) or "none" (not set up yet). Set whenever the
     * mode changes ([app.transmit.transport.ModeAnalytics]).
     */
    fun setMode(mode: String) = setProperty(MODE, mode)

    /**
     * "Make Transmit your texting app": Android's default-SMS-app dialog was asked for. [from]: "onboarding" or
     * "connect" (Keep using SMS in Transmit, on Connect Google Messages). [via]: "dialog", or "settings" when Android
     * no longer shows the dialog (after repeated denials) and Default apps opens instead.
     */
    fun smsRoleRequested(from: String, via: String) = log("sms_role_requested", "from" to from, "via" to via)

    /** Transmit became the default SMS app after [smsRoleRequested] from [from]. */
    fun smsRoleGranted(from: String) = log("sms_role_granted", "from" to from)

    /** The user came back from [smsRoleRequested] without making Transmit the default SMS app. */
    fun smsRoleDenied(from: String) = log("sms_role_denied", "from" to from)

    /** Transmit was the default SMS app and isn't any more: usually Google Messages was made the default. */
    fun smsRoleLost() = log("sms_role_lost")

    /** "You will miss RCS group chats until you set up RCS", the SMS-mode inbox's banner, was tapped. */
    fun rcsBannerTapped() = log("rcs_banner_tapped")

    /**
     * "Open Messages" on Turn on RCS. [from]: "inbox" (the banner) or "settings". [opened]: "messages" (Google
     * Messages), or "play" (its Play listing, when it isn't installed).
     */
    fun rcsSetupOpenedMessages(from: String, opened: String) = log("rcs_setup_opened_messages", "from" to from, "opened" to opened)

    /**
     * Back in Transmit after [rcsSetupOpenedMessages], however long after. [switched]: another app (Google Messages,
     * usually) became the default SMS app meanwhile, so Connect Google Messages shows.
     */
    fun rcsSetupReturned(switched: Boolean) = log("rcs_setup_returned", "switched" to if (switched) "yes" else "no")

    /**
     * Google-account pairing stopped with an error the pairing screen shows. [reason]: a fixed word from
     * [app.transmit.gm.pairingFailureReason], such as "no_phone" or "wrong_emoji". [stage]: "find_phone" before the
     * emoji showed, "confirm" after it, "sign_in" when Google's page left an incomplete session ("signin_incomplete").
     * "signin_rejected" also covered "bot_check" and "account_not_allowed" before 1.2.0.
     */
    fun pairingFailed(reason: String, stage: String) = log("pairing_failed", "reason" to reason, "stage" to stage)

    /**
     * Onboarding done. [ai]: "free" (turned on by itself; "trial" before 1.2.0, for the free week), "plan", "own_key" or
     * "none". Versions before 1.0.8 also sent pairing_skipped, for "Do this later" on the pairing step.
     */
    fun onboardingFinished(ai: String) = log("onboarding_finished", "ai" to ai)

    /** A new demo session with the sample chats started. */
    fun demoOpened() = log("demo_opened")

    /** Milestone: a chat of the user's own (not the demo's) opened for the first time on this install. */
    fun firstChatOpened() = once(FIRST_CHAT_OPENED)

    /** Milestone: a translated incoming message first showed in one of the user's own chats on this install. */
    fun firstTranslationSeen() = once(FIRST_TRANSLATION_SEEN)

    /**
     * Milestone: the user's first message sent from Transmit on this install (not in the demo). [translated]: written
     * in the practice language and sent translated, rather than typed as is.
     */
    fun firstMessageSent(translated: Boolean) = once(FIRST_MESSAGE_SENT, "translated" to if (translated) "yes" else "no")

    /** Whether milestone [event] was already sent on this install, so callers can skip watching for it. */
    fun done(event: String): Boolean = flags?.isSet(DONE + event) ?: true

    /** Logs [event] the first time only, per install (clearing the app's data or reinstalling starts over). */
    private fun once(event: String, vararg params: Pair<String, String>) {
        val f = flags ?: return
        if (!f.claim(DONE + event)) return
        log(event, *params)
    }

    /**
     * A device's first time on the free plan (not after a reinstall, nor after a free week from before 1.2.0). The Google
     * Ads conversion: it keeps the name it had for the free week, so its counts carry on.
     */
    fun trialStarted() = log("trial_started")

    /**
     * The free plan didn't start. [reason]: the app's error code, such as "device_not_supported" or "not_from_play".
     * [cause] (from 1.2.0), where known: what exactly failed, as a fixed word. "play_integrity_-18" is Play Integrity's
     * error code on the phone; "upstream_error" or "http_502" came from the server.
     */
    fun trialFailed(reason: String, cause: String? = null) =
        log("trial_failed", *listOfNotNull("reason" to reason.lowercase(), cause?.let { "cause" to it }).toTypedArray())

    private fun log(event: String, vararg params: Pair<String, String>) {
        sink?.event(event, params.toMap())
        val fa = firebase ?: return
        val bundle = Bundle().apply { params.forEach { (k, v) -> putString(k, v.take(MAX_VALUE)) } }
        runCatching { fa.logEvent(event, bundle) }.onFailure { Log.w(TAG, "logEvent $event failed", it) }
    }

    /** Analytics drops parameter values longer than this. */
    private const val MAX_VALUE = 100

    private const val PREFS = "analytics"
    private const val TESTER = "tester"
    private const val MODE = "mode"
    private const val DONE = "done_"
    private const val PAIRED = "paired"
    const val FIRST_CHAT_OPENED = "first_chat_opened"
    const val FIRST_TRANSLATION_SEEN = "first_translation_seen"
    const val FIRST_MESSAGE_SENT = "first_message_sent"

    /**
     * Which of Google's sign-in steps [url] is, in a word: where people give up. From the host and path only; the query
     * (which can hold the email address) is never read.
     */
    internal fun signInStep(url: String?): String {
        val (host, path) = hostAndPath(url) ?: return "loading"
        val p = path.lowercase()
        return when {
            host.startsWith("messages.google.") -> "messages"
            host == "gds.google.com" || "speedbump" in p -> "interstitial"
            "rejected" in p || "disallowed" in p -> "rejected"
            "/challenge/pwd" in p -> "password"
            "/challenge/selection" in p -> "choose_method"
            "/challenge/" in p -> "verify"
            "recovery" in p -> "recovery"
            "signup" in p -> "create_account"
            "accountchooser" in p -> "choose_account"
            "identifier" in p -> "email"
            else -> "other"
        }
    }

    /**
     * [url]'s host and path, for the steps [signInStep] doesn't know. Path segments other than plain words (and
     * versions like "v3") become "*", so an ID or token in a path never leaves the phone; the query and fragment are
     * dropped.
     */
    internal fun signInPage(url: String?): String {
        val (host, path) = hostAndPath(url) ?: return ""
        val segments = path.split('/').filter { it.isNotEmpty() }.map { if (WORD.matches(it)) it else "*" }
        return (host + "/" + segments.joinToString("/")).take(MAX_VALUE)
    }

    private val WORD = Regex("[A-Za-z_-]{1,40}|v\\d{1,2}")

    private fun hostAndPath(url: String?): Pair<String, String>? {
        val uri = url?.let { runCatching { URI(it) }.getOrNull() } ?: return null
        val host = uri.host?.lowercase() ?: return null
        return host to (uri.rawPath ?: "")
    }
}
