package app.transmit.ai

import app.transmit.access.AiAccess
import app.transmit.access.forAccess
import app.transmit.data.AppSettings
import app.transmit.messaging.DeliveryStatus
import app.transmit.messaging.Message
import app.transmit.messaging.MessageKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What automatic translation sends to the AI in an open chat ([TranslationManager.autoTranslate]): the messages on
 * screen, newest first, then a few either side ([TranslationManager.MARGIN]), sent ones by "Translate my sent
 * messages", less those translated or on their way, and nothing without AI. There's no fixed count any more: the same
 * for the free week, a subscription and the user's own key. The bubbles' "waiting" shimmer follows the same rule.
 */
class AutoTranslateSelectionTest {
    private fun message(n: Int, outgoing: Boolean = false, body: String = "See you at the café, message $n") = Message(
        key = "g$n", id = n.toLong(), kind = MessageKind.RCS, threadId = 1, sender = if (outgoing) null else "+15555550142",
        recipients = emptyList(), body = body, date = n * 60_000L, dateSent = n * 60_000L, outgoing = outgoing,
        status = DeliveryStatus.RECEIVED, read = true, subId = 0,
    )

    /** Twelve messages, newest first, as a chat holds them; every third one is the user's. */
    private val chat = (12 downTo 1).map { message(it, outgoing = it % 3 == 0) }

    /** A long chat: 80 messages, none of them the user's. */
    private val long = (80 downTo 1).map { message(it) }

    private fun keys(vararg n: Int) = n.map { "g$it" }

    /** What the chat asks the AI for, with [translated] keys already done and [inFlight] ones on their way. */
    private fun requested(
        s: AppSettings = AppSettings(),
        messages: List<Message> = chat,
        onScreen: List<String>? = null,
        ai: Boolean = true,
        translated: Set<String> = emptySet(),
        inFlight: MutableSet<String> = mutableSetOf(),
    ): List<String> =
        TranslationManager.toRequest(TranslationManager.candidatesInView(messages, s, onScreen), "es", ai, translated, inFlight).map { it.key }

    @Test
    fun beforeTheListIsLaidOutTheNewestScreenfulStandsIn() {
        // Every message of a short chat, newest first.
        assertEquals((12 downTo 1).map { "g$it" }, requested())
        // Of a long one, the newest FIRST_SCREEN, then the margin beyond them.
        val first = requested(messages = long)
        assertEquals(TranslationManager.FIRST_SCREEN + TranslationManager.MARGIN, first.size)
        assertEquals((80 downTo 51).map { "g$it" }, first)
    }

    @Test
    fun everythingOnScreenIsTranslatedNewestFirstThenTheOlderMarginThenTheNewer() {
        // Scrolled back: 41 to 36 on screen. Then 35 back to 26 (where scrolling leads), then 42 up to 51.
        val onScreen = keys(41, 40, 39, 38, 37, 36)
        val expected = (41 downTo 36) + (35 downTo 26) + (42..51)
        assertEquals(expected.map { "g$it" }, requested(messages = long, onScreen = onScreen))
    }

    @Test
    fun theWholeScreenCountsWhateverItsSize() {
        // Twenty-five bubbles on a tall screen: all of them, not just the newest four.
        val onScreen = (80 downTo 56).map { "g$it" }
        val asked = requested(messages = long, onScreen = onScreen)
        assertEquals(onScreen, asked.take(25))
        assertEquals((55 downTo 46).map { "g$it" }, asked.drop(25))
    }

    @Test
    fun messagesFarFromTheScreenAreLeftOut() {
        val asked = requested(messages = long, onScreen = keys(41, 40)).toSet()
        assertTrue("g30" in asked && "g51" in asked)
        assertTrue("g29" !in asked && "g52" !in asked && "g80" !in asked && "g1" !in asked)
    }

    @Test
    fun keysThatArentMessagesAreIgnored() {
        // The list's own rows (the gap at the bottom, a day's heading) are on screen too.
        assertEquals(requested(messages = long, onScreen = keys(41, 40)), requested(messages = long, onScreen = listOf("bottom-gap") + keys(41, 40) + "day-g40"))
        // Nothing on screen, or only rows that aren't messages: nothing (the chat isn't showing).
        assertEquals(emptyList<String>(), requested(onScreen = emptyList()))
        assertEquals(emptyList<String>(), requested(onScreen = listOf("bottom-gap")))
    }

    @Test
    fun theOrderOfTheListDoesntMatter() {
        assertEquals(requested(messages = long, onScreen = keys(41, 40)), requested(messages = long.shuffled(), onScreen = keys(40, 41)))
    }

    @Test
    fun theFreeWeekSubscriptionAndOwnKeyAllCoverTheSameMessages() {
        val own = AppSettings()
        val all = listOf(AiAccess.Trial(endsAt = Long.MAX_VALUE), AiAccess.Subscribed(app.transmit.access.Tier.STANDARD, renewsAt = null), AiAccess.Byok)
        val onScreen = (80 downTo 60).map { "g$it" }
        for (a in all) assertEquals(requested(own, long, onScreen), requested(own.forAccess(a), long, onScreen))
        assertEquals(31, requested(own, long, onScreen).size)
    }

    @Test
    fun sentMessagesOnlyWithTranslateMySentMessages() {
        assertEquals((12 downTo 1).map { "g$it" }, requested(AppSettings(translateOutgoing = true)))
        // Without it, only received messages.
        assertEquals(listOf(11, 10, 8, 7, 5, 4, 2, 1).map { "g$it" }, requested(AppSettings(translateOutgoing = false)))
    }

    @Test
    fun verificationCodesReactionsAndTextWithoutWordsAreLeftOut() {
        val messages = listOf(
            message(17, body = "Loved “See you at the café, message 12”"), message(16, body = "https://example.com/a"),
            message(15, body = "👍"), message(14, body = "Your verification code is 482913"),
        ) + chat
        assertEquals((12 downTo 1).map { "g$it" }, requested(messages = messages))
        // They still take their place on screen: the window is of the list, the request of what can be translated.
        assertEquals(keys(12, 11), requested(messages = messages, onScreen = keys(15, 14, 12, 11)).take(2))
    }

    @Test
    fun alreadyTranslatedMessagesAreSkipped() {
        assertEquals((12 downTo 1).map { "g$it" } - setOf("g11", "g9"), requested(translated = setOf("g11", "g9")))
        assertEquals(emptyList<String>(), requested(translated = chat.map { it.key }.toSet()))
    }

    @Test
    fun messagesOnTheirWayAreNotAskedForTwice() {
        val inFlight = mutableSetOf("g12|es")
        val onScreen = keys(12, 11, 10)
        // A notification already asked for g12; the chat picks up the rest and marks them on their way.
        assertEquals(keys(11, 10), requested(onScreen = onScreen, inFlight = inFlight).take(2))
        assertTrue(inFlight.containsAll(keys(12, 11, 10).map { "$it|es" }))
        // Asking again while those are out asks for nothing new.
        assertEquals(emptyList<String>(), requested(onScreen = onScreen, inFlight = inFlight))
        // Another language is a different translation.
        assertEquals(listOf("g12"), TranslationManager.toRequest(listOf(message(12)), "fr", true, emptySet(), inFlight).map { it.key })
    }

    @Test
    fun nothingIsAskedForWithoutAi() {
        val inFlight = mutableSetOf<String>()
        assertEquals(emptyList<String>(), requested(ai = false, inFlight = inFlight))
        // Nothing is marked on its way either, so turning AI on later translates them.
        assertTrue(inFlight.isEmpty())
        assertEquals((12 downTo 1).map { "g$it" }, requested(inFlight = inFlight))
    }
}
