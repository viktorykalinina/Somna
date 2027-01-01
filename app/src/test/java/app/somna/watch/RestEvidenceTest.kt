package app.somna.watch

import org.junit.Assert.*
import org.junit.Test

class RestEvidenceTest {
    private val now = 5_000_000L
    private val rest = RestEvidence(now - 130_000L, now - 10_000L, true)

    @Test fun missingOrStaleIsNotRest() {
        assertEquals(0L, restDeadline(now, emptyList()))
        assertEquals(0L, restDeadline(now + 180_000L, listOf(rest)))
        assertEquals(0L, restDeadline(now, listOf(rest.copy(end = now + 10_000L))))
        assertEquals(0L, restDeadline(now, listOf(rest.copy(start = now - 12_000L))))
    }

    @Test fun freshRestIsShortLivedAndMovementWinsTies() {
        assertEquals(now + 170_000L, restDeadline(now, listOf(rest)))
        val steps = rest.copy(resting = false)
        assertEquals(0L, restDeadline(now, listOf(steps, rest)))
        assertEquals(0L, restDeadline(now, listOf(rest, steps.copy(end = now))))
        assertEquals(now + 170_000L, restDeadline(now, listOf(steps.copy(end = rest.start), rest)))
    }

    @Test fun recordedPhasesAreNotLimitedToShortStepBins() {
        val phase = rest.copy(start = now - 45 * 60_000L)
        assertEquals(0L, restDeadline(now, listOf(phase)))
        assertEquals(now + 170_000L, restDeadline(now, listOf(phase.copy(sleepStage = true))))
        assertEquals(0L, restDeadline(now + 170_000L, listOf(phase.copy(sleepStage = true))))
        assertEquals(0L, restDeadline(now, listOf(phase.copy(sleepStage = true), rest.copy(resting = false))))
    }
}
