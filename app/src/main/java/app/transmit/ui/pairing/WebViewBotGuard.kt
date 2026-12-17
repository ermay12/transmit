package app.transmit.ui.pairing

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import app.transmit.gm.BotGuard
import app.transmit.gm.BotGuardException
import app.transmit.gm.BotGuardToken
import app.transmit.gm.botGuardAnswer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.coroutines.resume
import kotlin.random.Random

/**
 * Runs Google's bot check in a WebView, the only place it can run: the token comes out of an obfuscated program
 * Google serves, and that program has to execute on a page of messages.google.com, signed in as the user.
 *
 * The page is loaded off-screen — nothing is shown — and thrown away with the token. Where the in-app sign-in has
 * already been cleared, the pairing's own cookies are put back for the load and cleared again after, so Google's
 * cookies are still kept nowhere but the encrypted pairing.
 */
class WebViewBotGuard(private val context: Context) : BotGuard {

    override suspend fun mint(cookies: Map<String, String>): BotGuardToken = withContext(Dispatchers.Main) {
        try {
            withTimeout(TIMEOUT_MS) { run(cookies) }
        } catch (e: TimeoutCancellationException) {
            throw BotGuardException("it took too long")
        } catch (e: CancellationException) {
            throw e
        } catch (e: BotGuardException) {
            throw e
        } catch (e: Exception) {
            // A WebView that won't start, say: pairing should report it, not crash.
            Log.w(TAG, "Bot check failed", e)
            throw BotGuardException(e.message ?: e.javaClass.simpleName)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun run(cookies: Map<String, String>): BotGuardToken {
        // The in-app sign-in's cookies are cleared as soon as a pairing is stored, and "Try again" can come long
        // after; without them messages.google.com wouldn't know who this is.
        val planted = GoogleSignInCookies.read() == null
        if (planted) plantCookies(cookies)
        val view = WebView(context)
        try {
            configureAsChrome(view)
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(view, true)
            loadConfigPage(view)
            // A fresh name each time, so nothing on the page can have left an answer waiting.
            val slot = "__tbg" + Random.nextLong().toULong().toString(16)
            view.evaluate(wrapper(slot, script()))
            return botGuardAnswer(view.awaitAnswer(slot)).also { Log.i(TAG, "Bot check passed (${it.snapshot.length} characters)") }
        } finally {
            view.destroy()
            if (planted) clearCookies()
        }
    }

    /** Loads the page the check must run on. Its body is the web app's config, which the script reads. */
    private suspend fun loadConfigPage(view: WebView) {
        val loaded = CompletableDeferred<Unit>()
        view.webViewClient = object : WebViewClient() {
            override fun onPageFinished(v: WebView, url: String) {
                loaded.complete(Unit)
            }

            override fun onReceivedError(v: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) loaded.completeExceptionally(BotGuardException("Google Messages didn't load"))
            }
        }
        view.loadUrl(CONFIG_URL)
        loaded.await()
    }

    /** Waits for the script to park its answer, polling because it finishes in its own time. */
    private suspend fun WebView.awaitAnswer(slot: String): String {
        while (true) {
            evaluate("window.$slot ?? null")?.let { return it }
            delay(POLL_MS)
        }
    }

    private fun script(): String =
        runCatching { context.assets.open(SCRIPT_ASSET).use { it.readBytes().toString(Charsets.UTF_8) } }
            .getOrElse { throw BotGuardException("Transmit couldn't read its own check script") }

    /**
     * [script] fetches Google's program and runs it, so it answers with a promise, which a WebView can't wait on.
     * This parks the answer in `window.<slot>` instead, for [awaitAnswer] to pick up.
     */
    private fun wrapper(slot: String, script: String): String = buildString {
        append("(function () {\n")
        append("window.$slot = null;\n")
        append("var fail = function (e) { window.$slot = JSON.stringify({ error: String(e) }); };\n")
        append("try {\n")
        // On its own line: the script starts with a comment.
        append("var answer =\n").append(script).append("\n;\n")
        append("Promise.resolve(answer).then(function (v) {\n")
        append("if (v && typeof v.botguard_token === 'string') window.$slot = v.botguard_token;\n")
        append("else fail('the check gave nothing back');\n")
        append("}, fail);\n")
        append("} catch (e) { fail(e); }\n")
        append("})();")
    }

    /** The value of a JavaScript expression as a string, or null where it was null or undefined. */
    private suspend fun WebView.evaluate(js: String): String? = suspendCancellableCoroutine { cont ->
        evaluateJavascript(js) { result ->
            cont.resume(runCatching { (Json.parseToJsonElement(result ?: "null") as? JsonPrimitive)?.contentOrNull }.getOrNull())
        }
    }

    private fun plantCookies(cookies: Map<String, String>) {
        val manager = CookieManager.getInstance()
        manager.setAcceptCookie(true)
        for ((name, value) in cookies) {
            // OSID is messages.google.com's own; the rest belong to the Google account across its sites.
            val domain = if (name in MESSAGES_COOKIES) "messages.google.com" else ".google.com"
            manager.setCookie(GoogleSignInCookies.MESSAGES_SITE, "$name=$value; Domain=$domain; Path=/; Secure")
        }
        manager.flush()
    }

    private fun clearCookies() {
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
    }

    private companion object {
        const val TAG = "BotGuard"
        const val SCRIPT_ASSET = "botguard.js"

        /** Plain text, so the page is only the config the script reads; no part of the web app runs. */
        const val CONFIG_URL = "https://messages.google.com/web/config"

        /** Google's own script gives up at 25s; this leaves it room to, and covers a page that never loads. */
        const val TIMEOUT_MS = 60_000L
        const val POLL_MS = 250L

        val MESSAGES_COOKIES = setOf("OSID", "__Secure-OSID")
    }
}
