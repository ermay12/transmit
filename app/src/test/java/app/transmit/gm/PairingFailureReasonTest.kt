package app.transmit.gm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    private fun refusal(code: Int, body: String) =
        GmHttpException(code, GmClient.decodeError("application/json+protobuf; charset=UTF-8", body.toByteArray()))

    private val noPermission = refusal(403, """[7,"The caller does not have permission"]""")
    private val botCheck = refusal(403, """[7,"The caller does not have permission",[["$TACHYON_ERROR",[49]]]]""")
    private val badSession = refusal(401, """[16,"Request had invalid authentication credentials."]""")

    @Test
    fun googlesRefusalsAreToldApart() {
        assertEquals("bot_check", pairingFailureReason(botCheck))
        assertEquals("account_not_allowed", pairingFailureReason(noPermission))
        assertEquals("account_not_allowed", pairingFailureReason(refusal(403, """[7,"The caller does not have permission",[["$TACHYON_ERROR",[12]]]]""")))
        assertEquals("signin_rejected", pairingFailureReason(badSession))
    }

    /** Trying a refused sign-in again only gets it refused again. */
    @Test
    fun aRefusedSignInNeedsANewOne() {
        assertTrue(pairingFailure(badSession).signInAgain)
        assertTrue(pairingFailure(noPermission).signInAgain)
        assertTrue(pairingFailure(GmHttpException(401, null)).signInAgain)
        assertEquals(3, listOf(badSession, noPermission, botCheck).map { pairingFailure(it).error }.distinct().size)
    }

    @Test
    fun otherFailuresKeepTheSignIn() {
        // The sign-in was fine: Google wants its bot check on top.
        assertFalse(pairingFailure(botCheck).signInAgain)
        assertFalse(pairingFailure(GmHttpException(500, null)).signInAgain)
        assertFalse(pairingFailure(PhoneNotRespondingException()).signInAgain)
        val emoji = pairingFailure(PairingException("wrong_emoji", "A different emoji was picked on the phone."), phones = 2)
        assertFalse(emoji.signInAgain)
        assertEquals("A different emoji was picked on the phone.", emoji.error)
        assertEquals(2, emoji.phones)
    }

    @Test
    fun errorDetailsOfAnotherShapeDontHideTheError() {
        val odd = GmClient.decodeError("application/json+protobuf", """[7,"The caller does not have permission",[["$TACHYON_ERROR","odd"]]]""".toByteArray())
        assertEquals(7L, odd?.type)
        assertEquals("account_not_allowed", pairingFailureReason(GmHttpException(403, odd)))
        assertNull(GmClient.decodeError("text/html", "<html>403</html>".toByteArray()))
        assertNull(GmClient.decodeError("application/json+protobuf", "not json".toByteArray()))
        assertNotEquals("bot_check", pairingFailureReason(GmHttpException(403, null)))
    }

    /** The log on the phone has to say which refusal it was. */
    @Test
    fun theMessageCarriesGooglesCode() {
        assertEquals("HTTP 403: 7 The caller does not have permission [49]", botCheck.message)
        assertEquals("HTTP 403: 7 The caller does not have permission", noPermission.message)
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

    private companion object {
        const val TACHYON_ERROR = "type.googleapis.com/google.internal.communications.instantmessaging.v1.TachyonError"
    }
}
