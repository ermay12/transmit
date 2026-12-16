package app.transmit

import android.text.format.DateUtils
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class UiTextTest {
    /** The free plan's week starts over on Monday at 00:00 UTC: Sunday evening in New York, Monday morning in Madrid. */
    @Test
    fun aDaySaysTheWeekdayAndOnTheDayItselfTheTime() {
        val reset = Instant.parse("2026-12-21T00:00:00Z").toEpochMilli()
        fun flags(now: String, zone: String) = UiText.dayFlags(reset, Instant.parse(now).toEpochMilli(), ZoneId.of(zone))
        val weekday = DateUtils.FORMAT_SHOW_WEEKDAY
        val time = DateUtils.FORMAT_SHOW_TIME
        val date = DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH
        assertEquals(weekday, flags("2026-12-16T15:00:00Z", "America/New_York"))
        assertEquals(weekday, flags("2026-12-20T04:59:00Z", "America/New_York")) // Saturday, 11:59 PM
        assertEquals(time, flags("2026-12-20T05:00:00Z", "America/New_York")) // Sunday, midnight
        assertEquals(weekday, flags("2026-12-20T22:59:00Z", "Europe/Madrid")) // Sunday, 11:59 PM
        assertEquals(time, flags("2026-12-20T23:30:00Z", "Europe/Madrid")) // Monday, half past midnight
        // Used up within hours of the week's start: the same weekday, so the date.
        assertEquals(date, flags("2026-12-14T00:30:00Z", "America/New_York"))
    }
}
