package app.somna.tracking

import app.somna.data.ScreenSpan
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineTest {
    private val minute = TimeUnit.MINUTES.toMillis(1)
    private val day = TimeUnit.DAYS.toMillis(1)

    @Test
    fun emptyLogOrSingleTransitionDoesNotImplyAnyDuration() {
        assertEquals(Timeline(emptyList(), null), reconstruct(emptyList()))
        val off = Transition(minute, false)
        assertEquals(Timeline(emptyList(), off), reconstruct(listOf(off)))
    }

    @Test
    fun reportsBothStatesWithoutFilteringShortPausesOrRoundingToMinutes() {
        val log = listOf(
            Transition(1, true), Transition(5001, false),
            Transition(5001 + 15 * minute, true), Transition(30 * minute, false),
            Transition(45 * minute + 1, true),
        )
        val timeline = reconstruct(log.reversed())
        assertEquals(
            listOf(
                ScreenSpan(1, 5001, true),
                ScreenSpan(5001, 5001 + 15 * minute, false),
                ScreenSpan(5001 + 15 * minute, 30 * minute, true),
                ScreenSpan(30 * minute, 45 * minute + 1, false),
            ),
            timeline.spans,
        )
        assertEquals(log.last(), timeline.open)
    }

    @Test
    fun nightStaysWholeAcrossMidnightAndOverlappingImports() {
        val on = Transition(day - 3 * minute, true)
        val off = Transition(day - minute, false)
        val wake = Transition(day + 480 * minute, true)
        val before = reconstruct(listOf(on, off))
        val start = queryStart(wake.time + minute, day, before.open?.time)
        val log = listOf(on, off, wake)
        val after = reconstruct(log.filter { it.time >= start })
        assertEquals(listOf(ScreenSpan(off.time, wake.time, false)), after.spans)
        assertEquals(reconstruct(log).spans, before.spans + after.spans)
        assertEquals(after, reconstruct(listOf(off, off, wake, wake)))
    }

    @Test
    fun noFabricatedIntervalIfPreviousOpeningExpiredFromSystemLog() {
        val wake = Transition(4 * day, true)
        val start = queryStart(4 * day + 1000, 3 * day, day)
        assertEquals(day, start)
        assertTrue(reconstruct(listOf(wake)).spans.isEmpty())
    }

    @Test
    fun shutdownAndStartupEachInvalidatePendingInterval() {
        val off = Transition(1000, false)
        val gap = Transition(2000, null)
        val on = Transition(3000, true)
        assertNull(reconstruct(listOf(off, gap)).open)
        assertEquals(Timeline(emptyList(), on), reconstruct(listOf(off, gap, on)))
        val subsequent = Transition(5000, false)
        assertEquals(
            listOf(ScreenSpan(on.time, subsequent.time, true)),
            reconstruct(listOf(off, gap, Transition(2200, null), on, subsequent)).spans,
        )
    }

    @Test
    fun conflictingAndRepeatedTransitionsCannotInflateAnInterval() {
        val off = Transition(1000, false)
        val on = Transition(3000, true)
        assertTrue(reconstruct(listOf(off, Transition(1000, true), on)).spans.isEmpty())
        assertTrue(reconstruct(listOf(off, Transition(3000, null), on)).spans.isEmpty())
        assertEquals(
            listOf(ScreenSpan(2000, 3000, false)),
            reconstruct(listOf(off, Transition(2000, false), on)).spans,
        )
    }

    @Test
    fun replayRespectsRetentionBootAndClockRollback() {
        val now = 20 * day
        assertEquals(10 * day, queryStart(now, null, null))
        assertEquals(10 * day, queryStart(now, day, day))
        assertEquals(10 * day, queryStart(now, now + 1, now))
        assertEquals(now - 5 * minute, queryStart(now, now, null))
        assertEquals(now - 3000, queryStart(now, now - 1000, now - day, now - 3000))
        assertEquals(now - 3000, queryStart(now, null, null, now - 3000))
    }
}
