package app.somna.data

import app.somna.ui.chartPeriods
import app.somna.widget.widgetSummary
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class SleepRatingTest {
    private val date = LocalDate.of(2026, 12, 26)
    private val zone = ZoneOffset.UTC
    private val morning = date.atTime(10, 0).atZone(zone).toInstant().toEpochMilli()

    private fun rating(minutes: Int, remainder: Long = 0L) =
        Daily(date, listOf(Range(morning - minutes * MINUTE - remainder, morning)), 8 * HOUR, true).rating

    @Test fun everyAgeBandUsesBothNsfRangesWithInclusiveLimits() {
        fun check(age: IntRange, lower: Int, low: Int, high: Int, upper: Int, infant: Boolean = false) {
            for (n in age) {
                val profile = if (infant) SleepProfile("0", n.toString()) else SleepProfile(n.toString())
                val guide = requireNotNull(profile.sleepGuide)
                fun verify(minutes: Int, expected: SleepRating) {
                    assertEquals("$profile, $minutes", expected, guide.rate(minutes * MINUTE))
                }
                verify(0, SleepRating.LOW)
                verify(60 * lower - 1, SleepRating.LOW)
                verify(60 * lower, SleepRating.NEAR_LOW)
                verify(60 * low - 1, SleepRating.NEAR_LOW)
                verify(60 * low, SleepRating.RECOMMENDED)
                verify(60 * high, SleepRating.RECOMMENDED)
                verify(60 * high + 1, SleepRating.NEAR_HIGH)
                verify(60 * upper, SleepRating.NEAR_HIGH)
                verify(60 * upper + 1, SleepRating.HIGH)
            }
        }
        check(0..3, 11, 14, 17, 19, infant = true)
        check(4..11, 10, 12, 15, 18, infant = true)
        check(1..2, 9, 11, 14, 16)
        check(3..5, 8, 10, 13, 14)
        check(6..13, 7, 9, 11, 12)
        check(14..17, 7, 8, 10, 11)
        check(18..25, 6, 7, 9, 11)
        check(26..64, 6, 7, 9, 10)
        check(65..120, 5, 7, 8, 9)
    }

    @Test fun missingOrInvalidAgeUsesExplicitGeneralReference() {
        for (profile in listOf(SleepProfile(), SleepProfile("121"), SleepProfile("0"), SleepProfile("0", "12"))) {
            val journal = Journal(Diary(profile = profile), zone)
            assertTrue(journal.defaultGuide)
            assertEquals(SleepGuide.ADULT, journal.daily(date).guide)
        }
        assertFalse(Journal(Diary(profile = SleepProfile("26")), zone).defaultGuide)
    }

    @Test fun useTheSameWholeMinutesAsTheDisplayedDuration() {
        assertEquals(SleepRating.RECOMMENDED, rating(540, MINUTE - 1))
        assertEquals(SleepRating.NEAR_LOW, rating(419, MINUTE - 1))
        assertEquals(SleepRating.NEAR_HIGH, rating(600, MINUTE - 1))
    }

    @Test fun missingIsNeutralButExplicitZeroIsAlwaysLow() {
        val empty = Diary(goals = mapOf(date.toString() to Setting(15, 1)))
        assertNull(Journal(empty, zone).daily(date).rating)
        val zero = empty.markNoSleep(date, zone, true, morning)
        assertEquals(SleepRating.LOW, Journal(zero, zone).daily(date).rating)
        assertNull(Journal(zero.markNoSleep(date, zone, false, morning + 1), zone).daily(date).rating)
    }

    @Test fun stackedPeriodsAndWidgetsKeepTheGoalForEachDate() {
        fun night(end: Long) = Entry(listOf(Part(end - 8 * HOUR, end, 0, true)), morning)
        val diary = Diary(
            reviews = mapOf("a" to night(morning - 48 * HOUR), "b" to night(morning - 24 * HOUR), "c" to night(morning)),
            goals = mapOf(date.minusDays(1).toString() to Setting(525, 2), date.toString() to Setting(390, 3))
        )
        val journal = Journal(diary, zone)
        val expected = List(3) { SleepRating.RECOMMENDED }
        for (mode in 0..2) {
            val days = journal.chartPeriods(mode, date, date).flatMap { it.days }
            assertEquals(expected, days.mapNotNull { it.rating })
        }
        val widget = journal.widgetSummary(date)
        assertEquals(expected, widget.week.days.mapNotNull { it.rating })
        assertEquals(SleepRating.RECOMMENDED, widget.today.rating)
        assertEquals(listOf(480L, 525L, 390L), widget.week.days.filter { it.recorded }.map { it.goal / MINUTE })
        val child = Journal(diary.copy(profile = SleepProfile("5")), zone).widgetSummary(date)
        assertEquals(SleepRating.NEAR_LOW, child.today.rating)
        assertEquals(widget.today.goal, child.today.goal)
        assertNull(widget.week.days.last().rating)
    }

    @Test fun evaluateOnlyTheDailyUnionAfterSleepOnset() {
        val parts = listOf(Part(morning - 9 * HOUR, morning - 2 * HOUR, 60, true),
            Part(morning - 4 * HOUR, morning, 0, true))
        val diary = Diary(reviews = parts.mapIndexed { i, part -> "m$i" to Entry(listOf(part), morning) }.toMap())
        val daily = Journal(diary, zone).daily(date)
        assertEquals(8 * HOUR, daily.total)
        assertEquals(SleepRating.RECOMMENDED, daily.rating)
    }
}
