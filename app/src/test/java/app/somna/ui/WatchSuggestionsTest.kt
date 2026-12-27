package app.somna.ui

import app.somna.data.*
import app.somna.watch.*
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class WatchSuggestionsTest {
    private val day = LocalDate.of(2026, 5, 16)
    private val zone = ZoneOffset.UTC
    private val midnight = day.atStartOfDay(zone).toInstant().toEpochMilli()
    private val proposal = WatchSession(midnight-HOUR, midnight+7*HOUR,
        listOf(WatchSpan(midnight-HOUR, midnight+HOUR), WatchSpan(midnight+HOUR*2, midnight+7*HOUR)),
        "Test device", "synthetic")

    @Test fun onlyConfirmedSleepCountsAndDoesNotLoseASecondLatency() {
        val group = proposal.asSleep()
        val before = Diary()
        assertFalse(Journal(before, zone).daily(day).recorded)
        val saved = before.saveBatch(emptyList(), listOf(group), midnight + 12 * HOUR, zone)
        val journal = Journal(Diary.decode(saved.encode()), zone)
        assertEquals(7 * HOUR, journal.daily(day).total)
        assertEquals(2, journal.daily(day).sleeps.size)
        assertEquals(0L, journal.daily(day.minusDays(1)).total)
        assertFalse(saved.encode().contains(proposal.source))
        assertTrue(proposal.intersects(group))
        assertFalse(proposal.intersects(group.copy(parts = group.parts.map { it.copy(selected = false) })))
    }

    @Test fun stepsAreAdvisoryAndBoundaryIsExclusive() {
        val part = proposal.asSleep().parts.first()
        val steps = WatchSteps(part.end, part.end + MINUTE, 6, "device")
        assertFalse(steps.overlaps(part))
        assertTrue(steps.copy(start = part.end - 1).overlaps(part))
        assertFalse(steps.copy(start = part.start, count = 0).overlaps(part))
        assertEquals(2 * HOUR, part.duration)
    }
}
