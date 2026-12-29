package app.somna.watch

import app.somna.data.*
import app.somna.ui.asSleep
import app.somna.ui.watchDate
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class WatchTimeZoneTest {
    private val day = LocalDate.of(2026, 5, 16)
    private val midnight = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    private val west = ZoneOffset.ofHours(-8)
    private val flight = WatchSession(midnight - HOUR, midnight + 6 * HOUR,
        listOf(WatchSpan(midnight - HOUR, midnight + HOUR), WatchSpan(midnight + 2 * HOUR, midnight + 6 * HOUR)),
        "band", "test", startZoneOffset = ZoneOffset.ofHoursMinutes(5, 30), endZoneOffset = west)

    @Test fun importedSplitSleepKeepsBothOffsetsAndElapsedTimeThroughTravel() {
        val group = flight.asSleep()
        assertEquals("+05:30", group.parts.first().startZone)
        assertEquals("+05:30", group.parts.first().endZone)
        assertEquals("+05:30", group.parts.last().startZone)
        assertEquals("-08:00", group.parts.last().endZone)
        assertEquals(6 * HOUR, group.parts.sumOf { it.duration })
        val saved = Diary().saveBatch(emptyList(), listOf(group), midnight + 16 * HOUR, ZoneOffset.UTC)
        val moved = Journal(Diary.decode(saved.encode()), ZoneOffset.ofHours(11))
        assertEquals(6 * HOUR, moved.daily(day.minusDays(1)).total)
        assertEquals(0L, moved.daily(day).total)
    }

    @Test fun crossingTimeZonesNeverMovesAnEveningLandingToTheNextSleepDay() {
        val later = Part(midnight + 10 * HOUR, midnight + 11 * HOUR, 0, true, west.id, west.id)
        val diary = Diary(reviews = mapOf("later" to Entry(listOf(later), midnight + 12 * HOUR)))
        val journal = Journal(diary, ZoneOffset.UTC)
        assertEquals(day, journal.date(flight.end, west))
        assertEquals(day.minusDays(1), journal.watchDate(flight))
        assertEquals(day.minusDays(1), newestSuggestion(listOf(flight), journal, day))
    }

    @Test fun missingOffsetsUseTheDiaryZoneAndUnknownSessionsAreNotShown() {
        val local = flight.copy(startZoneOffset = null, endZoneOffset = null)
        assertEquals(day, Journal(Diary(), ZoneOffset.UTC).watchDate(local))
        assertEquals(day.minusDays(1), Journal(Diary(), west).watchDate(local))
        assertNull(newestSuggestion(listOf(local.copy(asleep = emptyList())), Journal(Diary(), west), day))
        assertEquals("-08:00", flight.copy(startZoneOffset = null).asSleep().parts.last().endZone)
    }
}
