package app.somna.ui

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class SomnaCalendarTest {
    @Test fun gridsRespectFirstDayOfWeekAcrossYearAndLeapDay() {
        val january = YearMonth.of(2027, 1)
        assertEquals(LocalDate.of(2026, 12, 28), january.calendarDays(1).first())
        assertEquals(LocalDate.of(2026, 12, 27), january.calendarDays(7).first())
        for (weekStart in listOf(1, 7)) {
            for (number in 0L..47L) {
                val month = YearMonth.of(2024, 1).plusMonths(number)
                val grid = month.calendarDays(weekStart)
                assertEquals(42, grid.size)
                assertEquals(weekStart, grid.first().dayOfWeek.value)
                assertEquals(month.lengthOfMonth(), grid.count { YearMonth.from(it) == month })
                assertTrue(grid.zipWithNext().all { (a, b) -> a.plusDays(1) == b })
            }
        }
    }

    @Test fun navigationStopsAtBothEdgesWithoutRelyingOnTimeZoneOrUtcMidnight() {
        val bounds = CalendarBounds(LocalDate.of(1997, 8, 1), LocalDate.of(2026, 3, 31))
        val first = YearMonth.from(bounds.first)
        val last = YearMonth.from(bounds.last)
        for (panel in CalendarPanel.entries) {
            assertNull(bounds.step(first, panel, -1))
            assertNull(bounds.step(last, panel, 1))
            assertNotNull(bounds.step(last, panel, -1))
        }
        assertEquals(last, bounds.step(YearMonth.of(2025, 12), CalendarPanel.MONTHS, 1))
        assertEquals(first, bounds.step(YearMonth.of(1998, 1), CalendarPanel.MONTHS, -1))
        assertEquals(last, bounds.step(YearMonth.of(2015, 12), CalendarPanel.YEARS, 1))
        assertFalse(bounds.contains(last.plusMonths(1)))
        assertTrue(bounds.contains(first))
        assertTrue(bounds.contains(last))
    }

    @Test fun yesterdayCutoffPreventsOpeningTheNextMonthEvenOnFirstOfMonth() {
        val first = LocalDate.of(2024, 3, 1)
        val limit = CalendarBounds(LocalDate.of(1900, 1, 1), first.minusDays(1))
        val february = YearMonth.of(2024, 2)
        assertEquals(february, limit.clamp(YearMonth.from(first)))
        assertNull(limit.step(february, CalendarPanel.DAYS, 1))
        assertTrue(LocalDate.of(2024, 2, 29) in limit.first..limit.last)
        assertFalse(first in limit.first..limit.last)
    }
}
