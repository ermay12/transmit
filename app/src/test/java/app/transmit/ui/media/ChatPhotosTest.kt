package app.transmit.ui.media

import android.net.TestUri
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import app.transmit.messaging.Attachment
import app.transmit.messaging.DeliveryStatus
import app.transmit.messaging.Message
import app.transmit.messaging.MessageKind
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatPhotosTest {
    private fun file(part: Long, type: String = "image/jpeg", pending: Boolean = false, version: String = "") =
        Attachment(part, TestUri("content://media/$part$version"), type, null, pending)

    private fun message(key: String, date: Long, vararg files: Attachment) = Message(
        key = key, id = date, kind = MessageKind.RCS, threadId = 1, sender = "+15555550142", recipients = emptyList(),
        body = "", date = date, dateSent = date, outgoing = false, status = DeliveryStatus.RECEIVED, read = true, subId = 0,
        attachments = files.toList(),
    )

    /** What's cached for a chat, newest first, and the phone it can ask for older messages. */
    private class Chat(var messages: List<Message>) {
        val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
        var asked = 0
        var older: () -> Boolean = { false }

        fun add(vararg more: Message) {
            messages = messages + more
            changes.tryEmit(Unit)
        }
    }

    private fun TestScope.photos(chat: Chat) =
        ChatPhotos({ chat.messages }, chat.changes, { chat.asked++; chat.older() }, StandardTestDispatcher(testScheduler))

    private fun ids(list: List<ChatPhoto>) = list.map { it.id }

    @Test
    fun photosGoFromTheOldestToTheNewest() {
        val messages = listOf(message("g3", 3, file(0)), message("g2", 2), message("g1", 1, file(0), file(1)))
        // The photos of one message keep the order they were sent in.
        assertEquals(listOf("g1/0", "g1/1", "g3/0"), ids(photosOf(messages)))
    }

    @Test
    fun onlyPhotosThatAreHereCount() {
        val messages = listOf(
            message("g2", 2, file(0, "video/mp4"), file(1, "image/png"), file(2, "audio/amr")),
            message("g1", 1, file(0, pending = true), file(1, "text/x-vcard")),
        )
        assertEquals(listOf("g2/1"), ids(photosOf(messages)))
    }

    @Test
    fun theFullFileReplacingAThumbnailIsTheSamePhoto() {
        val before = photosOf(listOf(message("g1", 1, file(0, version = "?v=thumb")))).single()
        val after = photosOf(listOf(message("g1", 1, file(0, version = "?v=full")))).single()
        assertEquals(before.id, after.id)
        assertFalse(before == after)
    }

    @Test
    fun aPhotoThatArrivesWhileLookingJoinsTheEnd() = runTest {
        val chat = Chat(listOf(message("g1", 1, file(0))))
        val seen = mutableListOf<List<String>>()
        backgroundScope.launch { photos(chat).all().collect { seen += ids(it) } }
        runCurrent()
        chat.messages = listOf(message("g2", 2, file(0))) + chat.messages
        chat.changes.tryEmit(Unit)
        runCurrent()
        // A message without one changes nothing.
        chat.messages = listOf(message("g3", 3)) + chat.messages
        chat.changes.tryEmit(Unit)
        runCurrent()
        assertEquals(listOf(listOf("g1/0"), listOf("g1/0", "g2/0")), seen)
    }

    @Test
    fun lookingBackStopsAtTheFirstPageWithAPhoto() = runTest {
        val chat = Chat(listOf(message("g9", 9, file(0))))
        val pages = ArrayDeque(listOf(message("g8", 8), message("g7", 7, file(0)), message("g6", 6, file(0))))
        chat.older = { backgroundScope.launch { chat.add(pages.removeFirst()) }; true }
        val looking = launch { photos(chat).lookFurtherBack() }
        runCurrent()
        assertTrue(looking.isCompleted)
        assertEquals(2, chat.asked)
        assertEquals(listOf("g7/0", "g9/0"), ids(photosOf(chat.messages)))
    }

    @Test
    fun lookingBackIsBounded() = runTest {
        // A long chat without another photo: a few pages, not all of it.
        val chat = Chat(listOf(message("g99", 99, file(0))))
        var next = 98L
        chat.older = { backgroundScope.launch { chat.add(message("g$next", next--)) }; true }
        val looking = launch { photos(chat).lookFurtherBack() }
        runCurrent()
        assertTrue(looking.isCompleted)
        assertEquals(ChatPhotos.LOOK_BACK_PAGES, chat.asked)

        // The start of the chat, or no connection: asked once. A page that never comes ends it too.
        val start = Chat(listOf(message("g1", 1, file(0))))
        photos(start).lookFurtherBack()
        assertEquals(1, start.asked)
        val stuck = Chat(listOf(message("g1", 1, file(0)))).apply { older = { true } }
        val waiting = launch { photos(stuck).lookFurtherBack() }
        advanceTimeBy(ChatPhotos.PAGE_MS + 1)
        runCurrent()
        assertTrue(waiting.isCompleted)
        assertEquals(1, stuck.asked)
    }

    @Test
    fun zoomStaysWithinItsLimitsAndThePhotoOnScreen() {
        val size = IntSize(1000, 2000)
        val zoom = PhotoZoom()
        zoom.transform(Offset(300f, 300f), 1f, size)
        assertEquals("not zoomed in, nothing moves", Offset.Zero, zoom.offset)
        assertFalse(zoom.zoomed)

        zoom.transform(Offset(5_000f, -5_000f), 2f, size)
        assertTrue(zoom.zoomed)
        assertEquals(Offset(500f, -1_000f), zoom.offset)
        zoom.transform(Offset.Zero, 100f, size)
        assertEquals(PhotoZoom.MAX, zoom.scale)
        zoom.transform(Offset.Zero, 0.001f, size)
        assertEquals(1f, zoom.scale)
        assertEquals(Offset.Zero, zoom.offset)

        zoom.toggle()
        assertEquals(PhotoZoom.DOUBLE_TAP, zoom.scale)
        zoom.toggle()
        assertFalse(zoom.zoomed)
    }
}
