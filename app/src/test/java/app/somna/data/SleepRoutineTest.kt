package app.somna.data

import org.junit.Assert.*
import org.junit.Test
import java.time.*

class SleepRoutineTest {
    private val first = LocalDate.of(2026, 12, 7)
    private val zone = ZoneOffset.UTC
    private fun time(day: Int, minute: Int) =
        first.plusDays(day.toLong()).atStartOfDay(zone).toInstant().toEpochMilli() + minute * MINUTE
    private fun part(day: Int, a: Int, b: Int, delay: Int = 0) = Part(time(day, a), time(day, b), delay, true)
    private fun single(p: Part) = Entry(listOf(p), 1)
    private fun week(shift: (Int) -> Int = { 0 }) =
        (0..6).associate { "n$it" to single(part(it, -30 + shift(it), 450 + shift(it))) }
    private fun diary(entries: Map<String, Entry>, zeros: Set<Int> = emptySet()) =
        Diary(reviews = entries, noSleep = zeros.associate { first.plusDays(it.toLong()).toString() to NoSleep(true, 1) })
    private fun Diary.routine() = Journal(this, zone).sleepRoutine(first.plusDays(6))

    @Test fun repeatedHourDoesNotPaintAWholeDay() {
        val start = Instant.parse("2026-10-25T00:50:00Z").toEpochMilli()
        val pieces = Range(start, start + 20 * MINUTE).clockBars(ZoneId.of("Europe/Berlin"))
        assertEquals(listOf(Range(6 * HOUR, 6 * HOUR + 10 * MINUTE),
            Range(7 * HOUR - 10 * MINUTE, 7 * HOUR)), pieces)
    }

    @Test fun missedHourIsNotPaintedAndEveningBoundaryWraps() {
        val start = Instant.parse("2026-03-29T00:50:00Z").toEpochMilli()
        assertEquals(listOf(Range(6 * HOUR - 10 * MINUTE, 6 * HOUR),
            Range(7 * HOUR, 7 * HOUR + 10 * MINUTE)),
            Range(start, start + 20 * MINUTE).clockBars(ZoneId.of("Europe/Berlin")))
        assertEquals(listOf(Range(0, HOUR), Range(23 * HOUR, 24 * HOUR)),
            Range(time(0, 19 * 60), time(0, 21 * 60)).clockBars(zone))
    }

    @Test fun steadyNightAndSteadyNapArePerfectlyRegularAndHaveDifferentRoles() {
        val naps = (0..6).associate { "a$it" to single(part(it, 900, 930)) }
        val r = diary(week() + naps).routine()
        assertEquals(100.0, r.score!!, .000001)
        assertEquals(6, r.pairs)
        assertEquals(RoutineBand.HIGH, r.band)
        assertEquals(0L, r.onsetShift)
        assertEquals(0L, r.wakeShift)
        assertEquals(7 * 30 * MINUTE, r.napTotal)
        assertEquals(8 * HOUR, r.rows.first().mainTotal)
        assertEquals(0L, r.shortfall)
    }

    @Test fun oneThirtyMinuteNapChangesTwoPairsButDoesNotMoveWakeTime() {
        val r = diary(week() + ("nap" to single(part(2, 780, 810)))).routine()
        assertEquals(98.611111, r.score!!, .00001)
        assertEquals(0L, r.wakeShift)
        assertEquals(30 * MINUTE, r.napTotal)
    }

    @Test fun lateSplitAndOverlapRemainOneMainSleepWithActualAwakeGap() {
        val r = diary(mapOf("a" to single(part(0, 360, 600, 10)), "b" to single(part(0, 635, 875)),
            "c" to single(part(0, 700, 765)), "nap" to single(part(0, 1100, 1130)))).routine()
        val row = r.rows.first()
        assertEquals(time(0,370), row.main.first().start)
        assertEquals(time(0,875), row.main.last().end)
        assertEquals(470 * MINUTE, row.mainTotal)
        assertEquals(35 * MINUTE, row.awake)
        assertEquals(listOf(Range(time(0,600), time(0,635))), row.awakenings)
        assertEquals(30 * MINUTE, row.napTotal)
        assertEquals(row.daily.total, row.mainTotal + row.napTotal)
    }

    @Test fun oneHourGapInclusiveAndLongerExplicitAwakeningStayInMainSleep() {
        fun groups(gap: Int, explicit: Boolean): SleepDay {
            val a = part(0, 300, 600)
            val b = part(0, 600 + gap, 870)
            val entries = if (explicit) mapOf("one" to Entry(listOf(a,b), 1))
                else mapOf("a" to single(a), "b" to single(b))
            return diary(entries).routine().rows.first()
        }
        assertEquals(2, groups(60, false).main.size)
        assertEquals(1, groups(61, false).main.size)
        assertEquals(2, groups(100, true).main.size)
        assertEquals(100 * MINUTE, groups(100, true).awake)
    }

    @Test fun isolatedShortDaytimeNapIsNotMistakenForMainSleep() {
        val r = diary(mapOf("nap" to single(part(0,830,875)))).routine()
        assertTrue(r.rows.first().main.isEmpty())
        assertEquals(45 * MINUTE, r.napTotal)
        assertNull(r.score)
        assertNull(r.onsetShift)
    }

    @Test fun midnightShiftIsCircularAndUsesSleepOnsetAfterDelay() {
        val r = diary(mapOf("a" to single(part(0,-20,470,10)), "b" to single(part(1,10,490)))).routine()
        assertEquals(20 * MINUTE, r.onsetShift)
        assertEquals(20 * MINUTE, r.wakeShift)
        assertEquals(94.444444, r.score!!, .00001)
        assertNull(r.band)
    }

    @Test fun alternatingShiftsAndSingleLongWakeReduceRegularity() {
        val r = diary(week { if (it % 2 == 0) 0 else 180 }).routine()
        assertEquals(50.0, r.score!!, .00001)
        assertEquals(RoutineBand.LOW, r.band)
        val awake = diary(week() + ("n2" to Entry(listOf(part(2,-30,100), part(2,130,450)),1))).routine()
        assertEquals(98.611111, awake.score!!, .00001)
        assertEquals(30 * MINUTE, awake.shortfall)
        assertEquals(RoutineBand.MIDDLE, diary(week { (it % 2) * 60 }).routine().band)
    }

    @Test fun noBridgingMissingDatesOrAwardForSleeplessWeek() {
        val missing = diary(week() - "n1" - "n3" - "n5").routine()
        assertEquals(0, missing.pairs)
        assertNull(missing.score)
        assertNull(missing.band)
        assertEquals(0L, missing.shortfall)
        val zero = diary(emptyMap(), (0..6).toSet()).routine()
        assertNull(zero.score)
        assertNull(zero.band)
        assertEquals(56 * HOUR, zero.shortfall)
        val gap = diary(week() - "n3", setOf(3)).routine()
        assertEquals(6, gap.pairs)
        assertEquals(77.777778, gap.score!!, .00001)
        assertEquals(8 * HOUR, gap.shortfall)
    }

    @Test fun missingDayLosesTwoPairsAndAdultCutoffsDoNotApplyToChildren() {
        val r = diary(week() - "n2").routine()
        assertEquals(4, r.pairs)
        assertEquals(100.0, r.score!!, .001)
        assertNull(r.band)
        val child = diary(week()).copy(profile = SleepProfile("14")).routine()
        assertEquals(100.0, child.score!!, .001)
        assertNull(child.band)
    }

    @Test fun shortfallUsesEachDatesGoalAndLongNightDoesNotEraseShortNight() {
        val d = diary(mapOf("a" to single(part(0,0,360)), "b" to single(part(1,0,720)),
            "c" to single(part(2, 0, 420)))).withGoal(first.plusDays(1), 540, 4)
        assertEquals(4 * HOUR, d.routine().shortfall)
    }

    @Test fun dstDayIsExcludedInsteadOfMakingAnArtificialShift() {
        val ny = ZoneId.of("America/New_York")
        val start = LocalDate.of(2026, 3, 5)
        val data = (0..6).associate { i ->
            val date = start.plusDays(i.toLong())
            val a = date.atStartOfDay(ny).toInstant().toEpochMilli()
            val b = date.atTime(8,0).atZone(ny).toInstant().toEpochMilli()
            i.toString() to single(Part(a,b,0,true))
        }
        val r = Journal(diary(data), ny).sleepRoutine(start.plusDays(6))
        assertEquals(4, r.pairs)
        assertEquals(100.0, r.score!!, .00001)
        assertNull(r.band)
    }

    @Test fun continuityUsesOnlyAwakeTimeInsidePrimarySleepAndAgeSpecificWakeCounts() {
        fun assessment(age: String, vararg gaps: Int): Continuity? {
            var start = 0
            val parts = gaps.map { gap ->
                part(0, start, start + 60).also { start += 60 + gap }
            } + part(0, start, 480)
            return diary(mapOf("night" to Entry(parts, 1), "nap" to single(part(0,840,880))))
                .copy(profile = SleepProfile(age)).routine().rows.first().continuity
        }
        assertEquals(Continuity.STEADY, assessment("38", 20))
        assertEquals(Continuity.STEADY, assessment("38", 5, 5, 5, 5))
        assertEquals(Continuity.MIXED, assessment("38", 6, 6))
        assertEquals(Continuity.STEADY, assessment("65", 6, 6))
        assertEquals(Continuity.MIXED, assessment("38", 21))
        assertEquals(Continuity.FRAGMENTED, assessment("38", 41))
        assertEquals(Continuity.FRAGMENTED, assessment("38", 8, 8, 8, 8))
        assertNull(assessment("1", 5))
        assertNull(diary(emptyMap(), setOf(0)).routine().rows.first().continuity)
    }
}
