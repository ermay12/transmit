package app.transmit.speech

import app.transmit.data.Language
import java.util.Locale

/** Text to read aloud, in [lang]. */
data class Spoken(val text: String, val lang: Language)

object SpeechText {
    /** Long messages are read up to here, at a word break: a cap on what one tap can cost. */
    const val MAX_CHARS = 1500

    /** [text] as it should be spoken: no emoji (phone voices read their names out), tidy spaces, at most [MAX_CHARS]. */
    fun clean(text: String): String {
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (isEmojiPart(cp)) out.append(' ') else out.appendCodePoint(cp)
            i += Character.charCount(cp)
        }
        val tidy = out.toString()
            .replace(Regex("[ \\t\\u00A0]+"), " ")
            .replace(Regex(" *\\n[ \\n]*"), "\n")
            .trim()
        if (tidy.length <= MAX_CHARS) return tidy
        val cut = tidy.lastIndexOfAny(charArrayOf(' ', '\n'), MAX_CHARS).takeIf { it > MAX_CHARS / 2 } ?: MAX_CHARS
        return tidy.substring(0, cut).trim()
    }

    private fun isEmojiPart(cp: Int) =
        cp in 0x1F000..0x1FAFF || // pictographs, emoticons, transport, flags' regional letters, skin tones
            cp in 0x2600..0x27BF || // symbols and dingbats
            cp in 0x2B00..0x2BFF || // stars, arrows
            (cp in 0x2300..0x23FF && cp != 0x2318) || // watch, hourglass, play buttons
            cp in 0xE0020..0xE007F || // flag tags
            cp == 0xFE0F || cp == 0xFE0E || cp == 0x200D || cp == 0x20E3

    /** The phone voice's locale for [lang]. Voices list Chinese by region, and Tagalog as Filipino. */
    fun locale(lang: Language): Locale = when (lang.code.substringBefore('-')) {
        "tl" -> Locale.forLanguageTag("fil-PH")
        "pt" -> Locale.forLanguageTag("pt-BR")
        else -> Locale.forLanguageTag(lang.keyboardLocale)
    }
}
