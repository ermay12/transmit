package app.transmit.access

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Duration
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** Who hears that Transmit is free now, and when. */
class FreeNewsTest {
    private val noon = LocalTime.NOON

    private fun decide(
        before: AiAccess, after: AiAccess = before, pending: Boolean = false, fromPlay: Boolean = true, canPost: Boolean = true, at: LocalTime = noon,
    ) = FreeNews.decide(before, after, pending, fromPlay, canPost, at)

    @Test
    fun peopleWhoCanUseItForFreeAreToldInTheDaytime() {
        // A free week, running or over, whose key has been swapped; and someone who never turned translation on.
        assertEquals(FreeNews.POST, decide(AiAccess.Free))
        assertEquals(FreeNews.POST, decide(AiAccess.None))
        for (at in listOf("00:00", "08:59", "20:00", "23:30")) assertEquals(at, FreeNews.MORNING, decide(AiAccess.Free, at = LocalTime.parse(at)))
        for (at in listOf("09:00", "19:59")) assertEquals(at, FreeNews.POST, decide(AiAccess.None, at = LocalTime.parse(at)))
    }

    @Test
    fun subscribersAndOwnKeyUsersArentTold() {
        assertEquals(FreeNews.SKIP, decide(AiAccess.Subscribed(Tier.STANDARD, null)))
        assertEquals(FreeNews.SKIP, decide(AiAccess.Byok))
    }

    @Test
    fun itsNeverSaidWhereItIsntTrue() {
        // The key isn't here yet: later, at night too, so it's ready by the morning.
        assertEquals(FreeNews.LATER, decide(AiAccess.Free, pending = true))
        assertEquals(FreeNews.LATER, decide(AiAccess.Free, pending = true, at = LocalTime.MIDNIGHT))
        // The device can't have it, or the copy isn't from Play.
        assertEquals(FreeNews.SKIP, decide(AiAccess.Free, after = AiAccess.None))
        assertEquals(FreeNews.SKIP, decide(AiAccess.Free, after = AiAccess.Ended))
        assertEquals(FreeNews.SKIP, decide(AiAccess.None, fromPlay = false))
        assertEquals(FreeNews.SKIP, decide(AiAccess.Free, canPost = false))
    }

    @Test
    fun theMorningIsTheNextNineOClock() {
        val zone = ZoneId.of("America/New_York")
        fun wait(at: String) = FreeNews.untilMorning(ZonedDateTime.of(java.time.LocalDateTime.parse(at), zone))
        assertEquals(Duration.ofHours(6), wait("2026-12-17T03:00"))
        assertEquals(Duration.ofHours(11), wait("2026-12-17T22:00"))
        assertEquals(Duration.ofHours(24), wait("2026-12-17T09:00"))
    }
}
