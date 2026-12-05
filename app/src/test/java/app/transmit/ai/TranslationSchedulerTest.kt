package app.transmit.ai

import app.transmit.ai.TranslationScheduler.Tier
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The one queue automatic translation goes through: the open chat's messages before notifications' messages before
 * the inbox's previews before anything else, each source in its own order; one run per key; a new picture from a source re-orders its work and
 * drops what it no longer shows (unless started); a few workers at a time, a batch each.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TranslationSchedulerTest {
    /** A scheduler whose work records what ran; with [blocking], each batch waits for [release] of its first key. */
    private class Harness(scope: CoroutineScope, workers: Int, private val blocking: Boolean) {
        val ran = mutableListOf<List<String>>()
        var running = 0
        var most = 0
        private val gates = HashMap<String, CompletableDeferred<Unit>>()
        val scheduler = TranslationScheduler<String>(scope, workers) { batch ->
            ran += batch
            running++
            most = maxOf(most, running)
            try {
                if (blocking) gate(batch.first()).await()
            } finally {
                running--
            }
        }

        private fun gate(key: String) = gates.getOrPut(key) { CompletableDeferred() }

        fun release(vararg keys: String) = keys.forEach { gate(it).complete(Unit) }

        val order get() = ran.flatten()
    }

    private fun task(key: String, batch: String = key, limit: Int = 1) = TranslationScheduler.Task(key, batch, limit, key)

    private fun tasks(vararg keys: String) = keys.map { task(it) }

    private fun TestScope.harness(workers: Int = 1, blocking: Boolean = false) = Harness(backgroundScope, workers, blocking)

    @Test
    fun theOpenChatComesFirstThenNotificationsThenTheInboxThenAnythingElse() = runTest {
        val h = harness(workers = 1, blocking = true)
        h.scheduler.set("busy", Tier.CHAT, tasks("busy"))
        runCurrent()
        h.scheduler.set("background", Tier.OTHER, tasks("o1"))
        h.scheduler.set("inbox", Tier.INBOX, tasks("i1", "i2"))
        val notified = launch { h.scheduler.await(Tier.NOTIFICATION, tasks("n1")) }
        runCurrent()
        h.scheduler.set("chat:1", Tier.CHAT, tasks("c1", "c2"))
        // A notification is posted once, so its message goes ahead of the inbox's previews, but not of the open chat.
        assertEquals(listOf("c1", "c2", "n1", "i1", "i2", "o1"), h.scheduler.queuedKeys())
        h.release("busy", "c1", "c2", "n1", "i1", "i2", "o1")
        runCurrent()
        assertEquals(listOf("busy", "c1", "c2", "n1", "i1", "i2", "o1"), h.order)
        assertTrue(notified.isCompleted)
    }

    @Test
    fun eachSourcesWorkRunsInItsOrder() = runTest {
        val h = harness()
        h.scheduler.set("chat:1", Tier.CHAT, tasks("g12|es", "g11|es", "g10|es"))
        runCurrent()
        assertEquals(listOf("g12|es", "g11|es", "g10|es"), h.order)
    }

    @Test
    fun aBatchTakesTheNextOfItsKindUpToItsLimit() = runTest {
        val h = harness()
        val chat = (1..5).map { task("m$it", batch = "t|1|es", limit = 3) }
        // A romanization between them is another kind: it waits for its own call.
        h.scheduler.set("chat:1", Tier.CHAT, listOf(chat[0], task("m9|r", batch = "r|1|es", limit = 12)) + chat.drop(1))
        runCurrent()
        assertEquals(listOf(listOf("m1", "m2", "m3"), listOf("m9|r"), listOf("m4", "m5")), h.ran)
    }

    @Test
    fun aBatchIsFilledByPriorityNotByWhenItWasAsked() = runTest {
        val h = harness(blocking = true)
        h.scheduler.set("busy", Tier.CHAT, tasks("busy"))
        runCurrent()
        // The inbox asked first, but the chat's messages lead the batch; the inbox's of the same chat fill it.
        h.scheduler.set("inbox", Tier.INBOX, listOf(task("p", batch = "t|1|es", limit = 3)))
        h.scheduler.set("chat:1", Tier.CHAT, listOf(task("c1", batch = "t|1|es", limit = 3), task("c2", batch = "t|1|es", limit = 3)))
        h.release("busy", "c1")
        runCurrent()
        assertEquals(listOf(listOf("busy"), listOf("c1", "c2", "p")), h.ran)
    }

    @Test
    fun workSeveralSourcesWantRunsOnce() = runTest {
        val h = harness()
        h.scheduler.set("inbox", Tier.INBOX, tasks("g5|es"))
        h.scheduler.set("chat:1", Tier.CHAT, tasks("g5|es", "g4|es"))
        h.scheduler.set("chat:1", Tier.CHAT, tasks("g5|es", "g4|es"))
        runCurrent()
        assertEquals(listOf("g5|es", "g4|es"), h.order)
    }

    @Test
    fun workAlreadyRunningIsntQueuedAgain() = runTest {
        val h = harness(workers = 1, blocking = true)
        h.scheduler.set("chat:1", Tier.CHAT, tasks("a", "b"))
        runCurrent()
        assertEquals(setOf("a"), h.scheduler.runningKeys())
        // The list scrolled a little: "a" is on its way, so only "b" and the new "c" wait.
        h.scheduler.set("chat:1", Tier.CHAT, tasks("c", "a", "b"))
        assertEquals(listOf("c", "b"), h.scheduler.queuedKeys())
        h.release("a", "b", "c")
        runCurrent()
        assertEquals(listOf("a", "c", "b"), h.order)
    }

    @Test
    fun aNewPictureReordersTheWork() = runTest {
        val h = harness(workers = 1, blocking = true)
        h.scheduler.set("busy", Tier.CHAT, tasks("busy"))
        runCurrent()
        h.scheduler.set("chat:1", Tier.CHAT, tasks("a", "b", "c"))
        assertEquals(listOf("a", "b", "c"), h.scheduler.queuedKeys())
        h.scheduler.set("chat:1", Tier.CHAT, tasks("c", "b", "a"))
        assertEquals(listOf("c", "b", "a"), h.scheduler.queuedKeys())
        // A preview that the open chat now shows moves up with the chat.
        h.scheduler.set("inbox", Tier.INBOX, tasks("p", "q"))
        h.scheduler.set("chat:1", Tier.CHAT, tasks("c", "b", "a", "q"))
        assertEquals(listOf("c", "b", "a", "q", "p"), h.scheduler.queuedKeys())
        h.release("busy", "a", "b", "c", "p", "q")
        runCurrent()
        assertEquals(listOf("busy", "c", "b", "a", "q", "p"), h.order)
    }

    @Test
    fun whatScrolledAwayIsDroppedUnlessItStarted() = runTest {
        val h = harness(workers = 1, blocking = true)
        h.scheduler.set("chat:1", Tier.CHAT, tasks("a", "b", "c", "d"))
        runCurrent()
        assertEquals(setOf("a"), h.scheduler.runningKeys())
        // Far up the chat now: "b" and "c" are gone, "a" keeps going.
        h.scheduler.set("chat:1", Tier.CHAT, tasks("d", "x"))
        assertEquals(listOf("d", "x"), h.scheduler.queuedKeys())
        h.release("a", "d", "x")
        runCurrent()
        assertEquals(listOf("a", "d", "x"), h.order)
    }

    @Test
    fun leavingAScreenDropsWhatOnlyItWanted() = runTest {
        val h = harness(workers = 1, blocking = true)
        h.scheduler.set("busy", Tier.CHAT, tasks("busy"))
        runCurrent()
        h.scheduler.set("inbox", Tier.INBOX, tasks("p1", "p2", "shared"))
        h.scheduler.set("background", Tier.OTHER, tasks("shared"))
        h.scheduler.clear("inbox")
        // Something else still wants "shared": it stays, in that source's place.
        assertEquals(listOf("shared"), h.scheduler.queuedKeys())
        h.release("busy", "shared")
        runCurrent()
        assertEquals(listOf("busy", "shared"), h.order)
    }

    @Test
    fun noMoreThanTheWorkersRunAtOnce() = runTest {
        val h = harness(workers = 3, blocking = true)
        val keys = (1..10).map { "k$it" }
        h.scheduler.set("chat:1", Tier.CHAT, keys.map { task(it) })
        runCurrent()
        assertEquals(setOf("k1", "k2", "k3"), h.scheduler.runningKeys())
        assertEquals(keys.drop(3), h.scheduler.queuedKeys())
        h.release("k2")
        runCurrent()
        // The free worker takes the next in line.
        assertEquals(setOf("k1", "k3", "k4"), h.scheduler.runningKeys())
        h.release(*keys.toTypedArray())
        runCurrent()
        assertEquals(3, h.most)
        assertEquals(keys.toSet(), h.order.toSet())
        assertEquals(10, h.order.size)
        assertTrue(h.scheduler.queuedKeys().isEmpty() && h.scheduler.runningKeys().isEmpty())
    }

    @Test
    fun aNotificationWaitsForItsMessage() = runTest {
        val h = harness(workers = 1, blocking = true)
        var done = false
        launch {
            h.scheduler.await(Tier.NOTIFICATION, tasks("g7|es"))
            done = true
        }
        runCurrent()
        assertEquals(setOf("g7|es"), h.scheduler.runningKeys())
        assertFalse(done)
        h.release("g7|es")
        runCurrent()
        assertTrue(done)
    }

    @Test
    fun aNotificationForAMessageAlreadyOnItsWayWaitsForThatOne() = runTest {
        val h = harness(workers = 1, blocking = true)
        h.scheduler.set("inbox", Tier.INBOX, tasks("g7|es"))
        runCurrent()
        var done = false
        launch {
            h.scheduler.await(Tier.NOTIFICATION, tasks("g7|es"))
            done = true
        }
        runCurrent()
        assertFalse(done)
        h.release("g7|es")
        runCurrent()
        assertTrue(done)
        // Asked for twice, run once.
        assertEquals(listOf("g7|es"), h.order)
    }

    @Test
    fun aNotificationKeepsItsMessageQueuedWhenTheInboxScrollsAway() = runTest {
        val h = harness(workers = 1, blocking = true)
        h.scheduler.set("busy", Tier.CHAT, tasks("busy"))
        runCurrent()
        h.scheduler.set("inbox", Tier.INBOX, tasks("g7|es"))
        val waiting = launch { h.scheduler.await(Tier.NOTIFICATION, tasks("g7|es")) }
        runCurrent()
        h.scheduler.clear("inbox")
        assertEquals(listOf("g7|es"), h.scheduler.queuedKeys())
        // Given up on (its time ran out): nothing wants it any more.
        waiting.cancel()
        runCurrent()
        assertTrue(h.scheduler.queuedKeys().isEmpty())
        h.release("busy")
        runCurrent()
        assertEquals(listOf("busy"), h.order)
    }

    @Test
    fun aFailingBatchDoesntStopTheRest() = runTest {
        val ran = mutableListOf<String>()
        val scheduler = TranslationScheduler<String>(backgroundScope, workers = 1) { batch ->
            ran += batch
            if ("bad" in batch) throw IllegalStateException("no")
        }
        scheduler.set("chat:1", Tier.CHAT, tasks("bad", "good"))
        runCurrent()
        assertEquals(listOf("bad", "good"), ran)
    }
}
