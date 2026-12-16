package app.transmit.ai

import app.transmit.data.Language
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import kotlin.math.ceil

/**
 * Reads text aloud with OpenRouter's text-to-speech API (`POST /audio/speech`, OpenAI-compatible), in Google's Gemini
 * 3.8 Flash Lite TTS. One voice speaks every language Transmit offers; the language is named in the delivery
 * instructions so a short text isn't read in the wrong one.
 *
 * Its only zero-data-retention host is Google's Vertex AI with Safety Retention (Google may keep text its classifiers
 * flag, for up to 90 days, for abuse monitoring). For the free plan and subscriptions, the Transmit Customers workspace's
 * guardrail must allow this model and Safety Retention for Google models; until it does, calls fail and the phone's
 * voice reads instead.
 */
class OpenRouterSpeech(private val http: OkHttpClient, baseUrl: String = AiService.OPENROUTER_URL) {
    private val base = baseUrl.trimEnd('/')

    /** A WAV clip, and OpenRouter's id for the call, to look up what it cost. */
    class Clip(val wav: ByteArray, val generationId: String?)

    /** What a call cost, as OpenRouter's generation record has it. */
    data class Charge(val costUsd: Double, val inputTokens: Long, val outputTokens: Long)

    /** Blocking: call it off the main thread. */
    fun synthesize(key: String, text: String, lang: Language): Clip {
        val body = buildJsonObject {
            put("model", MODEL)
            put("input", text)
            put("voice", VOICE)
            put("instructions", instructions(lang))
            // Gemini voices come as PCM or WAV only; WAV plays as a file.
            put("response_format", "wav")
            // Only hosts that keep no prompts (with Safety Retention where the account allows it).
            putJsonObject("provider") { put("zdr", true) }
        }
        val request = Request.Builder()
            .url("$base/audio/speech")
            .header("Authorization", "Bearer $key")
            .header("X-Title", "Transmit")
            .post(body.toString().toRequestBody(JSON_MEDIA))
            .build()
        val response = try {
            http.newCall(request).execute()
        } catch (e: IOException) {
            throw AiException("Network error talking to OpenRouter.", AiException.Kind.NETWORK, e)
        }
        response.use { r ->
            if (!r.isSuccessful) throw httpError(r.code, r.body?.string().orEmpty(), "OpenRouter")
            val type = r.header("Content-Type").orEmpty()
            val bytes = try {
                r.body?.bytes() ?: ByteArray(0)
            } catch (e: IOException) {
                throw AiException("Network error talking to OpenRouter.", AiException.Kind.NETWORK, e)
            }
            if (!type.startsWith("audio/") || !Wav.isWav(bytes)) {
                throw AiException("OpenRouter returned no audio.", AiException.Kind.OTHER)
            }
            return Clip(bytes, r.header("X-Generation-Id"))
        }
    }

    /** The generation's cost; null until OpenRouter has the record (it can take a moment), or when the lookup fails. */
    fun charge(key: String, generationId: String): Charge? {
        val url = "$base/generation".toHttpUrl().newBuilder().addQueryParameter("id", generationId).build()
        val request = Request.Builder().url(url).header("Authorization", "Bearer $key").get().build()
        return try {
            http.newCall(request).execute().use { r ->
                if (!r.isSuccessful) return null
                val data = Json.parseToJsonElement(r.body?.string().orEmpty()).obj()?.get("data").obj() ?: return null
                val cost = data["total_cost"].num() ?: return null
                Charge(
                    costUsd = cost,
                    inputTokens = (data["native_tokens_prompt"] ?: data["tokens_prompt"]).long() ?: 0,
                    outputTokens = (data["native_tokens_completion"] ?: data["tokens_completion"]).long() ?: 0,
                )
            }
        } catch (e: Exception) {
            null
        }
    }

    companion object {
        const val MODEL = "google/gemini-3.8-flash-lite-tts"
        const val VOICE = "Kore"

        /** How to read it: in [lang], at a pace a learner can follow. */
        fun instructions(lang: Language): String {
            val language = if (lang.code.startsWith("zh")) "Mandarin Chinese" else lang.name
            return "Read this text message aloud in $language, naturally and clearly, at a relaxed pace."
        }

        // OpenRouter's listed prices, for an estimate when the generation record can't be had.
        private const val USD_PER_INPUT_TOKEN = 0.0000005
        private const val USD_PER_AUDIO_TOKEN = 0.000006
        /** Gemini counts 32 tokens for each second of audio (an overestimate if output is counted at 25). */
        private const val AUDIO_TOKENS_PER_SECOND = 32

        /** An estimate of a clip's cost from its text and length: about four characters to a token. */
        fun estimate(text: String, wav: ByteArray): Charge {
            val input = ceil(text.length / 4.0).toLong()
            val output = ceil(Wav.seconds(wav) * AUDIO_TOKENS_PER_SECOND).toLong()
            return Charge(input * USD_PER_INPUT_TOKEN + output * USD_PER_AUDIO_TOKEN, input, output)
        }
    }
}

/** Just enough of the WAV format to check a clip and time it. */
internal object Wav {
    fun isWav(b: ByteArray) = b.size > 44 && String(b, 0, 4, Charsets.US_ASCII) == "RIFF" && String(b, 8, 4, Charsets.US_ASCII) == "WAVE"

    /** The clip's length, from its byte rate (fmt chunk) and the size of its data. */
    fun seconds(b: ByteArray): Double {
        if (!isWav(b)) return 0.0
        var at = 12
        var byteRate = 0L
        while (at + 8 <= b.size) {
            val id = String(b, at, 4, Charsets.US_ASCII)
            val size = le32(b, at + 4)
            val available = (b.size - at - 8).toLong()
            if (id == "fmt " && available >= 12) byteRate = le32(b, at + 16)
            if (id == "data") {
                // Streamed WAVs can leave the size unset (0 or 0xFFFFFFFF): count what's there.
                val bytes = if (size <= 0 || size > available) available else size
                return if (byteRate > 0) bytes.toDouble() / byteRate else 0.0
            }
            if (size > available) break
            // Chunks are padded to an even size.
            at += 8 + size.toInt() + (size.toInt() and 1)
        }
        return 0.0
    }

    private fun le32(b: ByteArray, at: Int): Long =
        (b[at].toLong() and 0xFF) or ((b[at + 1].toLong() and 0xFF) shl 8) or
            ((b[at + 2].toLong() and 0xFF) shl 16) or ((b[at + 3].toLong() and 0xFF) shl 24)
}
