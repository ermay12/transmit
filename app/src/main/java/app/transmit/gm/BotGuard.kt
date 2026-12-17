package app.transmit.gm

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Google's bot check (BotGuard) for Google-account sign-in. Since 2026-12-11 Google asks some accounts for it, and
 * refuses SignInGaia without it. The token can only be minted by running Google's own obfuscated program on a page of
 * messages.google.com, so this is implemented with a WebView outside the Google Messages layer
 * (app.transmit.ui.pairing.WebViewBotGuard); [GmClient] only knows this interface.
 */
interface BotGuard {
    /**
     * Mints a token for the account signed in with [cookies]. Throws [BotGuardException] if Google's check couldn't
     * be run; a token that Google then refuses comes back as an ordinary [GmHttpException].
     */
    suspend fun mint(cookies: Map<String, String>): BotGuardToken
}

/**
 * A minted bot-check token. [headers] are the user agent and client hints of the browser that minted it: Google ties
 * the token to them, so the sign-in request has to send the same ones.
 */
class BotGuardToken(val snapshot: String, val salt: String, val headers: Map<String, String>)

/** Google's bot check couldn't be run (the page didn't load, Google's program failed, it timed out). */
class BotGuardException(message: String) : GmException("Security check failed: $message")

/**
 * Reads what the check script answered: the token and the client hints of the browser that made it, or the reason it
 * couldn't be made. Throws [BotGuardException] for both kinds of failure, since neither gives a usable token.
 */
internal fun botGuardAnswer(raw: String): BotGuardToken {
    val result = runCatching { Json.parseToJsonElement(raw) as JsonObject }.getOrElse {
        throw BotGuardException("the check gave an answer Transmit couldn't read")
    }
    fun field(name: String) = (result[name] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }
    field("error")?.let { throw BotGuardException(it) }
    val snapshot = field("token") ?: throw BotGuardException("the check gave no token")
    val salt = field("salt") ?: throw BotGuardException("the check gave no salt")
    // Google ties the token to the browser that made it, so the sign-in has to repeat these.
    val headers = buildMap {
        field("user_agent")?.let { put("user-agent", it) }
        field("sec_ch_ua")?.let { put("sec-ch-ua", it) }
        field("sec_ch_ua_mobile")?.let { put("sec-ch-ua-mobile", it) }
        field("sec_ch_ua_platform")?.let { put("sec-ch-ua-platform", it) }
    }
    return BotGuardToken(snapshot = snapshot, salt = salt, headers = headers)
}
