package app.transmit.gm

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * The step that makes a connection usable for sending (telling the phone to send updates here) is tried until it
 * works: one failure used to leave the bridge Connecting, so every send said "Not connected", until a restart.
 */
class RetryUntilSuccessTest {
    @Test
    fun aFailureIsTriedAgainAfterItsWait() = runTest {
        var tries = 0
        val failures = mutableListOf<Exception>()
        val result = retryUntilSuccess(listOf(2_000L, 5_000L), onFailure = { failures += it }) {
            if (++tries < 3) throw IOException("network blocked") else "ready"
        }
        assertEquals("ready", result)
        assertEquals(3, tries)
        assertEquals(2, failures.size)
        assertEquals(7_000, currentTime)
    }

    @Test
    fun theLastWaitRepeats() = runTest {
        var tries = 0
        retryUntilSuccess(listOf(1_000L, 10_000L), onFailure = {}) {
            if (++tries < 5) throw IOException("down")
        }
        assertEquals(1_000L + 10_000 + 10_000 + 10_000, currentTime)
    }

    @Test
    fun aSuccessAtOnceDoesntWait() = runTest {
        var failed = false
        retryUntilSuccess(listOf(60_000L), onFailure = { failed = true }) { }
        assertEquals(0, currentTime)
        assertTrue(!failed)
    }

    @Test
    fun cancellingTheConnectionStopsTheRetries() = runTest {
        var tries = 0
        val job = launch {
            retryUntilSuccess(listOf(5_000L), onFailure = {}) {
                tries++
                throw IOException("down")
            }
        }
        advanceTimeBy(12_000)
        runCurrent()
        job.cancel()
        advanceTimeBy(60_000)
        runCurrent()
        assertTrue(job.isCancelled)
        assertEquals(3, tries)
    }

    @Test
    fun aCancelledAttemptIsntCountedAsAFailure() = runTest {
        var failures = 0
        val job = launch {
            retryUntilSuccess(listOf(5_000L), onFailure = { failures++ }) { throw CancellationException("closed") }
        }
        runCurrent()
        assertTrue(job.isCancelled)
        assertEquals(0, failures)
    }
}
