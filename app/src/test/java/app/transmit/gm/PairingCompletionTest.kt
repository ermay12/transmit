package app.transmit.gm

import app.transmit.gm.proto.Device
import com.google.protobuf.ByteString
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Only a pairing the phone knows is saved. During Google-account pairing the credentials look paired as soon as Google
 * answers the sign-in, before the user picks the emoji, and a cookie update then saved keys the phone never accepted.
 */
class PairingCompletionTest {
    private fun signedIn() = GmAuth.fresh().apply {
        browser = Device.newBuilder().setSourceID("browser").build()
        mobile = Device.newBuilder().setSourceID("mobile").build()
        tachyonToken = ByteString.copyFromUtf8("token")
    }

    @Test
    fun aQrPairingIsCompleteOnceThePhoneScanned() {
        assertTrue(signedIn().isComplete)
    }

    @Test
    fun aGooglePairingWaitingForTheEmojiIsntComplete() {
        val auth = signedIn().apply { destRegId = "phone" }
        assertTrue(auth.isPaired)
        assertFalse(auth.isComplete)
    }

    @Test
    fun aGooglePairingIsCompleteOnceThePhoneConfirmed() {
        val auth = signedIn().apply { destRegId = "phone"; pairingId = "attempt" }
        assertTrue(auth.isComplete)
        // And it stays complete when loaded back from storage.
        assertTrue(GmAuth.fromProto(auth.toProto()).isComplete)
    }

    @Test
    fun nothingIsCompleteBeforeGoogleAnswers() {
        assertFalse(GmAuth.fresh().isComplete)
        assertFalse(GmAuth.fresh().apply { destRegId = "phone"; pairingId = "attempt" }.isComplete)
    }
}
