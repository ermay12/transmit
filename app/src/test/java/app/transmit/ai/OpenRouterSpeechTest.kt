package app.transmit.ai

import app.transmit.data.Languages
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class OpenRouterSpeechTest {
    private lateinit var server: MockWebServer
    private lateinit var speech: OpenRouterSpeech

    @Before fun setUp() {
        server = MockWebServer().apply { start() }
        speech = OpenRouterSpeech(OkHttpClient(), server.url("/api/v1").toString())
    }

    @After fun tearDown() { server.shutdown() }

    /** A 24 kHz, 16-bit mono WAV of [seconds] of silence, as Gemini voices send. */
    private fun wav(seconds: Double, dataSize: Int? = null): ByteArray {
        val rate = 24_000
        val bytes = (seconds * rate * 2).toInt()
        return ByteBuffer.allocate(44 + bytes).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + bytes); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(1); putInt(rate); putInt(rate * 2); putShort(2); putShort(16)
            put("data".toByteArray()); putInt(dataSize ?: bytes)
        }.array()
    }

    @Test
    fun asksForAWavInTheGeminiVoiceNamingTheLanguage() {
        val audio = wav(1.5)
        server.enqueue(MockResponse().setHeader("Content-Type", "audio/wav").setHeader("X-Generation-Id", "gen-tts-1").setBody(Buffer().write(audio)))

        val clip = speech.synthesize("sk-or-test", "¿Vienes esta noche?", Languages.get("es"))

        assertArrayEquals(audio, clip.wav)
        assertEquals("gen-tts-1", clip.generationId)
        val req = server.takeRequest()
        assertEquals("/api/v1/audio/speech", req.path)
        assertEquals("Bearer sk-or-test", req.getHeader("Authorization"))
        val body = Json.parseToJsonElement(req.body.readUtf8()).jsonObject
        assertEquals(OpenRouterSpeech.MODEL, body["model"]!!.jsonPrimitive.content)
        assertEquals("¿Vienes esta noche?", body["input"]!!.jsonPrimitive.content)
        assertEquals(OpenRouterSpeech.VOICE, body["voice"]!!.jsonPrimitive.content)
        assertEquals("Read this text message aloud in Spanish, naturally and clearly, at a relaxed pace.", body["instructions"]!!.jsonPrimitive.content)
        assertEquals("wav", body["response_format"]!!.jsonPrimitive.content)
        assertEquals(true, body["provider"]!!.jsonObject["zdr"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun chineseIsReadInMandarinWhicheverCharacters() {
        for (code in listOf("zh-Hans", "zh-Hant")) {
            assertEquals(
                "Read this text message aloud in Mandarin Chinese, naturally and clearly, at a relaxed pace.",
                OpenRouterSpeech.instructions(Languages.get(code)),
            )
        }
    }

    @Test
    fun errorsKeepOpenRouterKinds() {
        server.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":{"message":"Key limit exceeded","code":403}}"""))
        try {
            speech.synthesize("sk-or-test", "Hi", Languages.get("en"))
            fail("expected an error")
        } catch (e: AiException) {
            assertEquals(AiException.Kind.KEY_LIMIT, e.kind)
            assertEquals(403, e.httpStatus)
        }
        // A guardrail or data policy that rules the model out: an error, so the phone's voice reads instead.
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":{"message":"No endpoints found matching your data policy"}}"""))
        try {
            speech.synthesize("sk-or-test", "Hi", Languages.get("en"))
            fail("expected an error")
        } catch (e: AiException) {
            assertEquals(AiException.Kind.BAD_REQUEST, e.kind)
        }
        // A reply that isn't audio is an error too, never something to play.
        server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody("""{"url":"https://example.com/a.wav"}"""))
        try {
            speech.synthesize("sk-or-test", "Hi", Languages.get("en"))
            fail("expected an error")
        } catch (e: AiException) {
            assertEquals(AiException.Kind.OTHER, e.kind)
        }
    }

    @Test
    fun theChargeComesFromTheGenerationRecord() {
        server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(
            """{"data":{"id":"gen-tts-1","total_cost":0.00093,"tokens_prompt":7,"tokens_completion":150,"native_tokens_prompt":6,"native_tokens_completion":154}}""",
        ))
        assertEquals(OpenRouterSpeech.Charge(0.00093, 6, 154), speech.charge("sk-or-test", "gen-tts-1"))
        assertEquals("/api/v1/generation?id=gen-tts-1", server.takeRequest().path)
        // Not there yet.
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":{"message":"Generation not found"}}"""))
        assertNull(speech.charge("sk-or-test", "gen-tts-2"))
    }

    @Test
    fun theEstimateCountsTheClipsSeconds() {
        assertEquals(2.0, Wav.seconds(wav(2.0)), 0.001)
        // A streamed WAV with no data size set.
        assertEquals(2.0, Wav.seconds(wav(2.0, dataSize = -1)), 0.001)
        assertEquals(0.0, Wav.seconds("not audio".toByteArray()), 0.0)
        val e = OpenRouterSpeech.estimate("x".repeat(40), wav(5.0))
        assertEquals(10L, e.inputTokens)
        assertEquals(160L, e.outputTokens)
        assertEquals(10 * 0.0000005 + 160 * 0.000006, e.costUsd, 1e-12)
    }
}
