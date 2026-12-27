package app.somna.ui

import app.somna.data.Diary
import app.somna.data.Entry
import app.somna.data.HOUR
import app.somna.data.Journal
import app.somna.data.NoSleep
import app.somna.data.Part
import app.somna.data.Setting
import app.somna.data.WeekStart
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarPeriodsTest {
    private val today = LocalDate.of(2026, 12, 24)
    private val zone = ZoneOffset.UTC

    private fun journal(firstDay: Int = 1, diary: Diary = Diary()) =
        Journal(diary.copy(weekStart = WeekStart(firstDay, 1)), zone)

    private fun sleep(day: LocalDate, hours: Long): Entry {
        val start = day.atStartOfDay(zone).toInstant().toEpochMilli()
        return Entry(listOf(Part(start, start + hours * HOUR, 0, true)), 1)
    }

    @Test
    fun historyGraphAndComparisonUseTheSameCalendarWeek() {
        for ((firstDay, december) in listOf(1 to 21, 7 to 20)) {
            val journal = journal(firstDay)
            val first = today.withDayOfMonth(december)
            val expected = List(7) { first.plusDays(it.toLong()) }
            assertEquals(expected, journal.weekDates(today))
            assertEquals(expected, journal.chartPeriods(0, today, today).map { it.days.single().day })
            val comparison = journal.calendarPeriod(1, today, today)
            assertEquals(expected.filter { it <= today }, comparison.days.map { it.day })
            assertEquals(comparison, journal.chartPeriods(1, today, today).last())
            assertEquals(today, journal.calendarPeriod(0, today, today).days.single().day)
        }
    }

    @Test
    fun sundayAndYearBoundaryAlignWithChosenStart() {
        val sunday = LocalDate.of(2027, 1, 3)
        assertEquals(sunday, journal(7).weekDates(sunday).first())
        assertEquals(sunday, journal(1).weekDates(sunday).last())
        assertEquals(LocalDate.of(2026, 12, 28), journal(1).weekDates(sunday).first())
        assertEquals(LocalDate.of(2026, 12, 27), journal(7).weekDates(sunday.minusDays(1)).first())
    }

    @Test
    fun futureDataCannotLeakIntoTheGraphSummaryOrHistoryLinks() {
        val tomorrow = today.plusDays(1)
        val dates = journal(diary = Diary(
            reviews = mapOf("future" to sleep(tomorrow, 11)),
            noSleep = mapOf(tomorrow.plusDays(1).toString() to NoSleep(true, 1)),
        )).chartPeriods(0, tomorrow, today)
        assertEquals(7, dates.size)
        assertTrue(dates.drop(4).all { it.count == 0 && it.total == 0L && it.chartGoal(false) == null })
        val summary = dates.chartSummary(-1, today)
        assertEquals(4, summary.days.size)
        assertEquals(today, summary.days.last().day)
        assertEquals(summary, dates.chartSummary(4, today))
        assertNull(dates.chartCeilingHours(false))
    }

    @Test
    fun pagesAreContiguousAtMonthEndAndRoundTripAcrossLeapDay() {
        val anchor = LocalDate.of(2024, 3, 31)
        for (first in listOf(1, 7)) for (mode in 0..3) {
            val journal = journal(first)
            val current = journal.chartPeriods(mode, anchor, anchor)
            val size = current.size.toLong()
            val previousDay = anchor.shiftPeriod(mode, -size, anchor)
            val previous = journal.chartPeriods(mode, previousDay, anchor)
            assertEquals(previous.last().days.last().day.plusDays(1), current.first().days.first().day)
            val nextDay = previousDay.shiftPeriod(mode, size, anchor)
            assertEquals(current, journal.chartPeriods(mode, nextDay, anchor))
            assertEquals(anchor, anchor.shiftPeriod(mode, size, anchor))
            if (mode == 2) assertEquals(29, current[current.lastIndex - 1].days.size)
        }
    }

    @Test
    fun emptyMonthsContributeNoTargetOrAxisHeight() {
        val marks = (1..9).associate { today.withDayOfMonth(it).toString() to NoSleep(true, 1) }
        val months = journal(diary = Diary(noSleep = marks)).chartPeriods(2, today, today)
        val emptyMonths = months.dropLast(1)
        for (average in listOf(false, true)) {
            assertTrue(emptyMonths.all { it.chartGoal(average) == null })
            assertNull(emptyMonths.chartCeilingHours(average))
        }
        assertEquals(9, months.last().count)
        assertEquals(0L, months.last().total)
        assertEquals(72 * HOUR, months.last().chartGoal(false))
        assertEquals(8 * HOUR, months.last().chartGoal(true))
        assertEquals(80, months.chartCeilingHours(false))
        assertEquals(12, months.chartCeilingHours(true))
    }

    @Test
    fun changingGoalsUseOnlyRecordedDatesIncludingExplicitZero() {
        val monday = today.minusDays(3)
        val diary = Diary(
            reviews = mapOf("night" to sleep(monday, 6)),
            goals = mapOf(monday.toString() to Setting(480, 1), today.toString() to Setting(540, 2)),
            noSleep = mapOf(today.toString() to NoSleep(true, 3), today.minusDays(1).toString() to NoSleep(false, 4)),
        )
        val days = journal(diary = diary).chartPeriods(0, today, today)
        val summary = days.chartSummary(-1, today)
        assertEquals(2, summary.count)
        assertEquals(6 * HOUR, summary.total)
        assertEquals(3 * HOUR, summary.average)
        assertEquals(17 * HOUR, summary.chartGoal(false))
        assertEquals(17 * HOUR / 2, summary.chartGoal(true))
        assertNull(days.chartSummary(2, today).chartGoal(false))
        assertEquals(9 * HOUR, days.chartSummary(3, today).chartGoal(false))
        assertEquals(summary, journal(diary = diary).chartPeriods(1, today, today).last())
    }

    @Test
    fun chartIncludesRecordedSleepLongerThanTheTarget() {
        val diary = Diary(reviews = mapOf("night" to sleep(today, 13)))
        val weeks = journal(diary = diary).chartPeriods(1, today, today)
        assertEquals(16, weeks.chartCeilingHours(false))
        assertEquals(16, weeks.chartCeilingHours(true))
    }

    @Test fun yearsIncludeLeapDayAndStopAtToday() {
        val graph = journal().chartPeriods(3, today, today)
        assertEquals(LocalDate.of(2026, 1, 1), graph.last().days.first().day)
        assertEquals(today, graph.last().days.last().day)
        assertEquals(366, graph.single { it.days.first().day.year == 2024 }.days.size)
        assertEquals(LocalDate.of(2025, 12, 31), graph[graph.lastIndex-1].days.last().day)
        assertEquals(today.minusYears(1), today.shiftPeriod(3, -1, today))
    }
}
