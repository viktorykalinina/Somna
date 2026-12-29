package app.somna.ui

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class HistoryWeeksTest {
    private val today = LocalDate.of(2027, 1, 5)

    @Test fun swipePreservesWeekdayOverNewYear() {
        val weeks = HistoryWeeks(today, 1)
        val previous = weeks.move(today, weeks.count - 2)
        assertEquals(LocalDate.of(2026, 12, 29), previous)
        assertEquals(today, weeks.move(previous, weeks.count - 1))
    }

    @Test fun sundayIsInCurrentWeekOnlyForSundayStart() {
        val sunday = today.minusDays(2)
        for (start in listOf(1, 7)) {
            val weeks = HistoryWeeks(today, start)
            assertEquals(weeks.page(today) - (if (start == 1) 1 else 0), weeks.page(sunday))
        }
    }

    @Test fun incompleteWeekAndCalendarLimitsAreClamped() {
        val weeks = HistoryWeeks(today, 1)
        assertEquals(today, weeks.move(today.minusDays(2), weeks.count - 1))
        assertEquals(today, weeks.move(today.plusDays(3), weeks.count + 1))
        val first = LocalDate.of(1900, 1, 1)
        assertEquals(first, weeks.move(first, -1))
        assertEquals(0, weeks.page(first))
    }
}
