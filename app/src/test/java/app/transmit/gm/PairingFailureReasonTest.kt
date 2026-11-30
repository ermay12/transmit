package app.transmit.gm

import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** pairing_failed's reason is a fixed word, never an exception's message. */
class PairingFailureReasonTest {
    @Test
    fun knownFailuresKeepTheirReason() {
        assertEquals("no_phone", pairingFailureReason(PairingException("no_phone", "No phone is set up for Google account pairing.")))
        assertEquals("wrong_emoji", pairingFailureReason(PairingException("wrong_emoji", "A different emoji was picked on the phone.")))
    }

    @Test
    fun httpErrorsGiveTheirCode() {
        assertEquals("signin_rejected", pairingFailureReason(GmHttpException(401, null)))
        assertEquals("signin_rejected", pairingFailureReason(GmHttpException(403, null)))
        assertEquals("http_500", pairingFailureReason(GmHttpException(500, null)))
    }

    @Test
    fun networkAndUnknownFailures() {
        assertEquals("phone_silent", pairingFailureReason(PhoneNotRespondingException()))
        assertEquals("network", pairingFailureReason(UnknownHostException("instantmessaging-pa.googleapis.com")))
        assertEquals("network", pairingFailureReason(SocketTimeoutException("timeout")))
        // A message with server text in it stays on the phone.
        assertEquals("other", pairingFailureReason(GmException("Unexpected pairing message SERVER_INIT for someone@example.com")))
        assertEquals("other", pairingFailureReason(IllegalStateException("boom")))
    }
}
