package app.somna.widget

import app.somna.data.*
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class WidgetLayoutTest {
    private val home = WidgetSize(180f, 110f)
    private val foldable = listOf(home, WidgetSize(94f, 183f), WidgetSize(344f, 179f), WidgetSize(241f, 57f))

    @Test fun allFourLauncherSizesAreKeptAndInvalidDuplicatesAreIgnored() {
        val sizes = widgetSizes(foldable + home + WidgetSize(Float.NaN, 110f) + WidgetSize(60f, 0f), home)
        assertTrue(sizes.exact)
        assertEquals(foldable, sizes.items)
        assertEquals(16, widgetSizes((1..40).map { WidgetSize(100f + it, 124f) }, home).items.size)
    }

    @Test fun portraitAndLandscapeFallbackWhenHostGivesBoundsOnly() {
        val result = widgetSizes(emptyList(), home, minWidth = 145, maxWidth = 301, minHeight = 49, maxHeight = 171)
        assertFalse(result.exact)
        assertEquals(listOf(WidgetSize(145f, 171f), WidgetSize(301f, 49f)), result.items)
        assertEquals(listOf(home), widgetSizes(emptyList(), home).items)
        assertEquals(listOf(WidgetSize(201f, 110f)), widgetSizes(emptyList(), home, minWidth = 201).items)
        assertEquals(listOf(home), widgetSizes(emptyList(), home, minWidth = -10, maxHeight = 99999).items)
    }

    @Test fun sizesAreNativeWhenBudgetAllowsAndLargerVariantsShareTheBudget() {
        val native = widgetSizes(listOf(WidgetSize(500f, 250f)), home)
        assertEquals(1500 to 750, native.pixels(0, 3f, 1080, 2400))
        val huge = widgetSizes(foldable + WidgetSize(1100f,1200f), home)
        val total = huge.items.indices.sumOf {
            val (x, y) = huge.pixels(it, 5f, 720, 1280)
            val area = huge.items[it]
            assertTrue(x > 0 && y > 0)
            assertEquals(area.width / area.height, x.toFloat()/y, .08f)
            x*y
        }
        assertTrue(total < 720 * 1280 * 1.5)
    }

    @Test fun calendarWeekUsesRecordedDaysAndTodayShowsProgress() {
        val today = LocalDate.of(2027, 1, 6)
        val end = today.atTime(8, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val diary = Diary(noSleep = listOf(-3L, -2L, 1L).associate { today.plusDays(it).toString() to NoSleep(true, 9) },
            reviews = mapOf("manual" to Entry(listOf(Part(end - 8*HOUR, end, 0, true)), end)))
        val data = Journal(diary, ZoneOffset.UTC, end).widgetSummary(today)
        assertEquals(7, data.week.days.size)
        assertEquals(today.minusDays(2), data.week.days.first().day)
        assertEquals(today.plusDays(4), data.week.days.last().day)
        assertEquals(2, data.week.count)
        assertEquals(4 * HOUR, data.week.average)
        assertEquals(SleepRating.LOW, data.week.days.first().rating)
        assertNull(data.week.days[1].rating)
        assertEquals(1f, data.today.progress)
        val blank = Journal(Diary(), ZoneOffset.UTC, end).widgetSummary(today)
        assertEquals(0, blank.week.count)
        assertNull(blank.today.progress)
        assertEquals(0f, data.week.days.first().progress)
    }

    @Test fun bothWidgetsUseValidDefaultDimensionsAndDistinctDestinations() {
        assertEquals(listOf(WidgetKind.TODAY, WidgetKind.WEEK), WidgetKind.entries)
        assertTrue(WidgetKind.TODAY.history)
        assertFalse(WidgetKind.WEEK.history)
        for (kind in WidgetKind.entries) {
            assertEquals(listOf(kind.defaultSize), widgetSizes(emptyList(), kind.defaultSize).items)
        }
    }
}
