package app.transmit.ui.chat

import app.transmit.messaging.DeliveryStatus
import app.transmit.messaging.Message
import app.transmit.messaging.MessageKind
import org.junit.Assert.assertEquals
import org.junit.Test

/** Details' status line names an error only for a message that failed. */
class DetailsStatusTest {
    private fun message(status: DeliveryStatus, errorCode: Int, outgoing: Boolean = true) = Message(
        key = "s1-1", id = 1, kind = MessageKind.SMS, threadId = 1, sender = null, recipients = emptyList(), body = "Hi",
        date = 1, dateSent = 1, outgoing = outgoing, status = status, read = true, subId = 1, errorCode = errorCode,
    )

    @Test
    fun aReceivedTextWithAStoredCodeHasNoError() {
        assertEquals("Received", detailsStatus(message(DeliveryStatus.RECEIVED, -1, outgoing = false)))
        assertEquals("Sent", detailsStatus(message(DeliveryStatus.SENT, 5)))
    }

    @Test
    fun aFailedMessageNamesItsError() {
        assertEquals("Failed (error 21)", detailsStatus(message(DeliveryStatus.FAILED, 21)))
        assertEquals("Failed", detailsStatus(message(DeliveryStatus.FAILED, 0)))
    }
}
