package app.transmit.ui.chat

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.transmit.Workspace
import app.transmit.ai.AiException
import app.transmit.ai.AiBlock
import app.transmit.ai.AiBlockedException
import app.transmit.ai.AiMessages
import app.transmit.access.AiAccess
import app.transmit.access.forAccess
import app.transmit.ui.access.TurnOnTranslation
import app.transmit.ui.access.TurnOnUi
import app.transmit.ui.access.usedUpStrip
import app.transmit.ai.CallCost
import app.transmit.ai.ContextLine
import app.transmit.ai.EffectiveChat
import app.transmit.ai.Feedback
import app.transmit.ai.PromptContext
import app.transmit.ai.Purpose
import app.transmit.ai.TranslationManager
import app.transmit.analytics.Analytics
import app.transmit.data.AppSettings
import app.transmit.data.ContactInfo
import app.transmit.data.Language
import app.transmit.data.Languages
import app.transmit.data.Romanization
import app.transmit.data.ScriptDisplay
import app.transmit.data.Scripts
import app.transmit.data.db.ChatSettingsEntity
import app.transmit.data.db.DraftEntity
import app.transmit.data.db.TranslationEntity
import app.transmit.data.db.TranslationOrigin
import app.transmit.smart.Otp
import app.transmit.smart.SmartLinks
import app.transmit.messaging.AttachmentTooLargeException
import app.transmit.messaging.DeliveryStatus
import app.transmit.messaging.EmergencyNumbers
import app.transmit.messaging.Message
import app.transmit.messaging.OutgoingAttachment
import app.transmit.messaging.PhoneNumbers
import app.transmit.messaging.Reaction
import app.transmit.messaging.Reactions
import app.transmit.messaging.TransportUnavailable
import app.transmit.speech.ReadAloud
import app.transmit.speech.SpeechText
import app.transmit.speech.Spoken
import app.transmit.ui.media.ChatPhotos
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Calendar

enum class AiMode { NONE, TRANSLATE, FEEDBACK, EXPLAIN }
enum class Busy { TRANSLATE, FEEDBACK, EXPLAIN, SEND }

data class ComposeUi(
    val native: String = "",
    val target: String = "",
    /** The native box was filled by the AI (from the target box). */
    val nativeAi: Boolean = false,
    /** The target box was filled by the AI (from the native box). */
    val targetAi: Boolean = false,
    /** The AI-filled target no longer matches the edited native text. */
    val stale: Boolean = false,
    val attachments: List<OutgoingAttachment> = emptyList(),
    val busy: Busy? = null,
    val feedback: Feedback? = null,
    /** The native text was just prepared from the target text; nudge the user to send. */
    val readyToSend: Boolean = false,
    /** A practice-language text and its romanization, which shows under the box. */
    val reading: Pair<String, String>? = null,
    /** The romanization of the current practice-language text is on its way. */
    val readingBusy: Boolean = false,
    /** The message being replied to. */
    val replyTo: Quote? = null,
) {
    /** The romanization under the practice-language box: the previous text's, dimmed, while the new one is on its way. */
    val targetReading: String?
        get() = reading?.takeIf { target.isNotBlank() && (it.first == target || readingBusy) }?.second?.takeIf { it != target.trim() }
    val readingStale get() = reading != null && reading.first != target

    val aiMode: AiMode
        get() = when {
            target.isNotBlank() && !targetAi -> AiMode.FEEDBACK
            target.isNotBlank() && targetAi && !stale -> AiMode.EXPLAIN
            native.isNotBlank() -> AiMode.TRANSLATE
            else -> AiMode.NONE
        }
    val canSend get() = busy == null && (native.isNotBlank() || target.isNotBlank() || attachments.isNotEmpty())

    /**
     * Sending first asks the AI for the text friends get, from the practice-language box: only when that's all
     * there is, and never with translation off, where the one box is sent as typed.
     */
    fun needsNativeFirst(translationOff: Boolean) = !translationOff && native.isBlank() && target.isNotBlank()

    /**
     * The composer with translation off (no AI set up, or it ended) is one plain box: the text that's sent. A draft
     * only in the practice-language box moves into it, so nothing is hidden. With both boxes filled, the text friends
     * get stays in the box and the practice text waits, out of sight, for translation to come back.
     */
    fun plain(): ComposeUi {
        val moved = if (native.isBlank() && target.isNotBlank()) copy(native = target, nativeAi = false, target = "", targetAi = false, stale = false) else this
        return moved.copy(feedback = null, readyToSend = false)
    }
}

/** A message a reply quotes, as its own bubble shows it. */
data class Quote(
    val key: String,
    val outgoing: Boolean,
    /** Who sent it, for incoming messages. */
    val sender: String?,
    val text: String,
    /** The type of its first attachment. */
    val mediaType: String? = null,
    /** Its first photo or video, for a thumbnail. */
    val thumbnail: Uri? = null,
    /** Its translation is on its way, so its text is hidden. */
    val hidden: Boolean = false,
    /** Not among the cached messages: older than they go back, or deleted. */
    val missing: Boolean = false,
) {
    /** Its text, or for a message without any, what kind of attachment it is. */
    val summary: String
        get() = when {
            text.isNotBlank() -> text
            mediaType == null -> ""
            mediaType.startsWith("image/") -> "📷 Photo"
            mediaType.startsWith("video/") -> "🎬 Video"
            mediaType.startsWith("audio/") -> "🎵 Audio"
            else -> "📎 Attachment"
        }

    companion object {
        fun missing(key: String) = Quote(key, outgoing = false, sender = null, text = "", missing = true)
    }
}

/** This message as a reply quotes it: the text its bubble shows, translated or not. */
fun MessageUi.toQuote() = Quote(
    key = key,
    outgoing = message.outgoing,
    sender = message.sender,
    text = displayText.ifBlank { message.subject.orEmpty() },
    mediaType = message.attachments.firstOrNull()?.mimeType,
    thumbnail = message.attachments.firstOrNull { (it.isImage || it.isVideo) && !it.pending }?.uri,
    hidden = awaiting && !showOriginal,
)

data class MessageUi(
    val message: Message,
    val reactions: List<Reaction>,
    val translation: TranslationEntity?,
    val showOriginal: Boolean,
    val firstInRun: Boolean,
    val lastInRun: Boolean,
    val newDay: Boolean,
    val translatable: Boolean,
    /** An incoming message whose translation is on its way; it stays hidden unless tapped. */
    val awaiting: Boolean,
    /** A verification code in an incoming message. */
    val code: String? = null,
    /** Offer a "Copy code" chip: the conversation's newest code, while it's fresh. */
    val codeChip: Boolean = false,
    /** How the chat's practice language is shown; null when it has no romanization. */
    val script: ScriptDisplay? = null,
    /** Tapped to show the romanization under the characters (with [ScriptDisplay.CHARACTERS]). */
    val showRoman: Boolean = false,
    /** The last try at romanizing the translation failed, so the characters show without it. */
    val romanFailed: Boolean = false,
    /** The user's own text is in pinyin or romaji though the chat shows characters; a tap writes it in them. */
    val needsCharacters: Boolean = false,
    /** The message this one replies to. */
    val quote: Quote? = null,
    /**
     * Auto-translate is off, so this bubble's translation stays behind its native-language side unless tapped. A move
     * of the switch changes it, and the bubble crossfades to its other side.
     */
    val nativeSide: Boolean = false,
) {
    val key get() = message.key
    /** True when the bubble currently shows the target-language text. */
    val showingTranslation get() = translation != null && !showOriginal && translation.origin != TranslationOrigin.SAME

    private val romanWanted get() = script == ScriptDisplay.BOTH || script == ScriptDisplay.ROMANIZED || (script == ScriptDisplay.CHARACTERS && showRoman)

    /** The translation's romanization is wanted on screen and hasn't arrived. */
    val romanMissing: Boolean
        get() = romanWanted && translation != null && translation.origin != TranslationOrigin.SAME && translation.romanized == null && !romanFailed

    /**
     * Romanized as soon as it's on screen, while the translation shows (not behind the native side with auto-translate
     * off); with characters only, a tap asks for it instead.
     */
    val romanizesOnSight get() = romanMissing && script != ScriptDisplay.CHARACTERS && showingTranslation

    private val romanUnder get() = showingTranslation && (script == ScriptDisplay.BOTH || (script == ScriptDisplay.CHARACTERS && showRoman))

    val displayText: String
        get() = when {
            !showingTranslation -> message.body
            script == ScriptDisplay.ROMANIZED -> translation!!.romanized ?: translation.text
            else -> translation!!.text
        }

    /** The romanization shown under [displayText]. */
    val subtext: String? get() = if (romanUnder) translation!!.romanized?.takeIf { it != translation.text } else null

    /** The romanization would show under the text but is on its way. */
    val subtextPending get() = romanUnder && romanMissing

    /**
     * What Listen reads: the side the bubble shows, in its language (the translation's, or else the user's own, which
     * friends write in). Characters rather than their romanization. Null when there's nothing to say, like emoji alone.
     */
    fun spoken(native: Language): Spoken? {
        val (text, lang) = if (showingTranslation) translation!!.text to Languages.get(translation.lang) else message.body to native
        return SpeechText.clean(text).takeIf { it.isNotEmpty() }?.let { Spoken(it, lang) }
    }
}

/**
 * Bubbles tapped to their other side, and whether auto-translate was [on] when they were: a move of the switch
 * resets them all. [original] are those flipped from the side the chat shows; [roman] show the romanization under the
 * characters.
 */
internal data class Flips(val on: Boolean, val original: Set<String> = emptySet(), val roman: Set<String> = emptySet()) {
    /** These flips with auto-translate [on]: none once the switch has moved. */
    fun under(on: Boolean): Flips = if (on == this.on) this else Flips(on)

    /** [key] set to show its original ([toOriginal]) or its translation, whichever side the chat shows by default. */
    fun show(key: String, toOriginal: Boolean): Flips = copy(original = if (toOriginal == on) original + key else original - key)

    fun toggle(key: String): Flips = copy(original = if (key in original) original - key else original + key)
}

/** Which side a bubble shows: [showOriginal] and [awaiting] as [MessageUi] has them. */
internal data class BubbleSide(val showOriginal: Boolean, val awaiting: Boolean, val nativeSide: Boolean)

/**
 * Which side of [key]'s bubble shows (docs/product/chat-extras.md, section 3). With auto-translate [on], its
 * [translation] into the practice language once it has one. Off, its native-language side, which is its original:
 * translations are stored only into the practice language, so there is never a cached native one to show, and a sent
 * message's original is the text friends got. A tap ([flips]) shows the other side until the switch moves.
 *
 * [waiting]: a translation is on its way (or its romanization, or its characters). Off, the bubble waits for it only
 * when the user asked for it. A bubble with nothing but its original keeps the flag it had, so the switch doesn't
 * redraw it.
 */
internal fun bubbleSide(on: Boolean, flips: Flips, key: String, translation: TranslationEntity?, waiting: Boolean): BubbleSide {
    val flipped = key in flips.under(on).original
    val awaiting = waiting && (on || flipped)
    val translated = translation != null && translation.origin != TranslationOrigin.SAME
    val showOriginal = if (on || !(translated || awaiting)) flipped else !flipped
    return BubbleSide(showOriginal, awaiting, nativeSide = !on && translated)
}

sealed interface Sheet {
    data class Actions(val item: MessageUi) : Sheet
    data class Emoji(val item: MessageUi) : Sheet
    /** Who reacted to the message with this key. */
    data class WhoReacted(val key: String) : Sheet
    data class Details(val item: MessageUi) : Sheet
    data class Explain(
        val original: String,
        val rendered: String,
        val lang: Language,
        val cacheKey: String,
        val text: String? = null,
        val cost: CallCost? = null,
        val cached: Boolean = false,
        val error: String? = null,
    ) : Sheet
    data object ChatInfo : Sheet
}

/**
 * [budget]: a BYOK dollar budget is spent, so the banner shows a money icon; otherwise it's a plain notice. The next
 * step follows the text: [upgrade] is "Upgrade to Plus", which opens the plans; [note] is a plain fact ("Resets
 * Dec 3").
 */
data class ChatBanner(val text: String, val budget: Boolean = false, val upgrade: Boolean = false, val note: String? = null)

/** An AI call that was blocked; [retry] runs it again past a BYOK budget ("Allow once"). */
data class BudgetPrompt(val block: AiBlock, val retry: () -> Unit)

@OptIn(FlowPreview::class)
class ChatViewModel(
    private val c: Workspace,
    val threadId: Long,
    initialText: String?,
    initialAttachments: List<OutgoingAttachment>,
) : ViewModel() {
    val recipients = MutableStateFlow<List<String>>(emptyList())
    /** Can be read but not answered here ([app.transmit.messaging.Inbox.readOnly]): no compose bar or reactions. */
    val readOnly = MutableStateFlow(false)
    /** The SMS/MMS chat with the same people is being opened ([textInstead]). */
    val openingText = MutableStateFlow(false)
    val groupPhoto = MutableStateFlow<android.net.Uri?>(null)
    val people = MutableStateFlow<Map<String, ContactInfo>>(emptyMap())
    private val raw = MutableStateFlow<List<Message>>(emptyList())
    /** Messages replies in [raw] quote that aren't in it themselves, from further back in the cache. */
    private val quoted = MutableStateFlow<Map<String, Message>>(emptyMap())
    val loaded = MutableStateFlow(false)
    private var limit = PAGE
    private val reloads = Channel<Unit>(Channel.CONFLATED)

    val access = c.access.access
    /** A sample chat in the reviewer demo. */
    val demo get() = c.demo
    private fun offNow() = c.access.access.value?.let { !it.canUseAi } == true
    /**
     * No AI set up, or the subscription ended: translation mustn't look on. The composer is one plain
     * box, and translate actions open the sheet that turns it on.
     */
    val translationOff: StateFlow<Boolean> = access.map { it != null && !it.canUseAi }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, offNow())
    /** The settings AI work runs with: on the free plan and subscriptions, the managed context count. */
    val settings = combine(c.settings.settings, c.access.access) { s, a -> s.forAccess(a) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    /** "Turn on" from the translation-is-off prompt. */
    val turnOn = TurnOnTranslation(viewModelScope, c.access)
    /** The slim "Translation is off" strip, with no AI set up, until it's dismissed in any chat. */
    val offStrip = c.access.offStripShown
    /** Finds addresses, dates and codes in bubbles as they're drawn. */
    val smart: SmartLinks get() = c.smart
    val chat = MutableStateFlow<EffectiveChat?>(null)
    /**
     * Auto-translate as the top bar's switch shows it: never on without AI (none set up, or it ended). Off, the chat
     * shows its native language.
     */
    private val autoOn: StateFlow<Boolean> = combine(chat, translationOff) { eff, off -> eff?.autoTranslate == true && !off }
        .distinctUntilChanged().stateIn(viewModelScope, SharingStarted.Eagerly, false)
    /** Bubbles tapped to their other side, or to show their romanization, since the switch last moved. */
    private val flips = MutableStateFlow(Flips(on = false))
    /** How the chat's practice language is shown; null when it has no romanization. */
    val script: StateFlow<ScriptDisplay?> = combine(settings, chat) { s, eff -> eff?.target?.let { s?.scriptDisplay(it) } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    private val romanRequests = Channel<String>(Channel.UNLIMITED)
    /** Romanizations of compose-box texts, most recently used last. */
    private val romanCache = object : LinkedHashMap<String, String>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 100
    }
    val compose = MutableStateFlow(ComposeUi(native = initialText.orEmpty(), attachments = initialAttachments))
    val sheet = MutableStateFlow<Sheet?>(null)
    val budgetPrompt = MutableStateFlow<BudgetPrompt?>(null)
    /** A translation problem to show above the compose bar. */
    val banner = MutableStateFlow<ChatBanner?>(null)
    /** For the banner when the Worker says something is broken. */
    val incidents get() = c.incidents
    val downloading = MutableStateFlow<Set<String>>(emptySet())
    private val _toasts = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val toasts: SharedFlow<String> = _toasts
    private val _jumps = MutableSharedFlow<String>(extraBufferCapacity = 1)
    /** A message to scroll to and highlight: the original of a tapped quote, once it's in the list. */
    val jumps: SharedFlow<String> = _jumps

    val spent: StateFlow<Double> = c.dao.threadSpentSinceFlow(threadId, c.budget.periodStart())
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0.0)

    /** Whether the conversation is on screen (marks messages read as they arrive). */
    var active = false
        set(value) {
            field = value
            c.notifier.activeThreadId = if (value) threadId else c.notifier.activeThreadId.takeIf { it != threadId }
            if (value) markRead()
        }

    private val translations: StateFlow<Map<String, TranslationEntity>> =
        combine(c.dao.translationsForThread(threadId), chat) { list, eff ->
            val lang = eff?.target?.code
            list.filter { it.lang == lang }.associateBy { it.msgKey }
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /**
     * Keys of the bubbles on screen, newest first, which automatic translation follows: null until the list has been
     * laid out, empty while the chat isn't showing.
     */
    private val visibleKeys = MutableStateFlow<List<String>?>(null)

    /** Keys of incoming messages that automatic translation will cover (on screen or near it) and hasn't given up on. */
    private val expected: Flow<Set<String>> =
        combine(combine(raw, visibleKeys, ::Pair), chat, settings, c.translations.failed, access) { (list, seen), eff, s, failed, a ->
            // Without AI nothing is coming, so nothing waits: every message shows in its original language.
            if (eff?.autoTranslate != true || s == null || a?.canUseAi != true) emptySet()
            else c.translations.autoCandidates(list, s, seen).filter { !it.outgoing && it.key !in failed }.mapTo(HashSet()) { it.key }
        }.distinctUntilChanged()

    /** How each message is shown, apart from its translation. */
    private data class Views(
        val flips: Flips,
        /** Auto-translate is on: bubbles show their translations, or else their native-language side. */
        val on: Boolean,
        val script: ScriptDisplay?,
        val romanFailed: Set<String>,
        val conversions: TranslationManager.Conversions,
    )

    private val views: Flow<Views> = combine(flips, autoOn, script, c.translations.romanFailed, c.translations.conversions) { f, on, s, rf, cv ->
        Views(f.under(on), on, s, rf, cv)
    }

    /** The last list [items] gave, by key. */
    private var shown: Map<String, MessageUi> = emptyMap()

    /**
     * Each message as its bubble shows it. One that looks as it did keeps the same instance, so its bubble isn't
     * recomposed: switching auto-translate on, say, changes the few bubbles it translates, not every one in view.
     */
    val items: StateFlow<List<MessageUi>> =
        combine(combine(raw, quoted, ::Pair), translations, c.translations.pending, views, expected) { (list, q), tr, pending, v, exp ->
            val before = shown
            build(list, q, tr, pending, v, exp).map { ui -> before[ui.key]?.takeIf { it == ui } ?: ui }
                .also { now -> shown = now.associateBy { it.key } }
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Search within the chat: its cached messages and their stored translations, never the AI. */
    val search = ChatSearch(
        scope = viewModelScope,
        // With beforeMs set, only what's cached: nothing is fetched from the phone.
        cached = { c.messaging.messages(threadId, Int.MAX_VALUE, beforeMs = Long.MAX_VALUE) },
        translations = translations,
        script = script,
        changes = c.messaging.changes,
        requestOlder = { c.messaging.requestOlder(threadId) },
        reveal = ::loadThrough,
    )

    /** The chat's photos, for swiping through them in the viewer. */
    val photos = ChatPhotos(
        cached = { c.messaging.messages(threadId, Int.MAX_VALUE, beforeMs = Long.MAX_VALUE) },
        changes = c.messaging.changes,
        requestOlder = { c.messaging.requestOlder(threadId) },
    )

    init {
        // Milestones for the funnel after setup; the demo's sample chats don't count.
        if (!c.demo) {
            Analytics.firstChatOpened()
            if (!Analytics.done(Analytics.FIRST_TRANSLATION_SEEN)) viewModelScope.launch {
                items.first { list -> list.any { !it.message.outgoing && it.translation != null && !it.showOriginal } }
                Analytics.firstTranslationSeen()
            }
        }
        viewModelScope.launch {
            val r = c.messaging.recipientsForThread(threadId)
            recipients.value = r
            refreshPeople()
            chat.value = c.policy.effective(threadId, c.settings.current(), r)
            val draft = c.dao.draft(threadId)
            if (draft != null && compose.value.native.isEmpty()) {
                compose.update { it.copy(native = draft.native, target = draft.target).let { d -> if (offNow()) d.plain() else d } }
            }
            reload()
        }
        viewModelScope.launch { for (request in reloads) load() }
        viewModelScope.launch { c.messaging.changes.debounce(150).collect { reload() } }
        // Off the main thread, as is the translating it starts: a switch of auto-translate lands here, and all the main
        // thread is left with is showing the bubbles it changes.
        viewModelScope.launch(Dispatchers.Default) {
            combine(c.settings.settings, c.dao.chatSettingsFlow(threadId), c.contacts.version) { s, _, _ -> s }.collect { s ->
                val r = recipients.value
                refreshPeople()
                val before = chat.value
                chat.value = c.policy.effective(threadId, s, r.ifEmpty { null })
                // After the change, so no bubble shows its tap's side under the switch's new position for a moment.
                resetFlips()
                if (before != null && (before.target != chat.value?.target || before.autoTranslate != chat.value?.autoTranslate)) autoTranslate()
            }
        }
        viewModelScope.launch {
            c.translations.events.filter { it.threadId == threadId }.collect { e ->
                banner.value = when (e) {
                    is app.transmit.ai.TranslationManager.Event.BudgetReached -> blockedBanner(e.block)
                    is app.transmit.ai.TranslationManager.Event.Failed -> ChatBanner(describe(e.error))
                }
            }
        }
        // Whichever way "You've used this month's AI" was shown here, once is enough for this allowance period.
        viewModelScope.launch {
            budgetPrompt.filter { it?.block is AiBlock.AllowanceUsedUp }.collect { c.access.usedUpPromptShown() }
        }
        // Translations romanized as their bubbles come into view, a batch at a time.
        viewModelScope.launch {
            for (first in romanRequests) {
                delay(120)
                val keys = mutableSetOf(first)
                while (true) keys += romanRequests.tryReceive().getOrNull() ?: break
                val lang = chat.value?.target ?: continue
                try {
                    c.translations.romanize(threadId, keys, lang, auto = true)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Problems are reported through the translation events; keep serving later requests.
                }
            }
        }
        // A switch of how the practice language shows does what opening the chat does: with characters, the user's
        // own pinyin among the messages on screen is written in them.
        viewModelScope.launch { script.filterNotNull().drop(1).collect { autoTranslate() } }
        // Translation turned off (the subscription ended, say): the composer becomes one plain box.
        viewModelScope.launch { translationOff.filter { it }.collect { compose.update { it.plain() } } }
        // With AI gone or back, the switch moves too.
        viewModelScope.launch { translationOff.collect { resetFlips() } }
        // AI turned on while the chat is open (from the strip, or in Settings): translate now.
        viewModelScope.launch {
            access.filterNotNull().map { it.canUseAi }.distinctUntilChanged().drop(1).filter { it }.collect { autoTranslate() }
        }
        // Scrolling: what's on screen now, once the list settles.
        viewModelScope.launch {
            visibleKeys.drop(1).debounce(SCROLL_SETTLE_MS).collect { autoTranslate(retryFailed = false) }
        }
        // The practice-language box always shows its romanization.
        viewModelScope.launch {
            combine(compose.map { it.target }.distinctUntilChanged(), chat.map { it?.target }.distinctUntilChanged(), ::Pair)
                .collectLatest { (text, lang) -> updateReading(text, lang) }
        }
        viewModelScope.launch {
            compose.map { it.native to it.target }.distinctUntilChanged().debounce(600).collect { (n, t) ->
                if (n.isBlank() && t.isBlank()) c.dao.deleteDraft(threadId)
                else c.dao.upsertDraft(DraftEntity(threadId, n, t, System.currentTimeMillis()))
            }
        }
    }

    /** Loads run one at a time; requests made during one collapse into a single follow-up. */
    private fun reload() {
        reloads.trySend(Unit)
    }

    private suspend fun load() {
        readOnly.value = c.messaging.readOnly(threadId)
        // The newest screenful first so a long history doesn't hold up the conversation, then the full page.
        if (!loaded.value) {
            val first = c.messaging.messages(threadId, FIRST_SCREEN)
            quoted.value = quotedBy(first)
            raw.value = first
            if (first.any { m -> m.sender != null && m.sender !in people.value }) refreshPeople()
            loaded.value = true
        }
        val list = c.messaging.messages(threadId, limit)
        quoted.value = quotedBy(list)
        raw.value = list
        if (list.any { m -> m.sender != null && m.sender !in people.value }) refreshPeople()
        downloading.update { keys -> keys.filter { k -> list.any { it.key == k && it.mmsPending } }.toSet() }
        if (active) markRead()
        autoTranslate()
    }

    /** The messages replies in [list] quote that [list] doesn't hold, from the cache. */
    private suspend fun quotedBy(list: List<Message>): Map<String, Message> {
        val keys = list.mapNotNullTo(HashSet()) { it.replyTo }
        list.forEach { keys.remove(it.key) }
        return keys.mapNotNull { c.messaging.message(it) }.associateBy { it.key }
    }

    /**
     * Participants plus every sender in view. Senders are stored however the carrier wrote them
     * ("5551234567" in a thread whose participant is "+15551234567"), so each gets its own entry;
     * the contacts cache matches numbers loosely.
     */
    private suspend fun refreshPeople() {
        val addresses = (recipients.value + raw.value.mapNotNull { it.sender }).distinct()
        if (addresses.isNotEmpty()) people.value = c.contacts.lookupAll(addresses)
        groupPhoto.value = c.messaging.groupPhotoForThread(threadId)
    }

    /**
     * Picking the messages on screen and asking for their translations happens off the main thread. [retryFailed]
     * asks again for those whose last try failed; scrolling doesn't.
     */
    private fun autoTranslate(retryFailed: Boolean = true) {
        val list = raw.value
        if (list.isEmpty()) return
        val seen = visibleKeys.value
        viewModelScope.launch(Dispatchers.Default) { c.translations.autoTranslate(threadId, list, seen, retryFailed) }
    }

    /** The bubbles on screen, by key, newest first (other keys in the list, such as a day's heading, are ignored). */
    fun onScreen(keys: List<String>) {
        visibleKeys.value = keys
    }

    /** The chat isn't showing (another screen is over it): nothing more is asked for until it's back. */
    fun offScreen() {
        visibleKeys.value = emptyList()
        c.translations.leaveChat(threadId)
    }

    fun loadMore() {
        // Only once the page asked for is in: flinging past the top asks many times, and so does the empty list.
        if (raw.value.size < limit) return
        limit += PAGE
        reload()
    }

    /** Loads at least the newest [count] messages into the list, so search can show a match further back. */
    private fun loadThrough(count: Int) {
        if (count <= limit) return
        limit = count
        reload()
    }

    /**
     * Clears the conversation's unread state whenever it's on screen. Not only when a loaded message is
     * unread: the phone's unread flag for the conversation can be set while every message is read.
     */
    private fun markRead() {
        viewModelScope.launch {
            c.messaging.markThreadRead(threadId)
            c.notifier.cancel(threadId)
        }
    }

    // ---- message list --------------------------------------------------------------------------

    private fun build(
        desc: List<Message>,
        quoted: Map<String, Message>,
        tr: Map<String, TranslationEntity>,
        pending: Set<String>,
        views: Views,
        expected: Set<String>,
    ): List<MessageUi> {
        val asc = desc.asReversed()
        val tapbacks = Reactions.Tally()
        val visible = ArrayList<Message>(asc.size)
        for (m in asc) {
            val r = if (m.attachments.isEmpty()) Reactions.parse(m.body) else null
            if (r != null) {
                val target = Reactions.target(r, visible.asReversed())
                if (target != null) {
                    tapbacks.add(r, from = m, to = target)
                    continue
                }
            }
            visible += m
        }
        val cal1 = Calendar.getInstance()
        val cal2 = Calendar.getInstance()
        fun sameDay(a: Long, b: Long): Boolean {
            cal1.timeInMillis = a
            cal2.timeInMillis = b
            return cal1.get(Calendar.YEAR) == cal2.get(Calendar.YEAR) && cal1.get(Calendar.DAY_OF_YEAR) == cal2.get(Calendar.DAY_OF_YEAR)
        }
        fun sameSender(a: String?, b: String?) = a == b || (a != null && b != null && PhoneNumbers.same(a, b))
        fun grouped(a: Message, b: Message) =
            a.outgoing == b.outgoing && sameSender(a.sender, b.sender) && kotlin.math.abs(b.date - a.date) < RUN_GAP && sameDay(a.date, b.date)

        val codes = HashMap<String, String>()
        for (m in visible) if (!m.outgoing) Otp.find(m.body)?.let { codes[m.key] = it.code }
        val chipKey = visible.lastOrNull { it.key in codes }?.takeIf { System.currentTimeMillis() - it.date < CODE_CHIP_MS }?.key

        val list = visible.mapIndexed { i, m ->
            val prev = visible.getOrNull(i - 1)
            val next = visible.getOrNull(i + 1)
            val translatable = c.translations.isTranslatable(m)
            val t = tr[m.key]
            // Someone who reads only the romanization waits for it, as for the translation.
            val romanWait = views.script == ScriptDisplay.ROMANIZED && !m.outgoing && t != null && t.origin != TranslationOrigin.SAME &&
                t.romanized == null && m.key !in views.romanFailed
            val r = t?.let { Languages.get(it.lang).romanization }
            val converting = m.key in views.conversions.running
            val needsCharacters = r != null && t.origin == TranslationOrigin.SELF && !converting && m.key !in views.conversions.tried &&
                (views.script == ScriptDisplay.CHARACTERS || views.script == ScriptDisplay.BOTH) && Scripts.isRomanized(t.text, r)
            val waiting = (translatable && ((t == null && (m.key in pending || m.key in expected)) || romanWait)) || converting
            val side = bubbleSide(views.on, views.flips, m.key, t, waiting)
            MessageUi(
                message = m,
                reactions = tapbacks.on(m),
                translation = t,
                showOriginal = side.showOriginal,
                firstInRun = prev == null || !grouped(prev, m),
                lastInRun = next == null || !grouped(m, next) || m.status == DeliveryStatus.FAILED,
                newDay = prev == null || !sameDay(prev.date, m.date),
                translatable = translatable,
                awaiting = side.awaiting,
                code = codes[m.key],
                codeChip = m.key == chipKey,
                script = views.script,
                showRoman = m.key in views.flips.roman,
                romanFailed = m.key in views.romanFailed,
                needsCharacters = needsCharacters,
                nativeSide = side.nativeSide,
            )
        }
        if (list.none { it.message.replyTo != null }) return list
        val byKey = list.associateBy { it.key }
        return list.map { item ->
            val key = item.message.replyTo ?: return@map item
            val quote = byKey[key]?.toQuote()
                ?: quoted[key]?.let { q ->
                    // Further back than the list: shown as its bubble would be, in the side the chat shows unless tapped.
                    val t = tr[q.key]
                    MessageUi(
                        message = q, reactions = emptyList(), translation = t,
                        showOriginal = bubbleSide(views.on, views.flips, q.key, t, waiting = false).showOriginal,
                        firstInRun = true, lastInRun = true, newDay = false, translatable = c.translations.isTranslatable(q),
                        awaiting = false, script = views.script,
                    ).toQuote()
                }
                ?: Quote.missing(key)
            item.copy(quote = quote)
        }
    }

    /** Scrolls to the message a tapped quote shows, paging back through older messages until it's in the list. */
    fun showQuoted(quote: Quote) {
        val key = quote.key
        if (items.value.any { it.key == key }) {
            _jumps.tryEmit(key)
            return
        }
        viewModelScope.launch {
            val found = withTimeoutOrNull(FIND_QUOTED_MS) {
                items.first { list ->
                    val there = list.any { it.key == key }
                    // A full page is in, so there may be more behind it; a short one means the phone is fetching older ones.
                    if (!there && raw.value.size >= limit) {
                        limit += PAGE
                        reload()
                    }
                    there
                }
            }
            if (found != null) _jumps.emit(key) else toast("Couldn't find the original message")
        }
    }

    /**
     * Tap on a bubble: switches between original and translation, reveals a hidden one, or translates. With
     * characters only, the translation first gets its romanization underneath, then the original shows. The user's
     * own pinyin or romaji that automatic work left as it was is written in characters.
     */
    fun toggleOriginal(item: MessageUi) {
        if (item.translation == null && item.translatable && !item.awaiting) {
            translate(item.message)
            return
        }
        if (item.needsCharacters && item.showingTranslation) {
            toCharacters(item)
            return
        }
        val key = item.key
        val tr = item.translation
        when {
            item.script == ScriptDisplay.CHARACTERS && item.showingTranslation && !item.showRoman && tr != null && Scripts.needsReading(tr.text) -> {
                flip { it.copy(roman = it.roman + key) }
                if (tr.romanized == null) romanize(item)
            }
            item.showRoman -> flip { it.copy(roman = it.roman - key).show(key, toOriginal = true) }
            else -> flip { it.toggle(key) }
        }
    }

    /** Forgets the taps once the switch has moved. Each move is seen here in turn, so on, then off again, still resets. */
    private fun resetFlips() {
        val on = chat.value?.autoTranslate == true && !translationOff.value
        flips.update { it.under(on) }
    }

    /** A tap's change to [flips], under the switch's current position. */
    private fun flip(change: (Flips) -> Flips) {
        val on = autoOn.value
        flips.update { change(it.under(on)) }
    }

    /** A bubble whose romanization should show came into view without one. */
    fun romanizeOnSight(key: String) {
        romanRequests.trySend(key)
    }

    private fun toCharacters(item: MessageUi, overrideBudget: Boolean = false) {
        val lang = chat.value?.target ?: return
        viewModelScope.launch {
            try {
                c.translations.toCharacters(threadId, listOf(item.key), lang, auto = false, overrideBudget = overrideBudget)
            } catch (e: AiBlockedException) {
                budgetPrompt.value = BudgetPrompt(e.block) { toCharacters(item, true) }
            } catch (e: AiException) {
                toast(describe(e))
            }
        }
    }

    private fun romanize(item: MessageUi, overrideBudget: Boolean = false) {
        val lang = chat.value?.target ?: return
        viewModelScope.launch {
            try {
                c.translations.romanize(threadId, listOf(item.key), lang, auto = false, overrideBudget = overrideBudget)
            } catch (e: AiBlockedException) {
                budgetPrompt.value = BudgetPrompt(e.block) { romanize(item, true) }
            } catch (e: AiException) {
                toast(describe(e))
            }
        }
    }

    /** Translates one message and shows its translation, with auto-translate off too (its placeholder first). */
    fun translate(m: Message, refresh: Boolean = false, overrideBudget: Boolean = false) {
        val lang = chat.value?.target ?: return
        flip { it.show(m.key, toOriginal = false) }
        viewModelScope.launch {
            try {
                c.translations.translateNow(m, raw.value, lang, overrideBudget, refresh)
                flip { it.show(m.key, toOriginal = false) }
            } catch (e: AiBlockedException) {
                budgetPrompt.value = BudgetPrompt(e.block) { translate(m, refresh, true) }
            } catch (e: AiException) {
                toast(describe(e))
            }
        }
    }

    private val readAloud = ReadAloud(c, viewModelScope) { toast(it) }
    /** The message being read aloud, if any. */
    val reading: StateFlow<ReadAloud.Now?> = readAloud.now

    fun spoken(item: MessageUi): Spoken? = item.spoken((settings.value ?: AppSettings()).native)

    /** Reads [item] aloud, or stops if it's the one being read. */
    fun listen(item: MessageUi) {
        val spoken = spoken(item) ?: return
        readAloud.toggle(item.key, spoken, threadId)
    }

    /** Starts a reply to [item]; sending the draft sends it as one. */
    fun replyTo(item: MessageUi) {
        sheet.value = null
        if (item.message.replyable) compose.update { it.copy(replyTo = item.toQuote()) }
    }

    fun cancelReply() = compose.update { it.copy(replyTo = null) }

    fun react(item: MessageUi, emoji: String) {
        sheet.value = null
        viewModelScope.launch {
            runCatching { c.sender.react(item.message, emoji) }.onFailure { toast(sendError(it)) }
        }
    }

    fun explain(item: MessageUi, refresh: Boolean = false, overrideBudget: Boolean = false) {
        // Straight to the turn-on sheet, without an explanation sheet that could only fail.
        if (translationOff.value) {
            offerTranslation { explain(item, refresh, overrideBudget) }
            return
        }
        val lang = chat.value?.target ?: return
        val m = item.message
        val rendered = item.translation?.text
        if (rendered == null) {
            // Translate first, then explain the result.
            viewModelScope.launch {
                try {
                    c.translations.translateNow(m, raw.value, lang, overrideBudget)
                    items.value.firstOrNull { it.key == m.key }?.takeIf { it.translation != null }?.let { explain(it, refresh, overrideBudget) }
                } catch (e: AiBlockedException) {
                    budgetPrompt.value = BudgetPrompt(e.block) { explain(item, refresh, true) }
                } catch (e: AiException) {
                    toast(describe(e))
                }
            }
            return
        }
        openExplanation(m.body, rendered, lang, "msg:${m.key}:${lang.code}", refresh, overrideBudget)
    }

    private fun openExplanation(original: String, rendered: String, lang: Language, key: String, refresh: Boolean, overrideBudget: Boolean) {
        sheet.value = Sheet.Explain(original, rendered, lang, key)
        viewModelScope.launch {
            try {
                val e = c.tutor.explain(original, rendered, lang, threadId, key, overrideBudget, refresh)
                sheet.update { s -> if (s is Sheet.Explain && s.cacheKey == key) s.copy(text = e.text, cost = e.cost, cached = e.cached, error = null) else s }
            } catch (e: AiBlockedException) {
                sheet.update { s -> if (s is Sheet.Explain && s.cacheKey == key) s.copy(error = describe(e)) else s }
                budgetPrompt.value = BudgetPrompt(e.block) { openExplanation(original, rendered, lang, key, refresh, true) }
            } catch (e: AiException) {
                sheet.update { s -> if (s is Sheet.Explain && s.cacheKey == key) s.copy(error = describe(e)) else s }
            }
        }
    }

    fun refreshExplanation() {
        val s = sheet.value as? Sheet.Explain ?: return
        openExplanation(s.original, s.rendered, s.lang, s.cacheKey, refresh = true, overrideBudget = false)
    }

    fun delete(m: Message) {
        sheet.value = null
        viewModelScope.launch { runCatching { c.messaging.deleteMessage(m) }.onFailure { toast(sendError(it, "delete")) } }
    }

    fun retry(m: Message) {
        sheet.value = null
        viewModelScope.launch { runCatching { c.sender.retry(m) }.onFailure { toast(sendError(it)) } }
    }

    /**
     * Downloads MMS [m], shown as downloading until it's in. Where only the phone can (Google Messages), the transport
     * says what to do instead.
     */
    fun download(m: Message) {
        viewModelScope.launch {
            runCatching { c.messaging.download(m) }
                .onSuccess { downloading.update { it + m.key } }
                .onFailure { toast(it.message ?: "Couldn't download this message") }
        }
    }

    /** Opens the SMS/MMS chat with this one's people, started if there's none, for where this one is [readOnly]. */
    fun textInstead(open: (Long) -> Unit) {
        if (openingText.value) return
        openingText.value = true
        viewModelScope.launch {
            try {
                open(withContext(Dispatchers.IO) { c.messaging.threadIdFor(recipients.value) })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast((e as? TransportUnavailable)?.startChatMessage ?: e.message ?: "Couldn't start the chat")
            } finally {
                openingText.value = false
            }
        }
    }

    fun simLabel(subId: Int): String? = c.messaging.simLabel(subId)

    val link = c.link.connection

    fun useHere() = c.link.useHere()

    /** Installed from Google Play, so the free plan and subscriptions can be offered. */
    val canBuy get() = c.purchases.available

    /** "Use it here" for a subscription another device has: takes its key back. */
    fun useSubscriptionHere() {
        c.scope.launch { c.access.useHere() }
    }

    /**
     * With translation off, a translate action (the top bar's flag, Explain) offers to turn it on; [retry] runs once
     * it is. Blocked AI calls lead to the same sheet through [budgetPrompt].
     */
    fun offerTranslation(retry: () -> Unit = { autoTranslate() }) {
        val block = when (access.value) {
            AiAccess.None -> AiBlock.NotSetUp
            AiAccess.Ended -> AiBlock.Ended
            else -> return
        }
        budgetPrompt.value = BudgetPrompt(block, retry)
    }

    fun dismissOffStrip() {
        c.scope.launch { c.access.dismissOffStrip() }
    }

    /** "You've used this month's AI" (or this week's translations), due once per allowance period after a call ran it out (see [showUsedUpPrompt]). */
    val usedUpPrompt = c.access.usedUpPrompt

    /** Shows the used-up dialog that's due, unless another is open; showing it records it for the period. */
    fun showUsedUpPrompt(block: AiBlock) {
        if (budgetPrompt.value == null) budgetPrompt.value = BudgetPrompt(block) {}
    }

    /**
     * The slim strip for automatic work that was blocked: a used-up month or week says what's next (Upgrade to Plus, or
     * when it resets); anything else, why.
     */
    private fun blockedBanner(block: AiBlock): ChatBanner {
        val strip = (block as? AiBlock.AllowanceUsedUp)?.let { usedUpStrip(it.access, canBuy) }
            ?: return ChatBanner(block.message.resolve(c.context), budget = block is AiBlock.Budget)
        return ChatBanner(strip.text.resolve(c.context), upgrade = strip.upgrade, note = strip.resets?.resolve(c.context))
    }

    /** "Turn on" on the strip. If it can't, the translation-is-off dialog says why and what else to do. */
    fun turnOnFromStrip() {
        turnOn.start()
        viewModelScope.launch {
            if (turnOn.state.first { it !is TurnOnUi.Starting } !is TurnOnUi.Failed) return@launch
            if (budgetPrompt.value == null) budgetPrompt.value = BudgetPrompt(AiBlock.NotSetUp) { autoTranslate() }
        }
    }

    // ---- compose -------------------------------------------------------------------------------

    fun onNativeChange(value: String) = compose.update {
        it.copy(native = value, nativeAi = false, stale = it.targetAi && it.target.isNotBlank(), readyToSend = false)
    }

    // Feedback stays up while the user revises (the card diffs the live draft against the correction);
    // it goes away when dismissed, applied, re-checked, replaced by a translation, or sent.
    fun onTargetChange(value: String) = compose.update {
        it.copy(target = value, targetAi = false, stale = false, readyToSend = false)
    }

    fun clearTarget() = compose.update { it.copy(target = "", targetAi = false, stale = false) }

    fun clearNative() = compose.update { it.copy(native = "", nativeAi = false, readyToSend = false) }

    fun addAttachments(uris: List<Uri>) {
        val resolver = c.context.contentResolver
        val picked = uris.map { OutgoingAttachment(it, resolver.getType(it) ?: "application/octet-stream") }
        compose.update { it.copy(attachments = (it.attachments + picked).distinctBy { a -> a.uri }.take(10)) }
    }

    fun removeAttachment(a: OutgoingAttachment) = compose.update { it.copy(attachments = it.attachments - a) }

    fun applyCorrection(text: String) = compose.update { it.copy(target = text, targetAi = true, stale = false, feedback = null) }

    /** Keeps the romanization under the practice-language box in step with its [text]. */
    private suspend fun updateReading(text: String, lang: Language?) {
        val r = lang?.romanization
        if (r == null || text.isBlank()) {
            compose.update { it.copy(reading = null, readingBusy = false) }
            return
        }
        val known = Scripts.local(text.trim(), r) ?: romanCache[text.trim()]
        if (known != null) {
            compose.update { it.copy(reading = text to known, readingBusy = false) }
            return
        }
        compose.update { it.copy(readingBusy = true) }
        // Typing pauses before asking the AI; text it just wrote is romanized at once.
        if (!compose.value.targetAi) delay(READING_DELAY_MS)
        val reading = romanizeDraft(text, lang)
        compose.update { it.copy(reading = reading?.let { v -> text to v }, readingBusy = false) }
    }

    /** [text]'s romanization from the device, the cache or the AI; null when it can't be had. */
    private suspend fun romanizeDraft(text: String, lang: Language): String? {
        val r = lang.romanization ?: return null
        val key = text.trim()
        Scripts.local(key, r)?.let { return it }
        romanCache[key]?.let { return it }
        return try {
            c.tutor.romanize(listOf("1" to key), lang, threadId).texts["1"]?.also { romanCache[key] = it }
        } catch (e: AiException) {
            null
        } catch (e: AiBlockedException) {
            null
        }
    }

    private fun rememberReading(text: String, romanized: String) {
        if (text.isNotBlank() && romanized.isNotBlank()) romanCache[text.trim()] = romanized.trim()
    }

    fun dismissFeedback() = compose.update { it.copy(feedback = null) }

    fun onAi(overrideBudget: Boolean = false) {
        val st = compose.value
        val eff = chat.value ?: return
        val s = settings.value ?: return
        when (st.aiMode) {
            AiMode.TRANSLATE -> runAi(Busy.TRANSLATE, { onAi(true) }) {
                val r = c.tutor.translate(listOf("1" to st.native.trim()), eff.target, contextLines(), threadId, Purpose.TRANSLATE_DRAFT, overrideBudget)
                val text = r.texts.getValue("1")
                // Someone who reads only the romanization gets the draft in it, characters if that fails.
                val romanized = if (s.scriptDisplay(eff.target) == ScriptDisplay.ROMANIZED) romanizeDraft(text, eff.target) else null
                compose.update { it.copy(target = romanized ?: text, targetAi = true, stale = false, feedback = null) }
            }
            AiMode.FEEDBACK -> runAi(Busy.FEEDBACK, { onAi(true) }) {
                val intended = st.native.takeIf { it.isNotBlank() && !st.nativeAi }
                val r = c.tutor.feedback(intended, st.target, eff.target, threadId, overrideBudget, s.scriptDisplay(eff.target))
                rememberReading(r.feedback.corrected, r.feedback.correctedRomanized)
                rememberReading(r.feedback.natural, r.feedback.naturalRomanized)
                compose.update { cur ->
                    val fillNative = (cur.native.isBlank() || cur.nativeAi) && r.feedback.translation.isNotBlank()
                    cur.copy(
                        feedback = r.feedback,
                        native = if (fillNative) r.feedback.translation else cur.native,
                        nativeAi = if (fillNative) true else cur.nativeAi,
                    )
                }
            }
            AiMode.EXPLAIN -> {
                val key = "draft:${(st.native + "|" + st.target + "|" + eff.target.code).hashCode()}"
                openExplanation(st.native.ifBlank { st.target }, st.target, eff.target, key, refresh = false, overrideBudget = overrideBudget)
            }
            AiMode.NONE -> Unit
        }
        if (s.native == eff.target) toast("Your native and practice languages are the same")
    }

    fun send(overrideBudget: Boolean = false) {
        val st = compose.value
        if (!st.canSend) return
        val eff = chat.value
        val s = settings.value
        val off = translationOff.value
        // To an emergency number, what's typed goes as it is: nothing waits on the AI or the plan.
        val emergency = recipients.value.any { EmergencyNumbers.isEmergency(c.context, it) }
        if (!emergency && st.needsNativeFirst(off) && eff != null && s != null) {
            // Friends get the native-language text, so prepare it first and let the user confirm.
            runAi(Busy.TRANSLATE, { send(true) }) {
                val r = c.tutor.translate(listOf("1" to st.target.trim()), s.native, contextLines(), threadId, Purpose.TRANSLATE_DRAFT, overrideBudget)
                compose.update { it.copy(native = r.texts.getValue("1"), nativeAi = true, readyToSend = true) }
            }
            return
        }
        compose.update { it.copy(busy = Busy.SEND) }
        viewModelScope.launch {
            try {
                // With translation off the box is sent as typed; there's no practice text to keep beside it.
                val targetText = st.target.takeIf { it.isNotBlank() && !st.stale && !off }
                val romanized = targetText?.let { st.reading?.takeIf { r -> r.first == st.target }?.second ?: romanCache[it.trim()] }
                // Stored before the message appears, so it never shows untranslated first.
                val text = if (emergency && st.native.isBlank()) st.target else st.native
                c.sender.sendToThread(threadId, text, st.attachments, replyTo = st.replyTo?.key) { key ->
                    if (targetText != null && eff != null) c.translations.storeSelf(key, threadId, eff.target, targetText, romanized)
                }
                if (!c.demo) Analytics.firstMessageSent(translated = targetText != null)
                compose.value = ComposeUi()
                c.dao.deleteDraft(threadId)
            } catch (e: Exception) {
                compose.update { it.copy(busy = null) }
                toast(sendError(e))
            }
        }
    }

    private fun sendError(e: Throwable, verb: String = "send"): String = when (e) {
        is AttachmentTooLargeException -> e.message.orEmpty()
        // Not connected, the phone silent: the transport's message says so in full.
        is TransportUnavailable -> e.message.orEmpty()
        else -> "Couldn't $verb: ${e.message}"
    }

    private fun runAi(busy: Busy, retry: () -> Unit, block: suspend () -> Unit) {
        if (compose.value.busy != null) return
        compose.update { it.copy(busy = busy) }
        viewModelScope.launch {
            try {
                block()
            } catch (e: AiBlockedException) {
                budgetPrompt.value = BudgetPrompt(e.block, retry)
            } catch (e: AiException) {
                toast(describe(e))
            } catch (e: NoSuchElementException) {
                toast(describe(AiException("The model returned no translation", AiException.Kind.OTHER)))
            } finally {
                compose.update { it.copy(busy = null) }
            }
        }
    }

    /** Earlier messages for a draft's translation, under neutral labels: no names or numbers. */
    private fun contextLines(): List<ContextLine> =
        PromptContext.lines(raw.value, recipients.value, settings.value?.contextMessages ?: AppSettings().contextMessages)

    /** Plain language outside BYOK: no keys, models or settings. */
    private fun describe(e: Throwable): String = AiMessages.describe(e, access.value).resolve(c.context)

    private fun toast(message: String?) {
        _toasts.tryEmit(message ?: "Something went wrong")
    }

    // ---- per-chat settings -----------------------------------------------------------------------

    /** Chat-settings writes go one at a time, in the order they were asked for: of two quick switches, the last stays. */
    private val chatWrites = Mutex()

    private fun updateChat(block: (ChatSettingsEntity) -> ChatSettingsEntity) {
        // Undispatched, so each write queues for the lock as it's asked for; the database work is off the main thread.
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            chatWrites.withLock {
                withContext(Dispatchers.IO) {
                    val cur = c.dao.chatSettings(threadId) ?: ChatSettingsEntity(threadId)
                    c.dao.upsertChatSettings(block(cur))
                }
            }
        }
    }

    /**
     * The top bar's switch, which shows its own state. Switching on translates the messages on screen as opening the
     * chat does: the change reaches [chat], whose collector calls [autoTranslate].
     */
    fun setAutoTranslate(value: Boolean?) = updateChat { it.copy(autoTranslate = value) }
    fun setChatLanguage(code: String?) = updateChat { it.copy(targetLang = code) }
    fun setChatBudget(usd: Double?) = updateChat { it.copy(monthlyBudgetUsd = usd) }
    fun setPinned(value: Boolean) = updateChat { it.copy(pinned = value) }
    fun setMuted(value: Boolean) = updateChat { it.copy(muted = value) }
    fun setChatName(value: String?) = updateChat { it.copy(name = value?.trim()?.takeIf(String::isNotEmpty)) }

    /** For every chat in the languages written with [r]. */
    fun setScriptDisplay(r: Romanization, value: ScriptDisplay) {
        viewModelScope.launch { c.settings.setScriptDisplay(r, value) }
    }

    fun deleteConversation(onDone: () -> Unit) {
        viewModelScope.launch {
            try {
                c.messaging.deleteThread(threadId)
            } catch (e: Exception) {
                toast(sendError(e, "delete"))
                return@launch
            }
            c.dao.deleteDraft(threadId)
            // Android can reuse a deleted thread's id; a new chat must not inherit this one's name or settings.
            c.dao.deleteChatSettings(threadId)
            onDone()
        }
    }

    override fun onCleared() {
        if (c.notifier.activeThreadId == threadId) c.notifier.activeThreadId = null
        readAloud.release()
        c.translations.leaveChat(threadId)
    }

    private companion object {
        const val PAGE = 150
        const val FIRST_SCREEN = 30
        const val RUN_GAP = 5 * 60_000L
        const val CODE_CHIP_MS = 60 * 60_000L
        /** How long to page back for a tapped quote's original before giving up. */
        const val FIND_QUOTED_MS = 8_000L
        /** A pause in typing this long asks for the draft's romanization. */
        const val READING_DELAY_MS = 900L
        /** Scrolling still this long asks for what's on screen. */
        const val SCROLL_SETTLE_MS = 150L
    }
}
