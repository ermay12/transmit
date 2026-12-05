package app.transmit.transport

import android.net.Uri
import app.transmit.data.db.ChatSettingsEntity
import app.transmit.data.db.DraftEntity
import app.transmit.data.db.TransmitDao
import app.transmit.messaging.Conversation
import app.transmit.messaging.Inbox
import app.transmit.messaging.Message
import app.transmit.messaging.Reactions
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.lang.reflect.Proxy

class ChatCarryOverTest {
    @Test
    fun peopleMatchHoweverTheirNumbersAreWritten() {
        assertEquals(CarryOverPlan.peopleKey(listOf("+1 (555) 000-1111", "5552223333")), CarryOverPlan.peopleKey(listOf("+15552223333", "555-000-1111")))
        assertNull(CarryOverPlan.peopleKey(emptyList()))
    }

    @Test
    fun eachChatGoesToTheNewestWithTheSamePeople() {
        val moves = CarryOverPlan.match(
            sources = mapOf(1L to "5550001111", 2L to "5550001111,5552223333", 3L to "5554445555"),
            targets = listOf(10_000_000_001L to "5550001111", 10_000_000_002L to "5550001111", 10_000_000_003L to "5550001111,5552223333"),
        )
        assertEquals(
            listOf(CarryOverPlan.Move(1, 10_000_000_001L), CarryOverPlan.Move(2, 10_000_000_003L)),
            moves,
        )
    }

    @Test
    fun aDraftIsKeptWhereItsNewer() {
        val old = DraftEntity(1, "hola", "", updatedAt = 100)
        assertEquals(old.copy(threadId = 9), CarryOverPlan.draft(old, null, 9))
        assertNull(CarryOverPlan.draft(old, DraftEntity(9, "newer", "", updatedAt = 200), 9))
        assertEquals(old.copy(threadId = 9), CarryOverPlan.draft(old, DraftEntity(9, "older", "", updatedAt = 50), 9))
    }

    @Test
    fun switchingModesCarriesSettingsNamesAndDrafts() = runTest {
        val dao = FakeDao()
        val store = MemoryStore()
        val carry = carryOver(store, dao) { 1_000L }
        val sms = FakeInbox(mapOf(1L to listOf("5550001111"), 2L to listOf("+15552223333", "+15554445555")))
        val rcs = FakeInbox(mapOf(10_000_000_007L to listOf("+15550001111"), 10_000_000_008L to listOf("5554445555", "5552223333")))

        // In SMS mode: a named, muted chat with a draft, and a group with a language of its own.
        dao.settings[1] = ChatSettingsEntity(1, name = "Mom", muted = true)
        dao.drafts[1] = DraftEntity(1, "see you", "", 10)
        dao.settings[2] = ChatSettingsEntity(2, targetLang = "fr")
        carry.arrive(TransportMode.SMS, sms, rcs, setOf(1, 2))
        carry.record(TransportMode.SMS, sms, setOf(1, 2))

        // The role went to Google Messages, so SMS can't be read any more; then RCS was paired.
        sms.readable = false
        carry.arrive(TransportMode.RCS, rcs, sms, setOf(1, 2))

        assertEquals(ChatSettingsEntity(10_000_000_007L, name = "Mom", muted = true), dao.settings[10_000_000_007L])
        assertEquals("fr", dao.settings[10_000_000_008L]?.targetLang)
        assertEquals("see you", dao.drafts[10_000_000_007L]?.native)
        assertNull(dao.drafts[1]) // moved, so it can't come back in SMS mode
        assertEquals(TransportMode.RCS, store.last)
    }

    @Test
    fun aChatTheNewModeDoesntListYetIsTriedAgainLater() = runTest {
        val dao = FakeDao()
        val store = MemoryStore().apply { last = TransportMode.SMS }
        var now = 0L
        val carry = carryOver(store, dao) { now }
        store.put(1, ChatCarryOver.Entry(TransportMode.SMS, "5550001111"))
        dao.settings[1] = ChatSettingsEntity(1, pinned = true)
        val rcs = FakeInbox(emptyMap())
        carry.arrive(TransportMode.RCS, rcs, FakeInbox(emptyMap(), readable = false), setOf(1))
        assertEquals(setOf(1L), store.pending)

        // Google Messages' list arrives.
        rcs.threads = mapOf(10_000_000_009L to listOf("+15550001111"))
        now = 60_000
        carry.arrive(TransportMode.RCS, rcs, FakeInbox(emptyMap(), readable = false), setOf(1))
        assertEquals(true, dao.settings[10_000_000_009L]?.pinned)
        assertEquals(emptySet<Long>(), store.pending)
    }

    @Test
    fun theFirstModeUsedCarriesNothing() = runTest {
        val dao = FakeDao()
        val store = MemoryStore()
        carryOver(store, dao).arrive(TransportMode.RCS, FakeInbox(emptyMap()), FakeInbox(emptyMap()), emptySet())
        assertEquals(TransportMode.RCS, store.last)
        assertEquals(0, dao.settings.size)
    }

    private class MemoryStore : ChatCarryOver.Store {
        val map = HashMap<Long, ChatCarryOver.Entry>()
        override fun entry(threadId: Long) = map[threadId]
        override fun entries() = map.toMap()
        override fun put(threadId: Long, entry: ChatCarryOver.Entry) {
            map[threadId] = entry
        }
        override var last: TransportMode? = null
        override var pendingFrom: TransportMode? = null
        override var pending: Set<Long> = emptySet()
        override var pendingUntil: Long = 0
    }

    private class FakeInbox(var threads: Map<Long, List<String>>, var readable: Boolean = true) : Inbox {
        override fun canRead() = readable
        override val changes: Flow<Unit> = emptyFlow()
        override suspend fun conversations(limit: Int) = threads.map { (id, people) ->
            Conversation(id, people, "", null, false, null, 0, false, 0, false)
        }
        override suspend fun groupPhotoForThread(threadId: Long): Uri? = null
        override suspend fun recipientsForThread(threadId: Long) = if (readable) threads[threadId].orEmpty() else emptyList()
        override suspend fun threadIdFor(recipients: Collection<String>): Long = error("not used")
        override suspend fun messages(threadId: Long, limit: Int, beforeMs: Long?): List<Message> = emptyList()
        override suspend fun message(key: String): Message? = null
        override fun requestOlder(threadId: Long) = false
        override suspend fun reactionTarget(threadId: Long, reactionDate: Long, r: Reactions.Parsed): Message? = null
        override suspend fun unreadIncoming(threadId: Long, limit: Int): List<Message> = emptyList()
        override suspend fun unreadThreadIds(): Set<Long> = emptySet()
        override suspend fun markThreadRead(threadId: Long) = Unit
        override suspend fun deleteMessage(m: Message) = Unit
        override suspend fun deleteThread(threadId: Long) = Unit
        override suspend fun download(m: Message) = Unit
        override fun simLabel(subId: Int): String? = null
    }

    /** The chat settings and drafts tables, in maps; nothing else is used. */
    private class FakeDao {
        val settings = HashMap<Long, ChatSettingsEntity>()
        val drafts = HashMap<Long, DraftEntity>()

        // Suspend functions take a continuation last and, not suspending, return their result.
        val dao = Proxy.newProxyInstance(TransmitDao::class.java.classLoader, arrayOf(TransmitDao::class.java)) { _, method, args ->
            when (method.name) {
                "chatSettings" -> settings[args[0] as Long]
                "upsertChatSettings" -> (args[0] as ChatSettingsEntity).let { settings[it.threadId] = it; Unit }
                "draft" -> drafts[args[0] as Long]
                "upsertDraft" -> (args[0] as DraftEntity).let { drafts[it.threadId] = it; Unit }
                "deleteDraft" -> { drafts.remove(args[0] as Long); Unit }
                else -> error("Unexpected ${method.name}")
            }
        } as TransmitDao
    }

    private fun carryOver(store: ChatCarryOver.Store, dao: FakeDao, now: () -> Long = { 0L }) = ChatCarryOver(store, dao.dao, now)
}
