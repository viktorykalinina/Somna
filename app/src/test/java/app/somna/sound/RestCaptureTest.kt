package app.somna.sound

import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneOffset

class RestCaptureTest {
    private val gate = RestCapture()
    private val now = 1_800_000_000_000L
    private val start = 800_000L

    @Test fun restOnlyReplacesTheScheduleAfterExplicitChoice() {
        assertFalse(RecordingPlan().onRest)
        assertFalse(restoreRestMode(null, hasPlan = true))
        assertTrue(restoreRestMode(null, hasPlan = false))
        assertTrue(restoreRestMode(true, hasPlan = true))
        assertFalse(restoreRestMode(false, hasPlan = false))
        val rest = RecordingPlan(0, 0, onRest = true)
        assertTrue(rest.valid)
        assertFalse(rest.copy(onRest = false).valid)
        assertFalse(rest.copy(from = -1).valid)
        assertFalse(rest.copy(until = 1440).valid)
        assertThrows(IllegalArgumentException::class.java) { rest.window(now, ZoneOffset.UTC) }
    }

    @Test fun anyScreenPauseCanStartAndOnlyTheNextPauseRearmsTheLimit() {
        assertFalse(gate.evaluate(now, start, PhoneState.LOCKED, 0).record)
        val off = gate.evaluate(now + 1, start + 1, PhoneState.SCREEN_OFF, 0)
        assertEquals(start + 1 + MAX_SESSION_MS, off.untilElapsed)
        assertFalse(gate.evaluate(now + 2, start + 2, PhoneState.LOCKED, 0).record)
        assertTrue(gate.evaluate(now + 3, start + 3, PhoneState.SCREEN_OFF, 0).record)
        val last = start + 3 + MAX_SESSION_MS
        assertTrue(gate.evaluate(now - 600_000, last - 1, PhoneState.SCREEN_OFF, 0).record)
        assertFalse(gate.evaluate(now - 600_000, last, PhoneState.SCREEN_OFF, 0).record)
        assertFalse(gate.evaluate(now + 4, last + 1, PhoneState.SCREEN_OFF, now + 1000).record)
        assertFalse(gate.evaluate(now + 5, last + 2, PhoneState.LOCKED, 0).record)
        assertTrue(gate.evaluate(now + 6, last + 3, PhoneState.SCREEN_OFF, 0).record)
    }

    @Test fun watchSignalCanStartOnLockScreenAndEndsOnRevocationOrTimeout() {
        assertFalse(gate.evaluate(now, start, PhoneState.LOCKED, now).record)
        assertFalse(gate.evaluate(now, start, PhoneState.LOCKED, now - 1).record)
        assertFalse(gate.evaluate(now, start, PhoneState.LOCKED, now + 180_001).record)
        assertEquals(start + 60_000, gate.evaluate(now, start, PhoneState.LOCKED, now + 60_000).untilElapsed)
        assertFalse(gate.evaluate(now + 4, start + 4, PhoneState.LOCKED, 0).record)
        val signal = now + 100_000
        assertTrue(gate.evaluate(now, start + 6, PhoneState.LOCKED, signal).record)
        // Changing the system clock cannot extend a previously received signal.
        assertFalse(gate.evaluate(now - 40_000, start + 100_006, PhoneState.LOCKED, signal).record)
        assertFalse(gate.evaluate(now + 100_000, start + 100_007, PhoneState.LOCKED, signal).record)
    }

    @Test fun overlappingReasonsShareOneHardLimitAndDoNotRestartTheMicrophone() {
        val signal = now + 60_000
        assertTrue(gate.evaluate(now, start, PhoneState.LOCKED, signal).record)
        assertEquals(start + MAX_SESSION_MS, gate.evaluate(now + 7, start + 7, PhoneState.SCREEN_OFF, signal).untilElapsed)
        assertEquals(start + MAX_SESSION_MS, gate.evaluate(now + 10, start + 10, PhoneState.SCREEN_OFF, 0).untilElapsed)
        assertFalse(gate.evaluate(now + 11, start + 11, PhoneState.LOCKED, 0).record)
    }

    @Test fun watchOnlyExpiryRearmsTheNextEpisodeAfterTheHardLimit() {
        assertTrue(gate.evaluate(now, start, PhoneState.SCREEN_OFF, 0).record)
        val end = start + MAX_SESSION_MS
        val wall = now + MAX_SESSION_MS
        val spent = gate.evaluate(wall, end, PhoneState.LOCKED, wall + 5_000)
        assertFalse(spent.record)
        assertEquals(end + 5_000, spent.retryElapsed)
        assertFalse(gate.evaluate(wall + 5_000, end + 5_000, PhoneState.LOCKED, wall + 5_000).record)
        assertTrue(gate.evaluate(wall + 6_000, end + 6_000, PhoneState.SCREEN_OFF, 0).record)
    }

    @Test fun interruptedStreamWaitsBeforeRetryButNeverRetriesAnEndedPause() {
        assertTrue(gate.evaluate(now, start, PhoneState.SCREEN_OFF, 0).record)
        gate.interrupted(start + 10)
        val cooldown = gate.evaluate(now + 100, start + 100, PhoneState.SCREEN_OFF, 0)
        assertFalse(cooldown.record)
        assertEquals(start + 10 + 300_000, cooldown.retryElapsed)
        assertTrue(gate.evaluate(now + 300_010, start + 300_010, PhoneState.SCREEN_OFF, 0).record)
        gate.interrupted(start + 300_020)
        assertNull(gate.evaluate(now + 300_021, start + 300_021, PhoneState.LOCKED, 0).retryElapsed)
        assertFalse(gate.evaluate(now + 700_000, start + 700_000, PhoneState.LOCKED, 0).record)
    }

    @Test fun usingPhoneOverridesEvenFreshWatchSignalsUntilANewPause() {
        val signal = now + 60_000
        assertTrue(gate.evaluate(now, start, PhoneState.SCREEN_OFF, signal).record)
        assertFalse(gate.evaluate(now + 1, start + 1, PhoneState.ACTIVE, signal).record)
        assertFalse(gate.evaluate(now + 2, start + 2, PhoneState.ACTIVE, signal + 1).record)
        assertTrue(gate.evaluate(now + 3, start + 3, PhoneState.LOCKED, signal).record)
        assertFalse(gate.evaluate(now + 4, start + 4, PhoneState.ACTIVE, signal).record)
        assertTrue(gate.evaluate(now + 5, start + 5, PhoneState.SCREEN_OFF, 0).record)
    }

    @Test fun unavailablePhoneStateCannotAuthorizeRecording() {
        assertEquals(PhoneState.ACTIVE, PhoneState.resolve(null, true, false))
        assertEquals(PhoneState.ACTIVE, PhoneState.resolve(true, null, false))
        assertEquals(PhoneState.ACTIVE, PhoneState.resolve(true, false, false))
        assertEquals(PhoneState.SCREEN_OFF, PhoneState.resolve(false, null, true))
        assertEquals(PhoneState.LOCKED, PhoneState.resolve(true, true, false))
    }

    @Test fun dozeAndConflictingOrMissingDisplaysAreNotScreenOff() {
        for (interactive in listOf(false, true, null)) {
            for (displayOff in listOf(false, true, null)) {
                for (locked in listOf(false, true, null)) {
                    val state = PhoneState.resolve(interactive, locked, displayOff)
                    val off = interactive == false && displayOff == true
                    assertEquals(off, state.allowsAutoRecording(watchRest = false))
                    assertEquals(off, state == PhoneState.SCREEN_OFF)
                    assertEquals(off || (interactive == true && locked == true && displayOff == false),
                        state.allowsAutoRecording(watchRest = true))
                }
            }
        }
    }

    @Test fun oneTimeWaitingDoesNotLookLikeAnActiveMicOrAnAutomaticPlan() {
        val pending = Capture(manualWaiting = true)
        assertTrue(pending.waiting)
        assertEquals(0L, pending.start)
        assertFalse(pending.awaitingRest || pending.pausedForPhone)
        assertEquals(-1, pending.nextMinute)
    }

    @Test fun waitingForRestDoesNotUseTheScheduleClock() {
        val waiting = Capture(awaitingRest = true)
        assertTrue(waiting.waiting)
        assertEquals(-1, waiting.nextMinute)
        assertEquals(0L, waiting.start)
        assertTrue(Capture(nextMinute = 500).waiting)
        val phone = Capture(pausedForPhone = true)
        assertTrue(phone.waiting)
        assertFalse(phone.awaitingRest)
        assertEquals(-1, phone.nextMinute)
        assertEquals(0L, phone.start)
        assertFalse(Capture(start = now).waiting)
    }
}
