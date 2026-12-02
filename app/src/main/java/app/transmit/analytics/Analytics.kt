package app.transmit.analytics

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.util.Log
import com.google.firebase.analytics.FirebaseAnalytics
import java.net.URI

/**
 * The setup funnel, counted with Google Analytics for Firebase, so we can see where new users stop and Google Ads can
 * count the free weeks its ads lead to ([trialStarted] is the conversion). After setup, three once-per-install
 * milestones ([firstChatOpened], [firstTranslationSeen], [firstMessageSent]) show whether people get to the point of
 * the app.
 *
 * Event names can't start with "google_", "firebase_" or "ga_": Firebase drops them (it logs "reserved prefix").
 *
 * Only the events below are sent, and their parameters are fixed words, never message text, names, phone numbers,
 * email addresses or contacts. The manifest turns off the Advertising ID, ANDROID_ID, ad personalization and automatic
 * screen events. [start] turns collection on only for copies installed from Google Play (and debug builds, for
 * testing); a GitHub APK sends nothing.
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

    @Volatile
    private var alwaysTester = false

    /**
     * From [android.app.Application.onCreate]. Until then, and in unit tests, every event is dropped. [alwaysTester]:
     * a debug build, which only the developer runs, so its events never count as a real user's.
     */
    fun start(context: Context, enabled: Boolean, alwaysTester: Boolean = false) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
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
        val fa = firebase ?: return
        // Null removes the property, so everyone else simply has none.
        runCatching { fa.setUserProperty(TESTER, if (on) "yes" else null) }.onFailure { Log.w(TAG, "setUserProperty failed", it) }
    }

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

    /** Linked to Google Messages. [method]: "google" (versions with QR pairing also sent "qr"). */
    fun paired(method: String) = log("paired", "method" to method)

    /**
     * Google-account pairing stopped with an error the pairing screen shows. [reason]: a fixed word from
     * [app.transmit.gm.pairingFailureReason], such as "no_phone" or "wrong_emoji". [stage]: "find_phone" before the
     * emoji showed, "confirm" after it.
     */
    fun pairingFailed(reason: String, stage: String) = log("pairing_failed", "reason" to reason, "stage" to stage)

    /**
     * Onboarding done. [ai]: "trial" (since 1.0.8 the free week starts on its own once paired), "plan", "own_key" or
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
    fun done(event: String): Boolean = prefs?.getBoolean(DONE + event, false) ?: true

    /** Logs [event] the first time only, per install (clearing the app's data or reinstalling starts over). */
    private fun once(event: String, vararg params: Pair<String, String>) {
        val p = prefs ?: return
        synchronized(this) {
            if (p.getBoolean(DONE + event, false)) return
            p.edit().putBoolean(DONE + event, true).apply()
        }
        log(event, *params)
    }

    /** A new free week (not one restored after a reinstall). The Google Ads conversion. */
    fun trialStarted() = log("trial_started")

    /** The free week didn't start. [reason]: the app's error code, such as "trial_already_used" or "not_from_play". */
    fun trialFailed(reason: String) = log("trial_failed", "reason" to reason.lowercase())

    private fun log(event: String, vararg params: Pair<String, String>) {
        val fa = firebase ?: return
        val bundle = Bundle().apply { params.forEach { (k, v) -> putString(k, v.take(MAX_VALUE)) } }
        runCatching { fa.logEvent(event, bundle) }.onFailure { Log.w(TAG, "logEvent $event failed", it) }
    }

    /** Analytics drops parameter values longer than this. */
    private const val MAX_VALUE = 100

    private const val PREFS = "analytics"
    private const val TESTER = "tester"
    private const val DONE = "done_"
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
