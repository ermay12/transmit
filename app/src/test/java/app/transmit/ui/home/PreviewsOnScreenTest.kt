package app.transmit.ui.home

import app.transmit.ai.TranslationManager.Preview
import app.transmit.messaging.Conversation
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Which inbox previews are translated: those of the rows on screen, top first, then a few rows below and above, as
 * the user scrolls; before the list has been laid out, the first screenful. Translated ones aren't asked for again,
 * and a reaction's preview is the message it reacts to.
 */
class PreviewsOnScreenTest {
    private fun row(id: Long, snippet: String = "See you at seven", translated: Boolean = false) = ConversationUi(
        conversation = Conversation(
            threadId = id, recipients = listOf("+155555501${id.toString().padStart(2, '0')}"), snippet = snippet, snippetKey = "g$id",
            snippetOutgoing = false, date = 1_000_000L - id, unread = false, messageCount = 0, hasAttachment = false,
        ),
        people = emptyList(), title = "Chat $id", snippet = snippet, snippetTranslated = translated,
        pinned = false, muted = false, archived = false, draft = null,
    )

    /** Thirty chats, as the inbox lists them. */
    private val rows = (1L..30L).map { row(it) }

    private fun previews(vararg ids: Long) = ids.map { Preview(it, "g$it") }

    private fun range(ids: LongProgression) = ids.map { Preview(it, "g$it") }

    @Test
    fun beforeTheListIsLaidOutTheFirstScreenfulIsTranslatedTopFirst() {
        assertEquals(range(1L..(FIRST_ROWS + ROW_MARGIN).toLong()), previewsOnScreen(rows, null, emptyMap()))
    }

    @Test
    fun theRowsOnScreenComeFirstTopFirstThenTheRowsBelowThenAbove() {
        val onScreen = (14L..22L).toList()
        assertEquals(range(14L..22L) + range(23L..27L) + range(13L downTo 9L), previewsOnScreen(rows, onScreen, emptyMap()))
        // At the end of the list: what's on screen, then the rows just above.
        assertEquals(previews(29, 30) + range(28L downTo 24L), previewsOnScreen(rows, listOf(29L, 30L), emptyMap()))
    }

    @Test
    fun rowsFarFromTheScreenAreLeftOut() {
        val asked = previewsOnScreen(rows, listOf(14L, 15L), emptyMap()).map { it.threadId }.toSet()
        assertEquals((9L..20L).toSet(), asked)
    }

    @Test
    fun translatedPreviewsAreLeftOut() {
        val list = rows.map { if (it.threadId % 2 == 0L) it.copy(snippetTranslated = true) else it }
        assertEquals(previews(1, 3, 5, 7, 9, 11), previewsOnScreen(list, (1L..6L).toList(), emptyMap()))
    }

    @Test
    fun nothingOnScreenTranslatesNothing() {
        // Home is behind a chat: none of its previews are asked for.
        assertEquals(emptyList<Preview>(), previewsOnScreen(rows, emptyList(), emptyMap()))
        // A row that left the list (archived, deleted) is skipped.
        assertEquals(previews(2) + range(3L..7L) + previews(1), previewsOnScreen(rows, listOf(99L, 2L), emptyMap()))
    }

    @Test
    fun aReactionsPreviewIsTheMessageItReactsTo() {
        val list = listOf(row(1, snippet = "Loved “See you at seven”"), row(2))
        // Not found yet: left until it is.
        assertEquals(previews(2), previewsOnScreen(list, listOf(1L, 2L), emptyMap()))
        assertEquals(listOf(Preview(1, "g0"), Preview(2, "g2")), previewsOnScreen(list, listOf(1L, 2L), mapOf("g1" to "g0")))
    }
}
