package app.somna.ui

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.cos
import org.junit.Assert.*
import org.junit.Test

class MoonPhaseTest {
    private fun timestamp(value: String) = Instant.parse(value).toEpochMilli()
    private fun moon(value: String, here: MoonLocation? = null) = moonAt(timestamp(value), here)
    private fun right(picture: MoonPicture) = cos(Math.toRadians(picture.rotation.toDouble()))

    @Test fun phasesMatchPublishedUniversalTimesThroughoutTheYear() {
        // US Naval Observatory, https://aa.usno.navy.mil/calculated/moon/phases?year=2026
        fun verify(instant: String, phase: MoonPhase, illumination: Double) {
            val picture = moon(instant)
            assertEquals(phase, picture.phase)
            assertEquals(illumination, picture.lit, .006)
        }
        verify("2026-01-03T10:03:00Z", MoonPhase.FULL, 1.0)
        verify("2026-03-11T09:38:00Z", MoonPhase.LAST_QUARTER, .5)
        verify("2026-06-15T02:54:00Z", MoonPhase.NEW, 0.0)
        verify("2026-08-20T02:46:00Z", MoonPhase.FIRST_QUARTER, .5)
        verify("2026-12-09T00:52:00Z", MoonPhase.NEW, 0.0)
        verify("2026-12-17T05:42:00Z", MoonPhase.FIRST_QUARTER, .5)
        verify("2026-12-24T01:28:00Z", MoonPhase.FULL, 1.0)
        verify("2026-12-30T18:59:00Z", MoonPhase.LAST_QUARTER, .5)
    }

    @Test fun crescentAndGibbousShapesChangeDirectionWithThePhase() {
        val young = moon("2026-12-12T18:00:00Z")
        val old = moon("2026-12-05T18:00:00Z")
        val growing = moon("2026-12-20T18:00:00Z")
        val waning = moon("2026-12-27T18:00:00Z")
        assertEquals(MoonPhase.WAXING_CRESCENT, young.phase)
        assertEquals(MoonPhase.WANING_CRESCENT, old.phase)
        assertEquals(MoonPhase.WAXING_GIBBOUS, growing.phase)
        assertEquals(MoonPhase.WANING_GIBBOUS, waning.phase)
        assertTrue(young.lit < .5 && old.lit < .5 && growing.lit > .5 && waning.lit > .5)
        assertTrue(right(young) > 0 && right(old) < 0 && right(growing) > 0 && right(waning) < 0)
    }

    @Test fun changeOfObserverRotatesTheDiskWithoutChangingItsPhase() {
        val instant = "2026-12-17T05:42:00Z"
        val north = moon(instant, MoonLocation(68.0, -160.0))
        val south = moon(instant, MoonLocation(-68.0, -160.0))
        val otherMeridian = moon(instant, MoonLocation(68.0, -90.0))
        assertEquals(north.phase, south.phase)
        assertEquals(north.lit, south.lit, 0.0)
        assertTrue(right(north) > 0 && right(south) < 0)
        assertNotEquals(north.rotation, otherMeridian.rotation)
        assertEquals(moon(instant), moon(instant, MoonLocation(Double.NaN, 0.0)))
        assertEquals(moon(instant), moon(instant, MoonLocation(0.0, 181.0)))
        assertTrue(moon(instant, MoonLocation(-90.0, -180.0)).rotation.isFinite())
    }

    @Test fun historicalDatesUseTheirOwnLocalMidnightWhileTodayUsesTheCurrentInstant() {
        val now = timestamp("2026-12-29T21:30:00Z")
        val day = LocalDate.of(2026, 12, 29)
        val east = ZoneId.of("Asia/Tokyo")
        assertEquals(now, moonTime(day, ZoneId.of("Europe/Paris"), now))
        assertEquals(now, moonTime(day.plusDays(1), east, now))
        assertEquals(timestamp("2026-12-28T15:00:00Z"), moonTime(day, east, now))
        assertEquals(timestamp("2026-06-14T22:00:00Z"),
            moonTime(LocalDate.of(2026, 6, 15), ZoneId.of("Europe/Paris"), now))
    }
}
