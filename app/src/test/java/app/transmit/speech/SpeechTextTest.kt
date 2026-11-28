package app.transmit.speech

import app.transmit.data.Languages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechTextTest {
    @Test
    fun emojiAreLeftOutSoPhoneVoicesDontReadTheirNames() {
        assertEquals("On my way! See you soon", SpeechText.clean("On my way! 🚗💨 See you soon ❤️"))
        assertEquals("Great job", SpeechText.clean("Great job 👏🏽"))
        assertEquals("Family photo", SpeechText.clean("Family photo 👨‍👩‍👧"))
        assertEquals("", SpeechText.clean("🇯🇵 👍"))
        // Letters in every script stay, and so does punctuation.
        assertEquals("你今晚来吗？", SpeechText.clean("你今晚来吗？"))
        assertEquals("¿Vienes esta noche?", SpeechText.clean("¿Vienes esta noche?"))
        assertEquals("오늘 밤에 와?", SpeechText.clean("오늘 밤에 와? 😊"))
    }

    @Test
    fun spacesAreTidiedAndLineBreaksKept() {
        assertEquals("Hi there\nHow are you?", SpeechText.clean("  Hi   there  \n\n  How are you?  "))
    }

    @Test
    fun longMessagesStopAtAWordBreak() {
        val long = "word ".repeat(1000)
        val spoken = SpeechText.clean(long)
        assertTrue(spoken.length <= SpeechText.MAX_CHARS)
        assertTrue(spoken.endsWith("word"))
    }

    @Test
    fun phoneVoicesGetTheLocalesTheyList() {
        assertEquals("zh-CN", SpeechText.locale(Languages.get("zh-Hans")).toLanguageTag())
        assertEquals("zh-TW", SpeechText.locale(Languages.get("zh-Hant")).toLanguageTag())
        assertEquals("fil-PH", SpeechText.locale(Languages.get("tl")).toLanguageTag())
        assertEquals("pt-BR", SpeechText.locale(Languages.get("pt")).toLanguageTag())
        assertEquals("ja", SpeechText.locale(Languages.get("ja")).toLanguageTag())
    }
}
