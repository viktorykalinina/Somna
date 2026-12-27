package app.somna.watch

import androidx.health.connect.client.records.SleepSessionRecord as HC
import app.somna.data.*
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SleepStagesTest {
    private val zone = ZoneOffset.UTC
    private val day = LocalDate.of(2026, 4, 9)
    private val midnight = day.atStartOfDay(zone).toInstant().toEpochMilli()
    private fun at(min: Int) = midnight + min * MINUTE
    private fun part(from: Int, to: Int, delay: Int = 0, selected: Boolean = true) =
        Part(at(from), at(to), delay, selected)
    private fun session(id: String, from: Int, to: Int, vararg stages: Stage) =
        WatchSession(at(from), at(to), sleepSpans(at(from), at(to), stages.toList()),
            "WATCH", id, stages = stages.toList())
    private fun stage(from: Int, to: Int, kind: Int) = Stage(at(from), at(to), kind)
    private fun diary(vararg parts: Part) = Diary(reviews = mapOf("watch-a" to Entry(parts.toList(), 1)))
    private fun List<SleepTimeline>.minutes(type: Signal) = flatMap { it.stages + it.screen }
        .filter { it.type == type }.sumOf { it.end - it.start } / MINUTE

    @Test fun splitNightUsesWakeDateAndDoesNotAddAwakeTimeToDiary() {
        val clock = session("a", -60, 420,
            stage(-60, 180, HC.STAGE_TYPE_LIGHT), stage(180, 190, HC.STAGE_TYPE_AWAKE_IN_BED),
            stage(190, 195, HC.STAGE_TYPE_OUT_OF_BED), stage(195, 200, HC.STAGE_TYPE_AWAKE),
            stage(200, 420, HC.STAGE_TYPE_REM))
        val journal = Journal(diary(part(-60, 180), part(200, 420)), zone)
        val timelines = sleepTimelines(journal, day, listOf(clock, clock))
        assertEquals(1, timelines.size)
        assertEquals(240L, timelines.minutes(Signal.LIGHT))
        assertEquals(20L, timelines.minutes(Signal.AWAKE))
        assertEquals(220L, timelines.minutes(Signal.REM))
        assertEquals(460 * MINUTE, journal.daily(day).total)
        assertTrue(sleepTimelines(journal, day.minusDays(1), listOf(clock)).isEmpty())
    }

    @Test fun editedBoundariesLatencyAndRemovedSleepAreRespected() {
        val clock = session("a", -60, 430, stage(-60, 430, HC.STAGE_TYPE_DEEP))
        val journal = Journal(diary(part(-50, 60, delay = 10), part(75, 300), part(300, 420, selected = false)), zone)
        val timelines = sleepTimelines(journal, day, listOf(clock))
        assertEquals(325L, timelines.minutes(Signal.DEEP))
        assertEquals(0L, timelines.minutes(Signal.AWAKE))
        assertEquals(at(-40), timelines.first().start)
        assertEquals(at(300), timelines.last().end)
    }

    @Test fun manualSleepAndNapKeepMissingUnknownAndUnspecifiedDistinct() {
        val clock = session("a", 0, 60,
            stage(30, 65, HC.STAGE_TYPE_SLEEPING), stage(10, 15, HC.STAGE_TYPE_UNKNOWN),
            stage(-5, 10, HC.STAGE_TYPE_DEEP))
        val nap = session("b", 600, 625, stage(600, 625, HC.STAGE_TYPE_LIGHT))
        val journal = Journal(Diary(reviews = mapOf(
            "manual" to Entry(listOf(part(0, 60)), 1),
            "overlap" to Entry(listOf(part(30, 60)), 2),
            "nap" to Entry(listOf(part(600, 625)), 3)
        )), zone)
        val timelines = sleepTimelines(journal, day, listOf(nap, clock))
        assertEquals(2, timelines.size)
        assertEquals(10L, timelines.minutes(Signal.DEEP))
        assertEquals(20L, timelines.minutes(Signal.NO_STAGE))
        assertEquals(30L, timelines.minutes(Signal.UNSPECIFIED))
        assertEquals(25L, timelines.minutes(Signal.LIGHT))
    }

    @Test fun noWatchesOrStageFreeSessionCannotTurnScreenEventsIntoStages() {
        val spans = listOf(ScreenSpan(at(-60), at(25), true), ScreenSpan(at(10), at(30), true),
            ScreenSpan(at(20), at(55), false))
        val journal = Journal(diary(part(0, 60)).copy(spans = spans), zone)
        for (devices in listOf(emptyList(), listOf(session("a", 0, 60)))) {
            val timelines = sleepTimelines(journal, day, devices)
            assertEquals(60L, timelines.minutes(Signal.NO_STAGE))
            assertEquals(30L, timelines.minutes(Signal.ON))
            assertEquals(25L, timelines.minutes(Signal.OFF))
            assertEquals(5L, timelines.minutes(Signal.NO_SCREEN))
            assertEquals(0L, timelines.minutes(Signal.AWAKE))
        }
    }

    @Test fun noSleepOrArchivedSessionNeverShowsDismissedStages() {
        val clock = session("a", 0, 60, stage(0, 60, HC.STAGE_TYPE_REM))
        val dismissed = diary(part(0, 60, selected = false))
        val zero = dismissed.markNoSleep(day, zone, true, at(420))
        for (diary in listOf(Diary(), dismissed, zero, diary(part(0, 60, delay = 60)))) {
            assertTrue(sleepTimelines(Journal(diary, zone), day, listOf(clock)).isEmpty())
        }
        val manual = dismissed.copy(reviews = dismissed.reviews + ("manual" to Entry(listOf(part(0, 40)), 2)))
        assertEquals(0L, sleepTimelines(Journal(manual, zone), day, listOf(clock)).minutes(Signal.REM))
    }

    @Test fun manualEntryDoesNotRestoreADeselectedWatchPart() {
        val clock = session("a", 0, 120, stage(0, 120, HC.STAGE_TYPE_LIGHT))
        val reviewed = diary(part(0, 40), part(40, 80, selected = false), part(80, 120))
        val manual = reviewed.copy(reviews = reviewed.reviews + ("manual" to Entry(listOf(part(0, 120)), 2)))
        val timelines = sleepTimelines(Journal(manual, zone), day, listOf(clock))
        assertEquals(80L, timelines.minutes(Signal.LIGHT))
        assertEquals(40L, timelines.minutes(Signal.NO_STAGE))
    }
}
