package app.somna.data

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class TravelTest {
    private val east = ZoneId.of("Asia/Tokyo")
    private val west = ZoneId.of("America/Los_Angeles")
    private val day = LocalDate.of(2026, 11, 4)
    private val wake = day.atTime(7, 30).atZone(east).toInstant().toEpochMilli()
    private val now = wake + 3 * 24 * HOUR
    private fun night(id: String, end: Long) = Group(id, null,
        listOf(Part.create(end - 8 * HOUR, end, 10, true)), false)

    @Test fun switchingZonesDoesNotMoveConfirmedNightsOrChangeWhichGoalApplies() {
        val entry = night("flight", wake)
        val diary = Diary(goals = mapOf(day.toString() to Setting(450, wake)))
            .saveBatch(emptyList(), listOf(entry), now, east)
        val imported = Diary().merged(Diary.decode(diary.encode()))
        val abroad = Journal(imported, west, now)
        assertEquals(470 * MINUTE, abroad.daily(day).total)
        assertEquals(450 * MINUTE, abroad.daily(day).goal)
        assertFalse(abroad.daily(day.minusDays(1)).recorded)
        val groups = abroad.groups(day)
        val changed = groups.single().copy(parts = listOf(entry.parts.single().copy(delay = 0)))
        val edited = imported.saveBatch(groups, listOf(changed), now + 1, west)
        assertEquals(8 * HOUR, Journal(edited, west, now + 1).daily(day).total)
    }

    @Test fun localDatesAndNoSleepMarkersRemainDistinctAfterInternationalTravel() {
        val abroadWake = day.plusDays(1).atTime(21, 30).atZone(west).toInstant().toEpochMilli()
        val first = Diary().saveBatch(emptyList(), listOf(night("east", wake)), now, east)
        val both = first.saveBatch(emptyList(), listOf(night("west", abroadWake)), now, west)
        val backHome = Journal(both, east, now)
        assertEquals(setOf(day, day.plusDays(1)), backHome.recordedDays())
        assertEquals(940 * MINUTE, backHome.period(day, day.plusDays(1)).total)
    }

    @Test fun autumnClockChangeKeepsTheExtraHourAfterTravel() {
        val zone = ZoneId.of("Europe/Berlin")
        val date = LocalDate.of(2026, 10, 25)
        val start = date.minusDays(1).atTime(23,0).atZone(zone).toInstant().toEpochMilli()
        val end = date.atTime(7,0).atZone(zone).toInstant().toEpochMilli()
        val group = Group("fall", null, listOf(Part.create(start,end,0,true)),false)
        val saved = Diary().saveBatch(emptyList(), listOf(group), now, zone)
        assertEquals(9 * HOUR, Journal(saved,west,now).daily(date).total)
    }
    @Test fun flightOverDateLineUsesDestinationCalendarAndElapsedMinutes() {
        // 23:30 in Tokyo is 06:30 of the same day in Los Angeles.
        val takeoff = day.atTime(23,30).atZone(east).toInstant().toEpochMilli()
        val landing = takeoff + 9 * HOUR
        val history = ZoneTimeline(listOf(ZonePoint(takeoff - HOUR, east.id)))
            .observe(takeoff + HOUR, west)
        val span = history.annotate(ScreenSpan(takeoff, landing, false))
        assertEquals(east.id, span.startZone)
        assertEquals(west.id, span.endZone)
        val diary = Diary(spans = listOf(span))
        val original = Journal(diary, west, now).groups(day)
        val edited = original.single().copy(parts = listOf(original.single().parts.single().copy(selected = true)))
        val saved = diary.saveBatch(original, listOf(edited), now, west)
        val journal = Journal(Diary.decode(saved.encode()), east, now)
        val daily = journal.daily(day)
        assertEquals(530 * MINUTE, daily.total)
        assertEquals(east, journal.onsetZone(daily.sleeps.single()))
        assertEquals(west, journal.wakeZone(daily.sleeps.single()))
        assertFalse(journal.daily(day.plusDays(1)).recorded)
        assertTrue(journal.sleepRoutine(day).clockChange)
    }

    @Test fun legacyTimeZoneIsSetOnceAndRepeatedScreenImportsStayUnique() {
        val old = Diary(reviews = mapOf("old" to Entry(night("old", wake).parts, wake)))
        val first = old.anchorLegacy(east)
        assertSame(first, first.anchorLegacy(west))
        assertEquals(470 * MINUTE, Journal(first, west, now).daily(day).total)
        val raw = ScreenSpan(wake - HOUR, wake, false)
        val anchored = raw.copy(startZone = east.id, endZone = east.id)
        val a = Diary(spans = listOf(anchored))
        val b = Diary(spans = listOf(raw))
        assertEquals(listOf(anchored), a.merged(b).spans)
        assertEquals(a.merged(b), b.merged(a))
    }

    @Test fun timeZoneChangesHaveBoundedHistoryAndNoDuplicateWakeUps() {
        val timeline = ZoneTimeline().observe(wake, east)
        assertSame(timeline, timeline.observe(wake + HOUR, east))
        val changed = timeline.observe(wake + HOUR, west)
        assertEquals(west.id, changed.zoneAt(wake + HOUR))
        assertEquals(east.id, changed.zoneAt(wake + HOUR - 1))
        val older = changed.observe(wake + 30 * 24 * HOUR, east)
        assertEquals(west.id, older.zoneAt(wake + 25 * 24 * HOUR))
        assertEquals(2, older.points.size)
    }

    @Test fun mergingUnzonedBackupCannotOverwriteOriginalZones() {
        val end = day.atTime(8,0).atZone(west).toInstant().toEpochMilli()
        val raw = Diary(spans = listOf(ScreenSpan(end - 8 * HOUR, end, false)),
            reviews = mapOf("night" to Entry(night("night", end).parts, end)))
        val known = raw.anchorLegacy(west)
        val merged = known.merged(raw).anchorLegacy(east)
        assertEquals(known, merged)
        assertEquals(known, raw.merged(known).anchorLegacy(east))
        assertEquals(470 * MINUTE, Journal(merged, east, now).daily(day).total)
    }

    @Test fun aZoneChangeDuringAnAwakeningIsStillAFlight() {
        val arrival = ZoneId.of("America/New_York")
        val start = day.atTime(9,0).atZone(west).toInstant().toEpochMilli()
        val end = day.atTime(20,30).atZone(arrival).toInstant().toEpochMilli()
        val parts = Part(start, end, 0, true, west.id, arrival.id)
            .split(start + 4 * HOUR, start + 4 * HOUR + 30 * MINUTE, 0)
        val morning = day.plusDays(1).atTime(7,0).atZone(arrival).toInstant().toEpochMilli()
        val later = Part(morning - 6 * HOUR, morning, 0, true, arrival.id, arrival.id)
        val journal = Journal(Diary(reviews = mapOf("flight" to Entry(parts, end),
            "morning" to Entry(listOf(later), morning))), east, now)
        assertEquals(8 * HOUR, journal.daily(day).total)
        assertEquals(6 * HOUR, journal.daily(day.plusDays(1)).total)
        assertTrue(journal.sleepRoutine(day).clockChange)
    }

    @Test fun archivedLastPartCannotMoveSelectedSleepAcrossMidnight() {
        val end = day.atStartOfDay(east).toInstant().toEpochMilli()
        val parts = listOf(Part(end - 2 * HOUR, end - HOUR, 0, true, east.id, east.id),
            Part(end + HOUR, end + 5 * HOUR, 0, false, east.id, east.id))
        val journal = Journal(Diary(reviews = mapOf("night" to Entry(parts, now))), west, now)
        assertEquals(HOUR, journal.daily(day.minusDays(1)).total)
        assertFalse(journal.daily(day).recorded)
    }

    @Test fun watchOffsetAndMatchingPhoneCityBelongToTheSameNight() {
        val start = day.atStartOfDay(east).toInstant().toEpochMilli()
        val evening = Part(start - 3 * HOUR, start - HOUR, 0, true, east.id, east.id)
        val watch = Part(start + HOUR, start + 7 * HOUR, 0, true, "+09:00", "+09:00")
        val diary = Diary(reviews = mapOf("phone" to Entry(listOf(evening), now),
            "watch" to Entry(listOf(watch), now)))
        val journal = Journal(diary, west, now)
        assertEquals(8 * HOUR, journal.daily(day).total)
        assertFalse(journal.daily(day.minusDays(1)).recorded)
    }
}
