package app.somna.sound

import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class RecordingPlanTest {
    private val utc = ZoneOffset.UTC
    private val plan = RecordingPlan()
    private fun time(iso: String) = Instant.parse(iso).toEpochMilli()

    @Test fun validDailyWindowsIncludeOneMinuteAndTwelveHours() {
        assertTrue(RecordingPlan(1439, 0).valid)
        assertTrue(RecordingPlan(0, 720).valid)
        assertFalse(RecordingPlan(0, 721).valid)
        assertFalse(RecordingPlan(720, 1).valid)
        assertFalse(RecordingPlan(60, 60).valid)
        assertFalse(RecordingPlan(-1, 10).valid)
        assertFalse(RecordingPlan(1439, 1440).valid)
        assertThrows(IllegalArgumentException::class.java) { RecordingPlan(0, 0).window(0, utc) }
    }

    @Test fun scheduledStartAndEndAcrossMidnightAndNextNight() {
        val start = time("2026-12-31T23:00:00Z")
        val end = time("2027-01-01T07:00:00Z")
        val window = plan.window(start - 1, utc)
        assertEquals(SoundWindow(start, end), window)
        assertFalse(start - 1 in window)
        assertTrue(start in window)
        assertEquals(window, plan.window(end - 1, utc))
        assertFalse(end in window)
        assertEquals(start + 86_400_000L, plan.window(end, utc).start)
    }

    @Test fun schedulePausesWhileUsingPhoneAndResumesOnlyInsideTheSameWindow() {
        val at = time("2026-12-31T00:30:35Z")
        val window = plan.window(at, utc)
        val start = window.start
        assertFalse(window.canRecord(at, start, PhoneState.ACTIVE))
        assertFalse(window.canRecord(at, start, PhoneState.LOCKED))
        assertTrue(window.canRecord(at, start, PhoneState.SCREEN_OFF))
        assertFalse(window.canRecord(at + 1, start, PhoneState.ACTIVE))
        assertTrue(window.canRecord(at + 2, start, PhoneState.SCREEN_OFF))
        assertFalse(window.canRecord(window.end, start, PhoneState.SCREEN_OFF))
        assertFalse(window.canRecord(at, at + 10, PhoneState.SCREEN_OFF))
        assertTrue(window.canRecord(at + 10, at + 10, PhoneState.SCREEN_OFF))
        assertFalse(window.canRecord(start - 1, start, PhoneState.SCREEN_OFF))
    }

    @Test fun movingClockBackDoesNotReenterExhaustedWindow() {
        val now = time("2026-12-31T23:30:00Z")
        val spent = plan.window(now, utc)
        assertEquals(spent, plan.nextWindow(now, utc, null))
        assertEquals(spent.start + 86_400_000L, plan.nextWindow(now, utc, spent).start)
    }

    @Test fun daytimeScheduleReevaluatesAfterTravel() {
        val shift = RecordingPlan(8 * 60, 13 * 60)
        val now = time("2026-08-01T02:00:00Z")
        assertFalse(now in shift.window(now, utc))
        assertTrue(now in shift.window(now, ZoneId.of("Asia/Ho_Chi_Minh")))
    }

    @Test fun daylightSavingGapAndRepeatedHourNeverExtendRecordingPastLimit() {
        val zone = ZoneId.of("Europe/Berlin")
        val gap = time("2026-03-29T01:00:00Z")
        assertEquals(gap, RecordingPlan(150, 210).window(gap, zone).start)
        assertTrue(RecordingPlan(140, 170).window(gap - 1, zone).start > gap)
        val autumn = time("2026-10-25T01:20:00Z")
        val fall = RecordingPlan(20 * 60, 8 * 60).window(autumn, zone)
        assertEquals(MAX_SESSION_MS, fall.end - fall.start)
        assertFalse(fall.end in RecordingPlan(20 * 60, 8 * 60).window(fall.end, zone))
        assertEquals(time("2026-10-25T00:10:00Z"), RecordingPlan(130, 200).window(autumn, zone).start)
    }
}
