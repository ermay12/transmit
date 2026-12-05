package app.transmit.transport

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import app.transmit.data.db.ChatSettingsEntity
import app.transmit.data.db.DraftEntity
import app.transmit.data.db.TransmitDao
import app.transmit.messaging.Inbox
import app.transmit.messaging.PhoneNumbers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Per-chat settings, drafts and chat names follow the user between SMS and RCS mode (docs/product/sms-mode.md, "On
 * pairing"). Each transport has its own thread ids, so a chat is matched by its people's phone numbers, best effort.
 *
 * The other mode can't always be read at the switch (losing the SMS role takes READ_SMS with it), so the people of
 * every chat with settings or a draft are noted while its transport is in use ([record]). Arriving in a mode ([arrive])
 * carries the last mode's chats over: settings and names are copied (the mode the user was just in wins), drafts are
 * moved (so one sent in the new mode can't come back in the old). Chats the new mode doesn't list yet (Google Messages
 * still syncing) are tried again as it changes, for [PENDING_MS].
 */
class ChatCarryOver(private val store: Store, private val dao: TransmitDao, private val now: () -> Long = System::currentTimeMillis) {
    private val lock = Mutex()

    /** Notes the people of [threadIds] that [inbox], the transport of [mode], knows and that aren't noted yet. */
    suspend fun record(mode: TransportMode, inbox: Inbox, threadIds: Collection<Long>) = lock.withLock {
        recordLocked(mode, inbox, threadIds)
    }

    private suspend fun recordLocked(mode: TransportMode, inbox: Inbox, threadIds: Collection<Long>) {
        if (!inbox.canRead()) return
        for (id in threadIds) {
            // Thread ids never overlap between the transports, so a noted chat is known; one this transport doesn't
            // know (the other's) isn't asked about again this process.
            if (store.entry(id) != null || "$mode:$id" in unknown) continue
            val people = runCatching { inbox.recipientsForThread(id) }.getOrDefault(emptyList())
            val key = CarryOverPlan.peopleKey(people)
            if (key == null) unknown += "$mode:$id" else store.put(id, Entry(mode, key))
        }
    }

    private val unknown = HashSet<String>()

    /**
     * [mode]'s transport, [inbox], is in use and has its conversations. If the user was last in the other mode,
     * [previous] (that mode's transport, which may still be readable) is noted first, then its chats are carried over.
     */
    suspend fun arrive(mode: TransportMode, inbox: Inbox, previous: Inbox, threadIds: Collection<Long>) = lock.withLock {
        if (!inbox.canRead()) return@withLock
        val last = store.last
        if (last == null) {
            store.last = mode
            return@withLock
        }
        val sources: Map<Long, String>
        if (last != mode) {
            recordLocked(last, previous, threadIds)
            sources = store.entries().filterValues { it.mode == last }.mapValues { it.value.people }
            store.pending = emptySet()
            store.pendingUntil = now() + PENDING_MS
            store.last = mode
            store.pendingFrom = last
        } else {
            // Chats the new mode didn't list at the switch, while there's still time.
            val waiting = store.pending
            if (waiting.isEmpty() || now() > store.pendingUntil) return@withLock
            val from = store.pendingFrom ?: return@withLock
            sources = store.entries().filter { (id, e) -> id in waiting && e.mode == from }.mapValues { it.value.people }
        }
        if (sources.isEmpty()) return@withLock
        val targets = runCatching { inbox.conversations() }.getOrElse {
            Log.w(TAG, "Couldn't list the conversations to carry chats over", it)
            store.pending = sources.keys
            return@withLock
        }.map { it.threadId to CarryOverPlan.peopleKey(it.recipients) }
        val moves = CarryOverPlan.match(sources, targets)
        for (m in moves) {
            runCatching { carry(m.from, m.to) }.onFailure { Log.w(TAG, "Carrying a chat over failed", it) }
            store.put(m.to, Entry(mode, sources.getValue(m.from)))
        }
        store.pending = sources.keys - moves.map { it.from }.toSet()
        if (moves.isNotEmpty()) Log.i(TAG, "Carried ${moves.size} chats from ${store.pendingFrom} to $mode")
    }

    private suspend fun carry(from: Long, to: Long) {
        dao.chatSettings(from)?.let { s -> dao.upsertChatSettings(CarryOverPlan.settings(s, to)) }
        val draft = dao.draft(from) ?: return
        CarryOverPlan.draft(draft, dao.draft(to), to)?.let { dao.upsertDraft(it) }
        dao.deleteDraft(from)
    }

    /** A chat's people, noted while [mode]'s transport could read them. */
    data class Entry(val mode: TransportMode, val people: String)

    /** Where the notes are kept. */
    interface Store {
        fun entry(threadId: Long): Entry?
        fun entries(): Map<Long, Entry>
        fun put(threadId: Long, entry: Entry)
        /** The mode the user was last in, with its conversations readable; null before the first. */
        var last: TransportMode?
        /** The mode chats are being carried from, and those not matched yet, until [pendingUntil]. */
        var pendingFrom: TransportMode?
        var pending: Set<Long>
        var pendingUntil: Long
    }

    /** In plain shared preferences, like the mode itself ([PrefsModeStore]). */
    class PrefsStore(context: Context) : Store {
        private val prefs: SharedPreferences = context.getSharedPreferences("chat_carryover", Context.MODE_PRIVATE)

        override fun entry(threadId: Long): Entry? = prefs.getString("$PREFIX$threadId", null)?.let(::parse)

        override fun entries(): Map<Long, Entry> = prefs.all.mapNotNull { (k, v) ->
            val id = k.takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX)?.toLongOrNull() ?: return@mapNotNull null
            (v as? String)?.let(::parse)?.let { id to it }
        }.toMap()

        override fun put(threadId: Long, entry: Entry) {
            prefs.edit().putString("$PREFIX$threadId", "${entry.mode.name}|${entry.people}").apply()
        }

        override var last: TransportMode?
            get() = mode(prefs.getString("last", null))
            set(value) = prefs.edit().putString("last", value?.name).apply()

        override var pendingFrom: TransportMode?
            get() = mode(prefs.getString("pending_from", null))
            set(value) = prefs.edit().putString("pending_from", value?.name).apply()

        override var pending: Set<Long>
            get() = prefs.getStringSet("pending", emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }.toSet()
            set(value) = prefs.edit().putStringSet("pending", value.map { it.toString() }.toSet()).apply()

        override var pendingUntil: Long
            get() = prefs.getLong("pending_until", 0)
            set(value) = prefs.edit().putLong("pending_until", value).apply()

        private fun parse(s: String): Entry? {
            val mode = mode(s.substringBefore('|')) ?: return null
            return Entry(mode, s.substringAfter('|').takeIf { it.isNotEmpty() } ?: return null)
        }

        private fun mode(name: String?) = TransportMode.entries.firstOrNull { it.name == name }

        private companion object {
            const val PREFIX = "t"
        }
    }

    companion object {
        private const val TAG = "ChatCarryOver"
        /** How long chats the new mode doesn't list yet are looked for. */
        const val PENDING_MS = 15 * 60_000L
    }
}

/** The pure rules of [ChatCarryOver]. */
object CarryOverPlan {
    /** A chat's people as one key: their numbers' [PhoneNumbers.matchKey]s, sorted. Null for a chat without any. */
    fun peopleKey(addresses: Collection<String>): String? =
        addresses.map(PhoneNumbers::matchKey).filter { it.isNotBlank() }.toSortedSet().joinToString(",").ifEmpty { null }

    data class Move(val from: Long, val to: Long)

    /**
     * Each of [sources] (thread id → people key) to the conversation of [targets] (newest first) with the same people:
     * the newest, where the new mode has more than one.
     */
    fun match(sources: Map<Long, String>, targets: List<Pair<Long, String?>>): List<Move> {
        val byPeople = LinkedHashMap<String, Long>()
        for ((id, key) in targets) if (key != null && key !in byPeople) byPeople[key] = id
        return sources.mapNotNull { (from, key) -> byPeople[key]?.takeIf { it != from }?.let { Move(from, it) } }
    }

    /** The settings of the chat left, for its counterpart [to]: the mode the user was just in wins. */
    fun settings(from: ChatSettingsEntity, to: Long): ChatSettingsEntity = from.copy(threadId = to)

    /** The draft left in the old mode, for [to], unless [to] has a newer one of its own. */
    fun draft(from: DraftEntity, existing: DraftEntity?, to: Long): DraftEntity? =
        if (existing != null && existing.updatedAt > from.updatedAt) null else from.copy(threadId = to)
}
