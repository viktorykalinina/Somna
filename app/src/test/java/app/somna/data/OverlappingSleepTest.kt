package app.somna.data

import app.somna.sharing.confirmedTotals
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class OverlappingSleepTest {
    private val zone = ZoneOffset.UTC
    private val day = LocalDate.of(2026, 5, 1)
    private val midnight = day.atStartOfDay(zone).toInstant().toEpochMilli()
    private val now = midnight + 2 * 24 * HOUR
    private fun at(hour: Int, minutes: Int = 0) = midnight + hour * HOUR + minutes * MINUTE
    private fun save(vararg parts: Part): Diary {
        val groups = parts.mapIndexed { index, part -> Group("manual-$index", null, listOf(part), false) }
        return Diary.decode(Diary().saveBatch(emptyList(), groups, now, zone).encode())
    }

    @Test fun dailyTotalsAndBarsUseDisjointRangesEvenForUnsortedInputs() {
        val ranges = listOf(Range(at(12), at(14)), Range(at(9), at(13)), Range(at(10), at(11)),
            Range(at(9), at(13)), Range(at(15), at(16)))
        val daily = Daily(day, ranges, 8 * HOUR, true)
        assertEquals(6 * HOUR, daily.total)
        assertEquals(listOf(Range(at(9), at(14)), Range(at(15), at(16))), daily.sleeps)
    }

    @Test fun manualChainAcrossMidnightIsEditableTogetherOnTheFinalWakeDay() {
        val diary = save(Part(at(-6), at(-5), 15, true), Part(at(-6, 40), at(-2), 0, true),
            Part(at(-3), at(4), 20, true), Part(at(3), at(7), 5, true))
        val journal = Journal(diary, zone)
        assertEquals(4, journal.groups(day).size)
        assertTrue(journal.groups(day.minusDays(1)).isEmpty())
        val total = 12 * HOUR + 45 * MINUTE
        assertEquals(total, journal.daily(day).total)
        val period = journal.period(day.minusDays(1), day)
        assertEquals(total, period.total)
        assertEquals(total, period.average)
        assertEquals(mapOf(day.toString() to total), diary.confirmedTotals(zone))
        val groups = journal.groups(day)
        val edited = groups.map { if (it.id == "manual-3") it.copy(parts = it.parts.map { p -> p.copy(selected = false) }) else it }
        val changed = diary.saveBatch(groups, edited, now + 1, zone)
        assertEquals(total - 3 * HOUR, Journal(changed, zone).daily(day).total)
    }

    @Test fun countActualSleepAfterIndividualLatencyAndKeepGaps() {
        val a = Part(at(9), at(11), 15, true)
        val b = Part(at(10, 10), at(11, 20), 10, true)
        val c = Part(at(11, 15), at(12), 15, true)
        val archived = Part(at(8), at(13), 0, false)
        val diary = save(b, a, b, c, archived)
        val daily = Journal(diary, zone).daily(day)
        assertEquals(listOf(Range(at(9, 15), at(11, 20)), Range(at(11, 30), at(12))), daily.sleeps)
        assertEquals(155 * MINUTE, daily.total)
        assertEquals(5, diary.reviews.size)
    }
}
