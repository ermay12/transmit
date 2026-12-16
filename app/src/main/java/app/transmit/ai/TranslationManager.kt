package app.transmit.ai

import app.transmit.access.AccessManager
import app.transmit.access.forAccess
import app.transmit.data.AppSettings
import app.transmit.data.Language
import app.transmit.data.ScriptDisplay
import app.transmit.data.Scripts
import app.transmit.data.SettingsRepository
import app.transmit.data.db.TranslationEntity
import app.transmit.data.db.TranslationOrigin
import app.transmit.data.db.TransmitDao
import app.transmit.smart.Otp
import app.transmit.messaging.Message
import app.transmit.messaging.Inbox
import app.transmit.messaging.Reactions
import app.transmit.ai.TranslationScheduler.Tier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap

/**
 * Decides what to translate, batches requests, dedupes in-flight work and stores the results. Automatic work goes
 * through one [TranslationScheduler]: the open chat's messages on screen first, then notifications' messages, then the
 * inbox's previews on screen, then anything else (the demo's chats).
 */
class TranslationManager(
    private val dao: TransmitDao,
    private val tutor: Tutor,
    private val policy: ChatPolicy,
    private val repo: Inbox,
    private val settings: SettingsRepository,
    private val access: AccessManager,
    /** Where the scheduler's workers run: work that has started finishes even when the screen that asked has gone. */
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    sealed interface Event {
        val threadId: Long
        data class BudgetReached(override val threadId: Long, val block: AiBlock) : Event
        data class Failed(override val threadId: Long, val error: AiException) : Event
    }

    /** The settings AI calls run with: the managed ones on the free plan and subscriptions. */
    private suspend fun aiSettings(): AppSettings = settings.current().forAccess(access.current())

    /** Whether any AI can run now; without it, automatic work leaves messages in their original language. */
    private suspend fun aiAvailable() = access.current().canUseAi

    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    private val _pending = MutableStateFlow<Set<String>>(emptySet())
    /** Message keys currently being translated (for shimmer placeholders). */
    val pending: StateFlow<Set<String>> = _pending
    private val _failed = MutableStateFlow<Set<String>>(emptySet())
    /** Message keys whose last translation attempt failed or came back empty, so the UI stops waiting for them. */
    val failed: StateFlow<Set<String>> = _failed
    private val _romanFailed = MutableStateFlow<Set<String>>(emptySet())
    /** Message keys whose last romanization attempt failed, so the UI shows the characters instead of waiting. */
    val romanFailed: StateFlow<Set<String>> = _romanFailed
    /** The user's own pinyin or romaji being written in characters, and what the AI already had. */
    data class Conversions(
        val running: Set<String> = emptySet(),
        /** Message keys the AI wrote in characters this run, or left as they were: not pinyin or romaji after all. */
        val tried: Set<String> = emptySet(),
    )
    private val _conversions = MutableStateFlow(Conversions())
    val conversions: StateFlow<Conversions> = _conversions
    private val _events = MutableSharedFlow<Event>(extraBufferCapacity = 16)
    /** Problems hit by automatic translation, surfaced as unobtrusive banners. */
    val events: SharedFlow<Event> = _events

    fun isTranslatable(m: Message): Boolean = translatable(m)

    /**
     * Automatic translation skips verification codes: they're needed at once rather than after a round trip,
     * and they shouldn't reach the AI provider. A tap still translates one.
     */
    fun isAutoTranslatable(m: Message): Boolean = autoTranslatable(m)

    /**
     * Whether a translation of [m] is still on its way, so a notification may wait for it. False once it failed or
     * when no AI is set up, and for a sent message without [AppSettings.translateOutgoing]: a message is never hidden
     * for a translation that won't come.
     */
    fun expectsAutoTranslation(m: Message, s: AppSettings): Boolean =
        isAutoTranslatable(m) && (!m.outgoing || s.translateOutgoing) && m.key !in _failed.value && access.access.value?.canUseAi == true

    /**
     * The messages automatic translation covers in an open chat: the auto-translatable ones on screen and near it
     * ([inView]), sent ones only with [AppSettings.translateOutgoing], most important first.
     */
    fun autoCandidates(messages: List<Message>, s: AppSettings, onScreen: List<String>?): List<Message> = candidatesInView(messages, s, onScreen)

    private val scheduler = TranslationScheduler<Work>(scope) { batch -> runBatch(batch) }

    /** What the scheduler runs. Each kind batches with its own kind, in one chat and language. */
    private sealed interface Work {
        val threadId: Long
        val key: String
        val lang: Language

        /**
         * [message] as the screen has it, or null to read it here; [context], the chat's messages around it, or null
         * to read the ones before it from what's already on the device.
         */
        class Translate(
            override val threadId: Long, override val key: String, override val lang: Language, val message: Message?, val context: List<Message>?,
        ) : Work

        data class Romanize(override val threadId: Long, override val key: String, override val lang: Language) : Work

        data class Characters(override val threadId: Long, override val key: String, override val lang: Language) : Work
    }

    private fun task(w: Work): TranslationScheduler.Task<Work> = when (w) {
        is Work.Translate -> TranslationScheduler.Task("${w.key}|${w.lang.code}", "t|${w.threadId}|${w.lang.code}", TRANSLATE_BATCH, w)
        is Work.Romanize -> TranslationScheduler.Task("${w.key}|${w.lang.code}|r", "r|${w.threadId}|${w.lang.code}", ROMANIZE_BATCH, w)
        is Work.Characters -> TranslationScheduler.Task("${w.key}|${w.lang.code}|c", "c|${w.threadId}|${w.lang.code}", ROMANIZE_BATCH, w)
    }

    private suspend fun runBatch(batch: List<Work>) {
        val first = batch.first()
        try {
            when (first) {
                is Work.Translate -> translateBatch(first.threadId, first.lang, batch.filterIsInstance<Work.Translate>())
                is Work.Romanize -> romanize(first.threadId, batch.map { it.key }, first.lang, auto = true)
                is Work.Characters -> toCharacters(first.threadId, batch.map { it.key }, first.lang, auto = true)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("Translations", "Automatic translation failed", e)
        }
    }

    /** [items], all in [threadId], translated into [lang] as one request, then romanized where that's automatic. */
    private suspend fun translateBatch(threadId: Long, lang: Language, items: List<Work.Translate>) {
        val s = aiSettings()
        val eff = policy.effective(threadId, s)
        // The chat's switch or language changed while this waited.
        if (!eff.autoTranslate || eff.target.code != lang.code) return
        val messages = items.mapNotNull { it.message ?: repo.message(it.key) }
            .filter { isAutoTranslatable(it) && (!it.outgoing || s.translateOutgoing) }
        if (messages.isEmpty()) return
        // Only what's on the device already: a preview or a notification mustn't make the phone fetch the thread.
        val context = items.firstNotNullOfOrNull { it.context }
            ?: (repo.messages(threadId, s.contextMessages + 2, beforeMs = messages.minOf { it.date }) + messages)
        translate(threadId, messages, context, lang, s, auto = true)
        // Before a notification is updated, which shows the romanization when that's all the user reads.
        if (s.romanizesAutomatically(lang)) romanize(threadId, messages.map { it.key }, lang, auto = true)
    }

    /** The latest call for each source: one still working out its tasks when a newer one came leaves them be. */
    private val generations = HashMap<String, Long>()
    /** Sources whose next tasks include ones that failed before. */
    private val retries = HashSet<String>()

    private fun nextGeneration(source: String): Long = synchronized(generations) {
        ((generations[source] ?: 0L) + 1).also { generations[source] = it }
    }

    /**
     * Hands [source]'s [work] to the scheduler, unless a later call for it came in meanwhile. Work whose last try
     * failed (its flag) waits for a call that asked to retry, so scrolling alone doesn't ask again and again.
     */
    private fun submit(source: String, gen: Long, tier: Tier, work: List<Pair<Work, Boolean>>) {
        synchronized(generations) {
            if (generations[source] != gen) return
            val retry = retries.remove(source)
            scheduler.set(source, tier, work.filter { (_, failedBefore) -> retry || !failedBefore }.map { task(it.first) })
        }
    }

    /**
     * The open chat [threadId]: translates the messages on screen, newest first, then those either side ([inView]),
     * as [messages] (the chat's list) has them. [onScreen] is the keys of the bubbles on screen, newest first: null
     * until the list has been laid out, empty once the chat isn't showing. Each call replaces the last, so what
     * scrolled far away and hasn't started is dropped. In the same range, the user's own pinyin or romaji is written
     * in characters where the chat shows them, and translations get their romanization where that's automatic.
     * [retryFailed] asks again for messages whose last try failed (a reload, a settings change); scrolling doesn't.
     */
    suspend fun autoTranslate(threadId: Long, messages: List<Message>, onScreen: List<String>?, retryFailed: Boolean = true) {
        val source = chatSource(threadId)
        val gen = nextGeneration(source)
        if (retryFailed) synchronized(generations) { retries += source }
        val s = aiSettings()
        val eff = policy.effective(threadId, s)
        if (!eff.autoTranslate || !aiAvailable()) return submit(source, gen, Tier.CHAT, emptyList())
        val lang = eff.target
        val view = inView(messages, onScreen)
        val candidates = view.filter { autoTranslatable(it) && (!it.outgoing || s.translateOutgoing) }.mapTo(HashSet()) { it.key }
        val r = lang.romanization
        // The user's own pinyin or romaji, where the chat shows characters.
        val own = if (r == null || s.scriptDisplay(lang) == ScriptDisplay.ROMANIZED) emptySet()
        else view.filter { it.outgoing && translatable(it) }.mapTo(HashSet()) { it.key }
        if (candidates.isEmpty() && own.isEmpty()) return submit(source, gen, Tier.CHAT, emptyList())
        val stored = dao.translations((candidates + own).toList(), lang.code).associateBy { it.msgKey }
        val roman = s.romanizesAutomatically(lang)
        val failed = _failed.value
        val romanFailed = _romanFailed.value
        val tried = _conversions.value.tried
        val work = ArrayList<Pair<Work, Boolean>>()
        for (m in view) {
            val t = stored[m.key]
            if (m.key in candidates) {
                if (t == null) {
                    work += Work.Translate(threadId, m.key, lang, m, messages) to (m.key in failed)
                } else if (roman && t.romanized == null && t.origin != TranslationOrigin.SAME && t.text.isNotBlank()) {
                    // Also covers translations made before their romanization was shown.
                    work += Work.Romanize(threadId, m.key, lang) to (m.key in romanFailed)
                }
            }
            if (r != null && m.key in own && t?.origin == TranslationOrigin.SELF && m.key !in tried && Scripts.isRomanized(t.text, r)) {
                work += Work.Characters(threadId, m.key, lang) to false
            }
        }
        submit(source, gen, Tier.CHAT, work)
    }

    /** The chat [threadId] has gone: what it asked for and hasn't started is dropped. */
    fun leaveChat(threadId: Long) {
        val source = chatSource(threadId)
        nextGeneration(source)
        scheduler.clear(source)
    }

    /** One inbox row's preview: [key] is the message it shows (for a reaction, the message reacted to). */
    data class Preview(val threadId: Long, val key: String)

    /**
     * The inbox's [previews] on screen, top first, translated in that order as opening each chat would translate
     * them (sent ones only with [AppSettings.translateOutgoing]), so the inbox reads in the language being practiced
     * before any chat is opened. Each call replaces the last: an empty list once the inbox isn't showing. A message
     * not on the device yet is skipped; right after pairing, the phone sends it a moment after the conversation, and
     * the inbox asks again when it comes. One whose translation failed isn't asked for again from here.
     */
    suspend fun translateInbox(previews: List<Preview>) {
        val gen = nextGeneration(INBOX)
        if (previews.isEmpty() || !aiAvailable()) return submit(INBOX, gen, Tier.INBOX, emptyList())
        val s = aiSettings()
        val failed = _failed.value
        val work = previews.distinctBy { it.key }.mapNotNull { p ->
            val eff = policy.effective(p.threadId, s)
            if (!eff.autoTranslate) return@mapNotNull null
            val m = repo.message(p.key) ?: return@mapNotNull null
            if (!isAutoTranslatable(m) || (m.outgoing && !s.translateOutgoing) || m.key in failed) return@mapNotNull null
            if (dao.translation(m.key, eff.target.code) != null) return@mapNotNull null
            Work.Translate(p.threadId, m.key, eff.target, m, null) to false
        }
        submit(INBOX, gen, Tier.INBOX, work)
    }

    /** The inbox isn't showing: its previews that haven't started are dropped. */
    fun leaveInbox() {
        nextGeneration(INBOX)
        scheduler.clear(INBOX)
    }

    /**
     * [messages] of [threadId] translated in the background, newest first, after anything on screen: the demo's
     * sample chats, which stand in for history translated as it arrived.
     */
    suspend fun translateInBackground(threadId: Long, messages: List<Message>) {
        val source = "background:$threadId"
        val gen = nextGeneration(source)
        val s = aiSettings()
        val eff = policy.effective(threadId, s)
        if (!eff.autoTranslate || !aiAvailable()) return submit(source, gen, Tier.OTHER, emptyList())
        val todo = messages.filter { autoTranslatable(it) && (!it.outgoing || s.translateOutgoing) }.sortedByDescending { it.date }
        val done = dao.translations(todo.map { it.key }, eff.target.code).mapTo(HashSet()) { it.msgKey }
        submit(source, gen, Tier.OTHER, todo.filter { it.key !in done }.map { Work.Translate(threadId, it.key, eff.target, it, messages) to false })
    }

    /** A message that just came in, for its notification. A tapback's notification quotes the message it reacts to, so that's the one. */
    suspend fun translateIncoming(threadId: Long, key: String) {
        val m = repo.message(key) ?: return
        val r = Reactions.parse(m.body) ?: return translateOne(threadId, m)
        translateOne(threadId, r.quoted?.let { repo.reactionTarget(threadId, m.date, r) } ?: return)
    }

    /** The message [key], which someone just reacted to: its notification quotes it. */
    suspend fun translateReactedTo(threadId: Long, key: String) {
        translateOne(threadId, repo.message(key) ?: return)
    }

    /**
     * [message] translated as opening its chat would translate it (sent ones only with
     * [AppSettings.translateOutgoing]), and romanized where that's automatic, for its notification. It goes after the
     * open chat's messages on screen and before the inbox's previews (a notification is posted once, so its
     * translation can't wait long), and this returns once it's done, or once the same message, already on its way, is.
     */
    private suspend fun translateOne(threadId: Long, message: Message) {
        val s = aiSettings()
        if (message.outgoing && !s.translateOutgoing) return
        val eff = policy.effective(threadId, s)
        if (!eff.autoTranslate || !isAutoTranslatable(message) || !aiAvailable()) return
        scheduler.await(Tier.NOTIFICATION, listOf(task(Work.Translate(threadId, message.key, eff.target, message, null))))
    }

    /** User-initiated translation. Throws [AiBlockedException] / [AiException] for the UI to handle. */
    suspend fun translateNow(message: Message, all: List<Message>, lang: Language, overrideBudget: Boolean = false, refresh: Boolean = false) {
        if (!isTranslatable(message)) return
        val s = aiSettings()
        translate(message.threadId, listOf(message), all, lang, s, auto = false, overrideBudget = overrideBudget, refresh = refresh)
        // Reported as a banner if it fails: the translation itself worked, and a retry shouldn't redo it.
        if (s.romanizesAutomatically(lang)) romanize(message.threadId, listOf(message.key), lang, auto = true, overrideBudget = overrideBudget)
    }

    /** The user's own [text] in [lang] for a message they sent, with its [romanized] form when known. */
    suspend fun storeSelf(key: String, threadId: Long, lang: Language, text: String, romanized: String? = null) {
        if (text.isBlank()) return
        val roman = romanized ?: lang.romanization?.let { Scripts.local(text.trim(), it) }
        dao.upsertTranslation(
            TranslationEntity(key, lang.code, threadId, 0, text.trim(), TranslationOrigin.SELF, null, 0.0, 0, 0, System.currentTimeMillis(), roman),
        )
    }

    /**
     * Writes the user's own [lang] texts of [keys] that are in pinyin or romaji in characters, when [lang] is shown
     * with characters. The pinyin or romaji they wrote stays as the romanization, and the message that went out tells
     * the AI which words they meant. [auto] work skips texts the AI already had and reports problems as [events];
     * otherwise they're thrown.
     */
    suspend fun toCharacters(threadId: Long, keys: Collection<String>, lang: Language, auto: Boolean, overrideBudget: Boolean = false) {
        val r = lang.romanization ?: return
        if (keys.isEmpty() || settings.current().scriptDisplay(lang) == ScriptDisplay.ROMANIZED) return
        if (auto && !aiAvailable()) return
        val tried = _conversions.value.tried
        val todo = dao.translations(keys.distinct(), lang.code).filter { t ->
            t.origin == TranslationOrigin.SELF && (!auto || t.msgKey !in tried) && Scripts.isRomanized(t.text, r) &&
                inFlight.add("${t.msgKey}|${t.lang}|c")
        }
        if (todo.isEmpty()) return
        val keysTodo = todo.map { it.msgKey }.toSet()
        _conversions.update { it.copy(running = it.running + keysTodo) }
        try {
            // Placeholders and deleted messages have no message to go by; a placeholder's replacement gets its turn.
            val sent = todo.mapNotNull { t -> repo.message(t.msgKey)?.let { t to it.body } }
            for (chunk in sent.chunked(ROMANIZE_BATCH)) {
                val ids = chunk.indices.map { (it + 1).toString() }
                val batch = tutor.toCharacters(ids.zip(chunk.map { it.first.text }), ids.zip(chunk.map { it.second }).toMap(), lang, threadId, overrideBudget)
                chunk.forEachIndexed { i, (t, _) ->
                    _conversions.update { it.copy(tried = it.tried + t.msgKey) }
                    val text = batch.texts[ids[i]]?.takeIf { Scripts.needsReading(it) } ?: return@forEachIndexed
                    dao.setCharacters(t.msgKey, t.lang, t.text, text, t.romanized ?: Scripts.local(t.text, r) ?: t.text)
                }
            }
        } catch (e: AiBlockedException) {
            if (!auto) throw e
            _events.tryEmit(Event.BudgetReached(threadId, e.block))
        } catch (e: AiException) {
            if (!auto) throw e
            _events.tryEmit(Event.Failed(threadId, e))
        } finally {
            todo.forEach { inFlight.remove("${it.msgKey}|${it.lang}|c") }
            _conversions.update { it.copy(running = it.running - keysTodo) }
        }
    }

    /**
     * Adds the romanization to the stored [lang] translations of [keys] that lack one. Text without characters to
     * read is done on the device. [auto] work reports problems as [events]; otherwise they're thrown.
     */
    suspend fun romanize(threadId: Long, keys: Collection<String>, lang: Language, auto: Boolean, overrideBudget: Boolean = false) {
        val r = lang.romanization ?: return
        if (keys.isEmpty()) return
        val rows = dao.translations(keys.distinct(), lang.code)
            .filter { it.romanized == null && it.origin != TranslationOrigin.SAME && it.text.isNotBlank() }
        val todo = rows.filter { inFlight.add("${it.msgKey}|${lang.code}|r") }
        if (todo.isEmpty()) return
        val keysTodo = todo.map { it.msgKey }.toSet()
        val done = mutableSetOf<String>()
        // Without AI only the device's own romanization runs; the rest show their characters rather than wait.
        val remoteAllowed = !auto || aiAvailable()
        try {
            val remote = mutableListOf<TranslationEntity>()
            for (t in todo) {
                val local = Scripts.local(t.text, r)
                if (local != null) {
                    dao.setRomanized(t.msgKey, lang.code, t.text, local)
                    done += t.msgKey
                } else {
                    remote += t
                }
            }
            for (chunk in remote.takeIf { remoteAllowed }.orEmpty().chunked(ROMANIZE_BATCH)) {
                val batch = tutor.romanize(chunk.mapIndexed { i, t -> (i + 1).toString() to t.text }, lang, threadId, overrideBudget)
                chunk.forEachIndexed { i, t ->
                    val text = batch.texts[(i + 1).toString()] ?: return@forEachIndexed
                    dao.setRomanized(t.msgKey, lang.code, t.text, text)
                    done += t.msgKey
                }
            }
        } catch (e: AiBlockedException) {
            if (!auto) throw e
            _events.tryEmit(Event.BudgetReached(threadId, e.block))
        } catch (e: AiException) {
            if (!auto) throw e
            _events.tryEmit(Event.Failed(threadId, e))
        } finally {
            todo.forEach { inFlight.remove("${it.msgKey}|${lang.code}|r") }
            _romanFailed.update { it - done + (keysTodo - done) }
        }
    }

    private suspend fun translate(
        threadId: Long,
        candidates: List<Message>,
        all: List<Message>,
        lang: Language,
        s: AppSettings,
        auto: Boolean,
        overrideBudget: Boolean = false,
        refresh: Boolean = false,
    ) {
        if (candidates.isEmpty()) return
        val ai = !auto || aiAvailable()
        val existing = if (refresh || !ai) emptySet() else dao.translations(candidates.map { it.key }, lang.code).map { it.msgKey }.toSet()
        val todo = toRequest(candidates, lang.code, ai, existing, inFlight)
        // Without AI, shown in the original at once, rather than waiting for a translation that won't come.
        if (!ai) _failed.update { it + candidates.map { m -> m.key } }
        if (todo.isEmpty()) return
        _pending.update { it + todo.map { m -> m.key } }
        val saved = mutableSetOf<String>()
        try {
            val remaining = mutableListOf<Message>()
            for (m in todo) {
                val reuse = if (refresh) null else dao.translationBySource(m.body.trim().hashCode(), lang.code)
                if (reuse != null) {
                    save(m, lang, reuse.text, reuse.origin, reuse.model, 0.0, 0, 0, reuse.romanized)
                    saved += m.key
                } else {
                    remaining += m
                }
            }
            for (chunk in remaining.sortedBy { it.date }.chunked(TRANSLATE_BATCH)) {
                val items = chunk.mapIndexed { i, m -> (i + 1).toString() to m.body.trim() }
                val purpose = if (chunk.all { it.outgoing }) Purpose.TRANSLATE_OUTGOING else Purpose.TRANSLATE_INCOMING
                val context = PromptContext.lines(all, recipients(threadId, all), s.contextMessages, before = chunk.first())
                val batch = tutor.translate(items, lang, context, threadId, purpose, overrideBudget)
                val share = 1.0 / chunk.size
                chunk.forEachIndexed { i, m ->
                    val text = batch.texts[(i + 1).toString()] ?: return@forEachIndexed
                    save(
                        m, lang, text, TranslationOrigin.AI, batch.cost.model, batch.cost.costUsd * share,
                        (batch.cost.inputTokens * share).toLong(), (batch.cost.outputTokens * share).toLong(),
                    )
                    saved += m.key
                }
            }
        } catch (e: AiBlockedException) {
            if (!auto) throw e
            _events.tryEmit(Event.BudgetReached(threadId, e.block))
        } catch (e: AiException) {
            if (!auto) throw e
            _events.tryEmit(Event.Failed(threadId, e))
        } finally {
            todo.forEach { inFlight.remove("${it.key}|${lang.code}") }
            val keys = todo.map { it.key }.toSet()
            _failed.update { it - saved + (keys - saved) }
            _pending.update { it - keys }
        }
    }

    private suspend fun save(
        m: Message, lang: Language, text: String, origin: String, model: String?, cost: Double, inTok: Long, outTok: Long, romanized: String? = null,
    ) {
        dao.upsertTranslation(
            TranslationEntity(
                msgKey = m.key, lang = lang.code, threadId = m.threadId, sourceHash = m.body.trim().hashCode(), text = text,
                origin = origin, model = model, costUsd = cost, inputTokens = inTok, outputTokens = outTok, createdAt = System.currentTimeMillis(),
                romanized = romanized,
            ),
        )
    }

    /** The conversation's other people, which number the speakers in a group's context. */
    private suspend fun recipients(threadId: Long, messages: List<Message>): List<String> =
        messages.firstOrNull { it.recipients.isNotEmpty() }?.recipients ?: repo.recipientsForThread(threadId)

    internal companion object {
        private val URL = Regex("https?://\\S+|www\\.\\S+")

        fun translatable(m: Message): Boolean {
            if (m.body.isBlank() || Reactions.parse(m.body) != null) return false
            return m.body.replace(URL, " ").any { it.isLetter() }
        }

        fun autoTranslatable(m: Message): Boolean = translatable(m) && Otp.find(m.body) == null

        private const val INBOX = "inbox"

        private fun chatSource(threadId: Long) = "chat:$threadId"

        /** Messages in one translation request. */
        const val TRANSLATE_BATCH = 8
        /** Texts in one romanization or characters request. */
        const val ROMANIZE_BATCH = 12
        /** Before the chat's list has been laid out, the newest this many messages stand in for those on screen. */
        const val FIRST_SCREEN = 20
        /**
         * Messages either side of those on screen that are worked on too, so the next ones are ready as the user
         * scrolls (and their bubbles wait for them rather than flash their original). Queued work further away than
         * this is dropped.
         */
        const val MARGIN = 10

        /**
         * The messages of an open chat that automatic work covers, most important first: those from the newest to the
         * oldest on screen, newest first, then up to [MARGIN] older ones (where scrolling back leads), then up to
         * [MARGIN] newer ones, nearest first. [onScreen] is the keys of the bubbles on screen; null before the list
         * has been laid out, when the newest [FIRST_SCREEN] stand in for them. Keys that aren't messages (a day's
         * heading) are ignored. [messages] may come in any order.
         */
        fun inView(messages: List<Message>, onScreen: Collection<String>?): List<Message> {
            if (messages.isEmpty()) return emptyList()
            val desc = messages.sortedByDescending { it.date }
            val newest: Int
            val oldest: Int
            if (onScreen == null) {
                newest = 0
                oldest = minOf(FIRST_SCREEN, desc.size) - 1
            } else {
                val keys = onScreen.toHashSet()
                newest = desc.indexOfFirst { it.key in keys }
                if (newest < 0) return emptyList()
                oldest = desc.indexOfLast { it.key in keys }
            }
            val older = oldest + 1..minOf(desc.lastIndex, oldest + MARGIN)
            val newer = newest - 1 downTo maxOf(0, newest - MARGIN)
            return (newest..oldest).map(desc::get) + older.map(desc::get) + newer.map(desc::get)
        }

        /** The auto-translatable messages [inView], sent ones only with [AppSettings.translateOutgoing]. */
        fun candidatesInView(messages: List<Message>, s: AppSettings, onScreen: Collection<String>?): List<Message> =
            inView(messages, onScreen).filter { autoTranslatable(it) && (!it.outgoing || s.translateOutgoing) }

        /**
         * Which of [candidates] go to the AI: none without [ai]. Otherwise each with no [lang] translation yet
         * ([translated]) and none on its way: picked ones join [inFlight] in the same step, so work that overlaps (a
         * chat opening as its auto-translate is switched on) never asks twice.
         */
        fun toRequest(candidates: List<Message>, lang: String, ai: Boolean, translated: Set<String>, inFlight: MutableSet<String>): List<Message> =
            if (!ai) emptyList() else candidates.filter { it.key !in translated && inFlight.add("${it.key}|$lang") }
    }
}
