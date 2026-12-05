package app.transmit.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

/**
 * The one queue automatic translation goes through (docs/product/sms-mode.md, "Translation"). Screens say what they
 * show, and this runs the most important work first, on a few workers, a batch at a time.
 *
 * - Every [Task] has a [Task.key] ("msgKey|lang", plus "|r" for a romanization or "|c" for characters). Work with the
 *   same key is queued and run once, however many sources want it.
 * - A source (the open chat, the inbox, a notification waiting for its message) says everything it wants, in the
 *   order it wants it, with each [set]; what it no longer names it no longer wants. A task's place is the best any
 *   source gives it: [Tier] first, then that source's order, then first come.
 * - Work no source wants any more is dropped, unless it has started: started work always finishes (its result is
 *   cached, and an AI call can't be taken back).
 * - A worker takes the first task and the next queued ones with the same [Task.batch], up to the first's
 *   [Task.limit], and runs them as one call.
 */
class TranslationScheduler<T : Any>(
    private val scope: CoroutineScope,
    private val workers: Int = WORKERS,
    private val run: suspend (List<T>) -> Unit,
) {
    /**
     * Who wants the work, most important first: the open chat's messages on screen; a notification's message, which
     * is posted once and soon out of date; the inbox's previews on screen; anything else (the demo's chats).
     */
    enum class Tier { CHAT, NOTIFICATION, INBOX, OTHER }

    data class Task<T>(val key: String, val batch: String, val limit: Int, val payload: T)

    private data class Rank(val tier: Int, val order: Int) : Comparable<Rank> {
        override fun compareTo(other: Rank) = compareValuesBy(this, other, Rank::tier, Rank::order)
    }

    private inner class Entry(var task: Task<T>, val seq: Long) {
        /** Source → the place it gives this task. Never empty while queued. */
        val holders = HashMap<String, Rank>()
        /** Completes when the task has run, or was dropped. */
        val done = CompletableDeferred<Unit>()
        fun rank(): Rank = holders.values.min()
    }

    private val lock = Any()
    private val queued = HashMap<String, Entry>()
    private val running = HashMap<String, CompletableDeferred<Unit>>()
    private var active = 0
    private var seq = 0L
    private val awaits = AtomicLong()
    private val order = compareBy<Entry>({ it.rank() }, { it.seq })

    /** [source] wants [tasks], most important first, and nothing else it asked for before. */
    fun set(source: String, tier: Tier, tasks: List<Task<T>>) {
        synchronized(lock) {
            hold(source, tier, tasks)
            startWorkers()
        }
    }

    /** [source] wants nothing any more: what only it wanted and hasn't started is dropped. */
    fun clear(source: String) = set(source, Tier.OTHER, emptyList())

    /** Queues [tasks] at [tier] and returns once each has run (or was already running and finished). */
    suspend fun await(tier: Tier, tasks: List<Task<T>>) {
        val source = "await#${awaits.incrementAndGet()}"
        val signals = synchronized(lock) {
            hold(source, tier, tasks).also { startWorkers() }
        }
        try {
            for (s in signals) s.await()
        } finally {
            // Given up on (a notification's time ran out): what only this wanted isn't run.
            clear(source)
        }
    }

    /** Keys waiting to start, the next to run first. */
    fun queuedKeys(): List<String> = synchronized(lock) { queued.values.sortedWith(order).map { it.task.key } }

    /** Keys being worked on now. */
    fun runningKeys(): Set<String> = synchronized(lock) { running.keys.toSet() }

    /** Under [lock]. [source] wants [tasks] and nothing else; returns each one's done signal, queued or running. */
    private fun hold(source: String, tier: Tier, tasks: List<Task<T>>): List<CompletableDeferred<Unit>> {
        val wanted = HashSet<String>()
        val signals = ArrayList<CompletableDeferred<Unit>>()
        tasks.forEachIndexed { i, task ->
            if (!wanted.add(task.key)) return@forEachIndexed
            running[task.key]?.let {
                signals += it
                return@forEachIndexed
            }
            val e = queued.getOrPut(task.key) { Entry(task, seq++) }
            // The latest asker knows the most about it (a chat's newest list, say).
            e.task = task
            e.holders[source] = Rank(tier.ordinal, i)
            signals += e.done
        }
        val it = queued.values.iterator()
        while (it.hasNext()) {
            val e = it.next()
            if (e.task.key in wanted || e.holders.remove(source) == null || e.holders.isNotEmpty()) continue
            it.remove()
            e.done.complete(Unit)
        }
        return signals
    }

    /** Under [lock]: the next batch, moved from queued to running. */
    private fun takeBatch(): List<Entry>? {
        val first = queued.values.minWithOrNull(order) ?: return null
        val mates = queued.values.filter { it !== first && it.task.batch == first.task.batch }.sortedWith(order)
        val batch = listOf(first) + mates.take(first.task.limit - 1)
        for (e in batch) {
            queued.remove(e.task.key)
            running[e.task.key] = e.done
        }
        return batch
    }

    /** Under [lock]: enough workers for what's queued, up to [workers]. One finding nothing left simply ends. */
    private fun startWorkers() {
        if (!scope.isActive) return
        repeat(minOf(workers - active, queued.size).coerceAtLeast(0)) {
            active++
            scope.launch { work() }.invokeOnCompletion {
                synchronized(lock) {
                    active--
                    // Work queued as this one was finding none left.
                    startWorkers()
                }
            }
        }
    }

    private suspend fun work() {
        while (true) {
            val batch = synchronized(lock) { takeBatch() } ?: return
            try {
                run(batch.map { it.task.payload })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The runner reports its own problems; the next batch still runs.
            } finally {
                synchronized(lock) {
                    for (entry in batch) {
                        running.remove(entry.task.key)
                        entry.done.complete(Unit)
                    }
                }
            }
        }
    }

    companion object {
        const val WORKERS = 3
    }
}
