package app.transmit.ui.chat

import app.transmit.data.Languages
import app.transmit.data.ScriptDisplay
import app.transmit.data.db.TranslationEntity
import app.transmit.data.db.TranslationOrigin
import app.transmit.data.db.shown
import app.transmit.data.db.shownWithReading
import app.transmit.messaging.DeliveryStatus
import app.transmit.messaging.Message
import app.transmit.messaging.MessageKind
import app.transmit.speech.Spoken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageUiTest {
    private val message = Message(
        key = "g1", id = 1, kind = MessageKind.RCS, threadId = 1, sender = "+15551234567", recipients = emptyList(),
        body = "Are you coming tonight?", date = 0, dateSent = 0, outgoing = false, status = DeliveryStatus.RECEIVED, read = true, subId = 0,
    )

    private fun translation(romanized: String?) = TranslationEntity(
        "g1", "zh-Hans", 1, 0, "你今晚来吗？", TranslationOrigin.AI, null, 0.0, 0, 0, 0, romanized,
    )

    private fun item(script: ScriptDisplay?, romanized: String? = "Nǐ jīnwǎn lái ma?", showRoman: Boolean = false, showOriginal: Boolean = false, failed: Boolean = false) =
        MessageUi(
            message = message, reactions = emptyList(), translation = translation(romanized), showOriginal = showOriginal,
            firstInRun = true, lastInRun = true, newDay = false, translatable = true, awaiting = false,
            script = script, showRoman = showRoman, romanFailed = failed,
        )

    @Test
    fun bothShowsTheRomanizationUnderTheCharacters() {
        val i = item(ScriptDisplay.BOTH)
        assertEquals("你今晚来吗？", i.displayText)
        assertEquals("Nǐ jīnwǎn lái ma?", i.subtext)
        assertFalse(i.romanizesOnSight)
        // On its way: a placeholder line, and a request when the bubble is drawn.
        val pending = item(ScriptDisplay.BOTH, romanized = null)
        assertNull(pending.subtext)
        assertTrue(pending.subtextPending)
        assertTrue(pending.romanizesOnSight)
        // The original has no romanization line.
        assertEquals("Are you coming tonight?", item(ScriptDisplay.BOTH, showOriginal = true).displayText)
        assertNull(item(ScriptDisplay.BOTH, showOriginal = true).subtext)
    }

    @Test
    fun listenReadsTheSideTheBubbleShowsInItsLanguage() {
        val english = Languages.get("en")
        // The translation, in its own language, as characters even when only the romanization shows.
        for (script in listOf(ScriptDisplay.CHARACTERS, ScriptDisplay.BOTH, ScriptDisplay.ROMANIZED)) {
            assertEquals(Spoken("你今晚来吗？", Languages.get("zh-Hans")), item(script).spoken(english))
        }
        // The original, in the user's own language.
        assertEquals(Spoken("Are you coming tonight?", english), item(ScriptDisplay.BOTH, showOriginal = true).spoken(english))
        // Nothing to say: no Listen.
        val emojiOnly = MessageUi(
            message = message.copy(body = "👍🏽"), reactions = emptyList(), translation = null, showOriginal = false,
            firstInRun = true, lastInRun = true, newDay = false, translatable = false, awaiting = false,
        )
        assertNull(emojiOnly.spoken(english))
    }

    @Test
    fun romanizedShowsOnlyTheRomanization() {
        val i = item(ScriptDisplay.ROMANIZED)
        assertEquals("Nǐ jīnwǎn lái ma?", i.displayText)
        assertNull(i.subtext)
        assertTrue(item(ScriptDisplay.ROMANIZED, romanized = null).romanizesOnSight)
        // When romanizing failed, the characters show rather than nothing.
        val failed = item(ScriptDisplay.ROMANIZED, romanized = null, failed = true)
        assertEquals("你今晚来吗？", failed.displayText)
        assertFalse(failed.romanizesOnSight)
    }

    @Test
    fun charactersShowTheRomanizationOnlyWhenTapped() {
        val i = item(ScriptDisplay.CHARACTERS)
        assertEquals("你今晚来吗？", i.displayText)
        assertNull(i.subtext)
        assertEquals("Nǐ jīnwǎn lái ma?", item(ScriptDisplay.CHARACTERS, showRoman = true).subtext)
        // A tap asks for a missing one; it isn't fetched just for being on screen.
        val missing = item(ScriptDisplay.CHARACTERS, romanized = null)
        assertFalse(missing.romanMissing)
        assertFalse(missing.romanizesOnSight)
        val tapped = item(ScriptDisplay.CHARACTERS, romanized = null, showRoman = true)
        assertTrue(tapped.subtextPending)
        assertFalse(tapped.romanizesOnSight)
    }

    @Test
    fun languagesWithoutARomanizationAreUnchanged() {
        val i = item(null)
        assertEquals("你今晚来吗？", i.displayText)
        assertNull(i.subtext)
        assertFalse(i.romanMissing)
    }

    @Test
    fun oneLineTextFollowsTheDisplay() {
        val t = translation("Nǐ jīnwǎn lái ma?")
        assertEquals("Nǐ jīnwǎn lái ma?", t.shown(ScriptDisplay.ROMANIZED))
        assertEquals("你今晚来吗？", t.shown(ScriptDisplay.BOTH))
        assertEquals("你今晚来吗？\nNǐ jīnwǎn lái ma?", t.shownWithReading(ScriptDisplay.BOTH))
        assertEquals("你今晚来吗？", t.shownWithReading(ScriptDisplay.CHARACTERS))
        assertEquals("你今晚来吗？", translation(null).shown(ScriptDisplay.ROMANIZED))
    }

    @Test
    fun composeReadingDimsWhileTheNewOneIsOnItsWay() {
        val c = ComposeUi(target = "我想去", reading = "我想去" to "Wǒ xiǎng qù")
        assertEquals("Wǒ xiǎng qù", c.targetReading)
        assertFalse(c.readingStale)
        val typing = c.copy(target = "我想去北京", readingBusy = true)
        assertEquals("Wǒ xiǎng qù", typing.targetReading)
        assertTrue(typing.readingStale)
        // Nothing to add when the box already holds the romanization.
        assertNull(ComposeUi(target = "dui", reading = "dui" to "dui").targetReading)
        assertNull(c.copy(target = "").targetReading)
    }

    // ---- replies ---------------------------------------------------------------------------------

    @Test
    fun aQuoteShowsWhatItsBubbleShows() {
        // Translated, in the chat's script display.
        assertEquals("你今晚来吗？", item(ScriptDisplay.CHARACTERS).toQuote().text)
        assertEquals("Nǐ jīnwǎn lái ma?", item(ScriptDisplay.ROMANIZED).toQuote().text)
        // Switched to the original.
        assertEquals("Are you coming tonight?", item(ScriptDisplay.BOTH, showOriginal = true).toQuote().text)
        val q = item(null).toQuote()
        assertEquals("g1", q.key)
        assertEquals("1", q.messageId)
        assertEquals("+15551234567", q.sender)
        assertFalse(q.outgoing)
    }

    @Test
    fun aQuoteOfAHiddenMessageStaysHidden() {
        val waiting = MessageUi(
            message = message, reactions = emptyList(), translation = null, showOriginal = false,
            firstInRun = true, lastInRun = true, newDay = false, translatable = true, awaiting = true,
        )
        assertTrue(waiting.toQuote().hidden)
        // Tapped to show the original: the quote shows it too.
        assertFalse(waiting.copy(showOriginal = true).toQuote().hidden)
    }

    @Test
    fun aQuoteOfAPhotoSaysSo() {
        val q = Quote("g2", outgoing = true, sender = null, text = "", mediaType = "image/jpeg")
        assertEquals("📷 Photo", q.summary)
        assertEquals("🎬 Video", q.copy(mediaType = "video/mp4").summary)
        assertEquals("🎵 Audio", q.copy(mediaType = "audio/ogg").summary)
        assertEquals("📎 Attachment", q.copy(mediaType = "text/x-vcard").summary)
        // A caption wins.
        assertEquals("look", q.copy(text = "look").summary)
        assertTrue(Quote.missing("g9").missing)
    }

    @Test
    fun quotedMessagesAreFoundInTheListBetweenDayHeaders() {
        fun ui(key: String, newDay: Boolean) = MessageUi(
            message = message.copy(key = key), reactions = emptyList(), translation = null, showOriginal = false,
            firstInRun = true, lastInRun = true, newDay = newDay, translatable = false, awaiting = false,
        )
        // Oldest first, as the view model keeps them; the list runs up from a gap under the newest.
        val items = listOf(ui("ga", newDay = true), ui("gb", newDay = false), ui("gc", newDay = true))
        assertEquals(1, listIndexOf(items, "gc"))
        // Past gc and the day header above it.
        assertEquals(3, listIndexOf(items, "gb"))
        assertEquals(4, listIndexOf(items, "ga"))
        assertNull(listIndexOf(items, "gz"))
    }
}
