package app.transmit.speech

import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import app.transmit.Workspace
import app.transmit.access.ManagedAi
import app.transmit.access.forAccess
import app.transmit.ai.AiException
import app.transmit.ai.AiGate
import app.transmit.ai.OpenRouterSpeech
import app.transmit.ai.ProviderType
import app.transmit.ai.Purpose
import app.transmit.data.db.UsageEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * Reads messages aloud, one at a time. When the user's AI runs through OpenRouter (the free plan, a subscription, or their own
 * OpenRouter key), it's an AI voice ([OpenRouterSpeech]), and each clip is kept so playing it again is free. Otherwise,
 * or when the AI voice fails, it's the phone's own text-to-speech voice.
 *
 * Runs on [scope], a main-thread scope; [release] when done with it.
 */
class ReadAloud(
    private val c: Workspace,
    private val scope: CoroutineScope,
    private val onProblem: (String) -> Unit,
) {
    enum class Phase { LOADING, PLAYING }

    /** The message being read; [token] tells one tap's reading from the next. */
    data class Now(val key: String, val phase: Phase, val token: Long)

    private val _now = MutableStateFlow<Now?>(null)
    val now: StateFlow<Now?> = _now.asStateFlow()

    private val speech by lazy { OpenRouterSpeech(c.ai.http) }
    private val audio = c.context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener { change ->
            if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) stop()
        }
        .build()

    private var tokens = 0L
    private var job: Job? = null
    private var player: MediaPlayer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady: CompletableDeferred<Boolean>? = null

    /** Reads [spoken] for the message [key], or stops if that message is the one being read. */
    fun toggle(key: String, spoken: Spoken, threadId: Long) {
        if (_now.value?.key == key) {
            stop()
            return
        }
        stop()
        val token = ++tokens
        _now.value = Now(key, Phase.LOADING, token)
        job = scope.launch {
            val clip = aiClip(spoken, threadId)
            if (clip != null) playClip(token, clip, spoken) else speakOnPhone(token, spoken)
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
        tts?.stop()
        if (_now.value != null) {
            _now.value = null
            audio.abandonAudioFocusRequest(focus)
        }
    }

    fun release() {
        stop()
        tts?.shutdown()
        tts = null
        ttsReady = null
    }

    /** A reading ended (done, failed or stopped): clears it, unless a newer tap has taken over. */
    private fun finish(token: Long) {
        val cur = _now.value ?: return
        if (cur.token == token && _now.compareAndSet(cur, null)) audio.abandonAudioFocusRequest(focus)
    }

    private fun playing(token: Long): Boolean {
        val cur = _now.value ?: return false
        return cur.token == token && _now.compareAndSet(cur, cur.copy(phase = Phase.PLAYING))
    }

    private fun focused() = audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED

    // ---- AI voice ---------------------------------------------------------------------------------

    private sealed interface Voice {
        /** OpenRouter's voice, with the user's [key]; [managed] for the free plan's or a subscription's. */
        data class Ai(val key: String, val managed: Boolean) : Voice
        data object Phone : Voice
    }

    /** The AI voice when the user's AI is OpenRouter and may be used now; otherwise the phone's. */
    private suspend fun voice(threadId: Long): Voice {
        val mode = c.access.ready()
        if (!mode.canUseAi) return Voice.Phone
        val s = c.settings.current().forAccess(mode)
        // Never a prompt for this: past a budget or the allowance, it's the phone's voice.
        if (AiGate.check(mode, false, { c.access.allowanceUsedUp() }, { c.budget.status(threadId, s) }) != null) return Voice.Phone
        val ai = c.ai
        return when {
            mode.isManaged -> c.access.managedKey()?.takeIf { ai.managedReachesOpenRouter(it) }?.let { Voice.Ai(it, managed = true) }
            s.provider == ProviderType.OPENROUTER -> ai.apiKey(ProviderType.OPENROUTER)?.takeIf { it.isNotBlank() }?.let { Voice.Ai(it, managed = false) }
            else -> null
        } ?: Voice.Phone
    }

    /** The AI voice's clip of [spoken], from the cache or made now; null for the phone's voice. */
    private suspend fun aiClip(spoken: Spoken, threadId: Long): File? {
        val voice = runCatching { voice(threadId) }.getOrElse { if (it is CancellationException) throw it else Voice.Phone }
        if (voice !is Voice.Ai) return null
        val text = spoken.text
        val file = File(cacheDir(), "${digest(OpenRouterSpeech.instructions(spoken.lang), text)}.wav")
        if (file.isFile) {
            file.setLastModified(System.currentTimeMillis())
            return file
        }
        val at = System.currentTimeMillis()
        // On the app's scope: a reading stopped while its clip is on the way still keeps the clip, and its cost.
        val made = c.scope.async {
            val clip = speech.synthesize(voice.key, text, spoken.lang)
            launch { record(voice, clip, text, threadId, at) }
            keep(file, clip.wav)
        }
        return try {
            made.await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: AiException) {
            Log.w(TAG, "The AI voice failed (${e.kind}, HTTP ${e.httpStatus}); using the phone's voice")
            if (voice.managed) runCatching { c.access.onManagedError(e, voice.key) }
            null
        } catch (e: Exception) {
            Log.w(TAG, "The AI voice failed (${e.javaClass.simpleName}); using the phone's voice")
            null
        }
    }

    /** Writes the clip to [file]; null if it can't. */
    private fun keep(file: File, audio: ByteArray): File? = try {
        val part = File(file.parentFile, "${file.name}.part")
        part.writeBytes(audio)
        if (!part.renameTo(file)) throw IOException("rename failed")
        prune(file.parentFile!!)
        file
    } catch (e: IOException) {
        Log.w(TAG, "Couldn't keep the clip: ${e.message}")
        null
    }

    private fun playClip(token: Long, file: File, spoken: Spoken) {
        if (!focused()) return finish(token)
        val p = MediaPlayer()
        player = p
        p.setAudioAttributes(attributes)
        p.setOnPreparedListener { if (player === it && playing(token)) it.start() }
        p.setOnCompletionListener {
            if (player === it) player = null
            it.release()
            finish(token)
        }
        p.setOnErrorListener { mp, what, extra ->
            Log.w(TAG, "Couldn't play the clip ($what, $extra); using the phone's voice")
            if (player === mp) player = null
            mp.release()
            file.delete()
            if (_now.value?.token == token) scope.launch { speakOnPhone(token, spoken) }
            true
        }
        try {
            p.setDataSource(file.path)
            p.prepareAsync()
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't open the clip: ${e.message}")
            player = null
            p.release()
            file.delete()
            scope.launch { speakOnPhone(token, spoken) }
        }
    }

    private suspend fun record(voice: Voice.Ai, clip: OpenRouterSpeech.Clip, text: String, threadId: Long, at: Long) {
        // OpenRouter has the generation's cost a moment after the audio.
        var charge: OpenRouterSpeech.Charge? = null
        val id = clip.generationId
        if (id != null) {
            for (wait in longArrayOf(1_500, 3_000, 6_000)) {
                delay(wait)
                charge = speech.charge(voice.key, id)
                if (charge != null) break
            }
        }
        val ch = charge ?: OpenRouterSpeech.estimate(text, clip.wav)
        c.dao.insertUsage(
            UsageEntity(
                threadId = threadId, at = at,
                // Managed spending counts against the allowance, never against the user's own budgets.
                provider = if (voice.managed) ManagedAi.LEDGER_PROVIDER else ProviderType.OPENROUTER.name,
                model = OpenRouterSpeech.MODEL, purpose = Purpose.SPEAK.name,
                inputTokens = ch.inputTokens, outputTokens = ch.outputTokens, costUsd = ch.costUsd,
            ),
        )
        if (voice.managed) c.access.afterManagedCall()
    }

    private fun cacheDir() = File(c.context.cacheDir, "speech").apply { mkdirs() }

    /** Keeps the newest clips, up to [CACHE_BYTES], and none older than [CACHE_AGE_MS]. */
    private fun prune(dir: File) {
        val now = System.currentTimeMillis()
        var total = 0L
        dir.listFiles().orEmpty().sortedByDescending { it.lastModified() }.forEach { f ->
            total += f.length()
            if (total > CACHE_BYTES || now - f.lastModified() > CACHE_AGE_MS) f.delete()
        }
    }

    private fun digest(instructions: String, text: String): String {
        val bytes = MessageDigest.getInstance("SHA-256")
            .digest("${OpenRouterSpeech.MODEL}\n${OpenRouterSpeech.VOICE}\n$instructions\n$text".toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }
    }

    // ---- The phone's voice ------------------------------------------------------------------------

    private suspend fun speakOnPhone(token: Long, spoken: Spoken) {
        val engine = phoneVoice()
        if (_now.value?.token != token) return
        if (engine == null) {
            finish(token)
            onProblem("This phone has no text-to-speech voice")
            return
        }
        val result = engine.setLanguage(SpeechText.locale(spoken.lang))
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            finish(token)
            onProblem("This phone has no ${spoken.lang.name} voice. You can add one in Android's text-to-speech settings.")
            return
        }
        if (!focused()) return finish(token)
        if (!playing(token)) return
        if (engine.speak(spoken.text, TextToSpeech.QUEUE_FLUSH, null, token.toString()) != TextToSpeech.SUCCESS) finish(token)
    }

    /** The phone's text-to-speech engine, started on first use; null if it can't start. */
    private suspend fun phoneVoice(): TextToSpeech? {
        tts?.let { engine -> return engine.takeIf { ttsReady?.await() == true } }
        val ready = CompletableDeferred<Boolean>()
        val engine = TextToSpeech(c.context) { status -> ready.complete(status == TextToSpeech.SUCCESS) }
        engine.setAudioAttributes(attributes)
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String) = Unit
            override fun onDone(utteranceId: String) { utteranceId.toLongOrNull()?.let(::finish) }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String) { utteranceId.toLongOrNull()?.let(::finish) }
            override fun onError(utteranceId: String, errorCode: Int) { utteranceId.toLongOrNull()?.let(::finish) }
            override fun onStop(utteranceId: String, interrupted: Boolean) { utteranceId.toLongOrNull()?.let(::finish) }
        })
        tts = engine
        ttsReady = ready
        if (withTimeoutOrNull(TTS_START_MS) { ready.await() } == true) return engine
        // Next time, try again from the start.
        engine.shutdown()
        if (tts === engine) {
            tts = null
            ttsReady = null
        }
        return null
    }

    private companion object {
        const val TAG = "ReadAloud"
        const val CACHE_BYTES = 20L * 1024 * 1024
        const val CACHE_AGE_MS = 30L * 24 * 60 * 60_000
        const val TTS_START_MS = 5_000L
    }
}
