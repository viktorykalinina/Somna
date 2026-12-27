package app.somna.watch

import app.somna.data.Diary
import app.somna.data.Entry
import app.somna.data.Group
import app.somna.data.HOUR
import app.somna.data.Journal
import app.somna.data.Part
import app.somna.ui.intersects
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchSetupTest {
    private val zone = ZoneOffset.UTC
    private val today = LocalDate.of(2026, 5, 17)
    private val day = today.atStartOfDay(zone).toInstant().toEpochMilli()
    private val night = WatchSession(
        day - HOUR, day + 7 * HOUR,
        listOf(WatchSpan(day - HOUR, day + HOUR), WatchSpan(day + 2 * HOUR, day + 6 * HOUR)),
        "watch", "night",
    )
    private val sleep = listOf(night)
    private val steps = listOf(WatchSteps(day + HOUR, day + 2 * HOUR, 7, "band"))
    private val now = day + 12 * HOUR

    @Test fun optionalStepsDoNotExpandTheDefaultSleepRequest() {
        val onlySleep = requestedPermissions(sleep = true, steps = false)
        assertEquals(setOf("android.permission.health.READ_SLEEP"), onlySleep)
        assertEquals(setOf("android.permission.health.READ_STEPS"), requestedPermissions(false, true))
        assertEquals(watchPermissions, requestedPermissions(true, true))
        val result = watchResult(onlySleep, onlySleep, emptySet(), sleep, steps, now)
        assertTrue(result.connected)
        assertEquals(WatchStatus.READY, result.status)
        assertEquals(sleep, result.sessions)
        assertTrue(result.steps.isEmpty())
        assertEquals(now, result.checkedAt)
    }

    @Test fun revokedDuringReadClearsOnlyRevokedData() {
        val result = watchResult(watchPermissions, setOf(stepsPermission), emptySet(), sleep, steps, now)
        assertEquals(WatchStatus.READY, result.status)
        assertEquals(setOf(stepsPermission), result.granted)
        assertTrue(result.sessions.isEmpty())
        assertEquals(steps, result.steps)
    }

    @Test fun completeRevocationDoesNotReportAFreshSync() {
        val result = watchResult(watchPermissions, emptySet(), emptySet(), sleep, steps, now)
        assertEquals(WatchStatus.REVOKED, result.status)
        assertFalse(result.connected)
        assertTrue(result.sessions.isEmpty() && result.steps.isEmpty())
        assertNull(result.checkedAt)
    }

    @Test fun sourceFailuresDoNotHideTheOtherTypeOrClaimSuccess() {
        fun result(failed: Set<String>) =
            watchResult(watchPermissions, watchPermissions, failed, sleep, steps, now)
        val withoutSteps = result(setOf(stepsPermission))
        assertEquals(WatchStatus.STEPS_FAILED, withoutSteps.status)
        assertEquals(sleep, withoutSteps.sessions)
        assertTrue(withoutSteps.steps.isEmpty())
        val withoutSleep = result(setOf(sleepPermission))
        assertEquals(WatchStatus.SLEEP_FAILED, withoutSleep.status)
        assertEquals(steps, withoutSleep.steps)
        assertTrue(withoutSleep.sessions.isEmpty())
        val failed = result(watchPermissions)
        assertEquals(WatchStatus.READ_FAILED, failed.status)
        assertNull(failed.checkedAt)
        assertTrue(failed.sessions.isEmpty() && failed.steps.isEmpty())
    }

    @Test fun emptyReadAndPausedStateAreDifferent() {
        val empty = watchResult(watchPermissions, watchPermissions, emptySet(), emptyList(), emptyList(), now)
        assertEquals(WatchStatus.READY, empty.status)
        assertEquals(now, empty.checkedAt)
        val paused = watchResult(watchPermissions, watchPermissions, emptySet(), sleep, steps, now).paused()
        assertTrue(paused.enabled)
        assertTrue(paused.sessions.isEmpty() && paused.steps.isEmpty())
        assertNull(paused.checkedAt)
        assertFalse(paused.copy(status = WatchStatus.CHECKING).paused().busy)
    }

    @Test fun reviewOpensLatestUnreviewedDayUsingLastAsleepStage() {
        val nap = night.copy(
            id = "nap", start = day - 3 * HOUR, end = day + HOUR,
            asleep = listOf(WatchSpan(day - 3 * HOUR, day - 2 * HOUR)),
        )
        val future = night.copy(
            id = "future", start = day + 24 * HOUR, end = day + 25 * HOUR,
            asleep = listOf(WatchSpan(day + 24 * HOUR, day + 25 * HOUR)),
        )
        val sessions = listOf(night, future, nap, night.copy(id = "awake", asleep = emptyList()))
        assertEquals(today, newestSuggestion(sessions, Journal(Diary(), zone), today))
        val archived = Entry(listOf(Part(night.start, night.end, 0, false)), now)
        val diary = Diary(reviews = mapOf("watch-night" to archived))
        assertEquals(today.minusDays(1), newestSuggestion(sessions, Journal(diary, zone), today))
        assertNull(newestSuggestion(listOf(night, future), Journal(diary, zone), today))
    }

    @Test fun awakeGapAndBoundariesAreNotSleepConflicts() {
        fun selected(start: Long, end: Long) =
            Group("other", null, listOf(Part(start, end, 0, true)), false)
        assertFalse(night.intersects(selected(day + HOUR, day + 2 * HOUR)))
        assertFalse(night.intersects(selected(day + 6 * HOUR, day + 7 * HOUR)))
        assertTrue(night.intersects(selected(day + HOUR - 1, day + 2 * HOUR)))
    }
}
