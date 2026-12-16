package app.transmit.access

import com.google.android.play.core.integrity.model.StandardIntegrityErrorCode.API_NOT_AVAILABLE
import com.google.android.play.core.integrity.model.StandardIntegrityErrorCode.CLIENT_TRANSIENT_ERROR
import com.google.android.play.core.integrity.model.StandardIntegrityErrorCode.GOOGLE_SERVER_UNAVAILABLE
import com.google.android.play.core.integrity.model.StandardIntegrityErrorCode.INTEGRITY_TOKEN_PROVIDER_INVALID
import com.google.android.play.core.integrity.model.StandardIntegrityErrorCode.NETWORK_ERROR
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** When a failed Play Integrity request is tried again, and what's reported when it never works. */
class PlayIntegrityTest {
    private class Failure(val code: Int?) : Exception()

    private val waits = mutableListOf<Long>()
    private val fresh = mutableListOf<Boolean>()

    /** Fails with each of [codes] in turn, then succeeds. */
    private fun ask(vararg codes: Int?): String = runBlocking {
        val left = codes.toMutableList()
        PlayIntegrity.retrying({ (it as Failure).code }, pause = { waits += it }) {
            fresh += it
            if (left.isEmpty()) "token" else throw Failure(left.removeAt(0))
        }
    }

    @Test
    fun theFirstTryUsesTheProviderThatIsReady() {
        assertEquals("token", ask())
        assertEquals(listOf(false), fresh)
    }

    @Test
    fun temporaryErrorsAreWaitedOut() {
        assertEquals("token", ask(CLIENT_TRANSIENT_ERROR, GOOGLE_SERVER_UNAVAILABLE))
        assertEquals(listOf(1_000L, 3_000L), waits)
        assertEquals(listOf(false, true, true), fresh)
    }

    @Test
    fun anExpiredProviderIsReplacedAtOnce() {
        assertEquals("token", ask(INTEGRITY_TOKEN_PROVIDER_INVALID))
        assertEquals(listOf(0L), waits)
    }

    @Test
    fun itGivesUpAndSaysWhichErrorItWas() {
        val temporary = assertThrows(AttestationException::class.java) { ask(*Array(9) { CLIENT_TRANSIENT_ERROR }) }
        assertEquals(3, fresh.size)
        assertEquals(AccessErrorCode.SERVICE, temporary.error.code)
        assertEquals("play_integrity_-18", temporary.error.cause)

        fresh.clear()
        val offline = assertThrows(AttestationException::class.java) { ask(*Array(9) { NETWORK_ERROR }) }
        assertEquals(2, fresh.size)
        assertEquals(AccessErrorCode.NETWORK, offline.error.code)
        assertEquals("play_integrity_-3", offline.error.cause)

        assertEquals("play_integrity_unknown", assertThrows(AttestationException::class.java) { ask(null, null) }.error.cause)
        assertEquals(AccessErrorCode.DEVICE_NOT_SUPPORTED, PlayIntegrity.errorFor(API_NOT_AVAILABLE).code)
    }

    @Test
    fun cancellingIsntAFailure() {
        assertThrows(CancellationException::class.java) {
            runBlocking { PlayIntegrity.retrying({ null }, pause = { waits += it }) { throw CancellationException() } }
        }
        assertEquals(emptyList<Long>(), waits)
    }
}
