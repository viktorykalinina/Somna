package app.somna.widget

import app.somna.data.*
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class WidgetSummaryTest {
    private val today = LocalDate.of(2026, 12, 23)
    private val midnight = today.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    private fun summary(diary: Diary) = Journal(diary, ZoneOffset.UTC).widgetSummary(today)

    @Test fun overlapAcrossMidnightAndLatencyMatchHistory() {
        val diary = Diary(reviews = mapOf(
            "manual" to Entry(listOf(Part(midnight - HOUR, midnight + HOUR, 10, true)), 5),
            "watch-one" to Entry(listOf(Part(midnight, midnight + 7 * HOUR, 0, true)), 4),
        ), goals = mapOf(today.toString() to Setting(450, 3)))
        val result = summary(diary)
        assertEquals(470 * MINUTE, result.today.total)
        assertEquals(450 * MINUTE, result.today.goal)
        assertEquals(470 * MINUTE, result.week.average)
        assertEquals(1, result.week.count)
    }

    @Test fun explicitZeroCountsAndMissingAndFutureDatesDoNot() {
        val diary = Diary(noSleep = listOf(-3L, -1L, 1L).associate { today.plusDays(it).toString() to NoSleep(true, 7) })
        val monday = summary(diary)
        assertFalse(monday.today.recorded)
        assertEquals(7, monday.week.days.size)
        assertEquals(1, monday.week.count)
        val sunday = summary(diary.copy(weekStart = WeekStart(7, 3)))
        assertEquals(today.minusDays(3), sunday.week.days.first().day)
        assertEquals(2, sunday.week.count)
        assertEquals(0L, sunday.week.average)
        assertFalse(sunday.week.days.last().recorded)
        assertFalse(sunday.week.days[4].recorded)
    }
}

class WidgetSizeTest {
    @Test fun bitmapFitsWidgetMemoryEvenOnWideOrHighDensityLaunchers() {
        val normal = widgetPixels(170f, 145f, 2f)
        assertEquals(340 to 290, normal)
        val (w, h) = widgetPixels(500f, 250f, 4f)
        assertTrue(w * h <= 400000)
        assertEquals(2f, w.toFloat() / h, 0.01f)
    }
}
