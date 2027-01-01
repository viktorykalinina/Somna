package app.somna.reminder

import app.somna.data.*
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class ReminderPolicyTest {
    private val date = LocalDate.of(2026, 12, 30)
    private val d = date.toEpochDay()
    private val morning = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() + 10 * HOUR
    private val opened = ReminderState().opened(d)
    private fun ReminderState.decide(offset: Int = 0, hour: Int = 10, automatic: Boolean = false,
        recorded: Boolean = false, now: Long = morning + offset * 24 * HOUR) =
        decide(d + offset, hour, now, recorded, automatic)

    @Test fun waitsForFirstUseAndHonorsOptOut() {
        assertFalse(ReminderState().decide(automatic = true).send)
        assertFalse(opened.copy(enabled = false).decide().send)
    }

    @Test fun quietHoursAndBothKindsOfReminder() {
        assertFalse(opened.decide(hour = 6, automatic = true).send)
        assertTrue(opened.decide(hour = 7, automatic = true).send)
        assertFalse(opened.decide(hour = 9).send)
        assertTrue(opened.decide().send)
        assertTrue(opened.decide(hour = 20).send)
        assertFalse(opened.decide(hour = 21).send)
        assertFalse(opened.decide(recorded = true, automatic = true).send)
        assertFalse(opened.decide(recorded = true).send)
    }

    @Test fun threeSkippedDaysThenSilenceUntilRealUse() {
        var memory = opened
        for (n in 1..3) memory = memory.decide(n).also { assertTrue(it.send) }.state
        assertFalse(memory.decide(4).send)
        assertFalse(memory.decide(5, automatic = true).send)
        assertTrue(memory.opened(d + 5).decide(5).send)
    }

    @Test fun automaticProposalExtendsOnlyAnActiveWindowEvenAfterTodaysNotice() {
        val posted = opened.decide(3).state
        val update = posted.decide(3, automatic = true)
        assertFalse(update.send)
        assertTrue(update.state.decide(6).send)
        assertFalse(update.state.decide(7).send)
    }

    @Test fun powerOffNeverReplaysOldDaysOrDuplicatesCurrentDay() {
        assertFalse(opened.decide(8).send)
        val after = opened.opened(d + 8).decide(8)
        assertTrue(after.send)
        assertEquals(d + 8, after.state.sentDay)
        assertFalse(after.state.opened(d + 8).decide(8).send)
        assertFalse(after.state.decide(8, automatic = true).send)
        assertFalse(after.state.decide(9, now = morning + 192 * HOUR + 1).send)
        assertTrue(after.state.decide(9).send)
    }

    @Test fun archivesAndDeselectionDoNotOpenCheckIn() {
        val part = Part(morning - 8 * HOUR, morning, 10, false, "Z", "Z")
        val idle = Group("p", null, listOf(part), false)
        val sleep = idle.copy(parts = listOf(part.copy(selected = true)))
        assertTrue(changedSleepIds(listOf(idle), listOf(idle)).isEmpty())
        assertEquals(setOf("p"), changedSleepIds(listOf(idle), listOf(sleep)))
        assertTrue(changedSleepIds(listOf(sleep), listOf(idle)).isEmpty())
        assertTrue(changedSleepIds(listOf(sleep), listOf(sleep)).isEmpty())
    }

    @Test fun checkInUsesActualSavedWakeDateAcrossZonesAndJoinedNights() {
        val prior = Part(morning - 12 * HOUR, morning - 11 * HOUR, 0, true, "Z", "Z")
        val later = Part(morning - 9 * HOUR, morning - 3 * HOUR, 0, true, "Z", "Z")
        val diary = Diary(reviews = mapOf("early" to Entry(listOf(prior), morning),
            "late" to Entry(listOf(later), morning)))
        val journal = Journal(diary, ZoneOffset.ofHours(-10), morning)
        assertEquals(date, journal.savedWakeDay(setOf("early")))
        assertNull(journal.savedWakeDay(setOf("other")))
    }

    @Test fun oldDataAndTimeZoneChangesDoNotRepeatANotice() {
        val sent = opened.decide().state
        assertFalse(sent.opened(d - 1).decide(-1, now = morning + 12 * HOUR).send)
        assertFalse(sent.opened(d + 1).decide(1, now = morning + 10 * HOUR - 1).send)
        assertTrue(sent.opened(d + 1).decide(1, now = morning + 10 * HOUR).send)
        assertFalse(sent.opened(d + 1).decide(1, now = morning - 1).send)
    }

    @Test fun anEditedOrNewSleepPromptsButZeroMinutesOfSleepDoesNot() {
        val p = Part(morning - HOUR, morning, 10, true, "Z", "Z")
        val group = Group("manual", null, listOf(p), true)
        fun edit(delay: Int) = group.copy(parts = listOf(p.copy(delay = delay)))
        assertEquals(setOf("manual"), changedSleepIds(emptyList(), listOf(group)))
        assertEquals(setOf("manual"), changedSleepIds(listOf(group), listOf(edit(0))))
        assertTrue(changedSleepIds(listOf(group), listOf(edit(60))).isEmpty())
    }

    @Test fun nightInTransitUsesDestinationDateNotCurrentPhoneDate() {
        val wake = morning - 9 * HOUR
        val part = Part(wake - 8 * HOUR, wake, 5, true, "+08:00", "-04:00")
        val diary = Diary(reviews = mapOf("flight" to Entry(listOf(part), morning)))
        val journal = Journal(diary, ZoneOffset.UTC, morning)
        assertEquals(date.minusDays(1), journal.savedWakeDay(setOf("flight")))
    }

    @Test fun aConfirmedZeroDayNeedsNoReviewEvenWithWatchData() {
        val diary = Diary(noSleep = mapOf(date.toString() to NoSleep(true, morning)))
        val journal = Journal(diary, ZoneOffset.UTC, morning)
        assertFalse(opened.decide(automatic = true, recorded = journal.daily(date).recorded).send)
    }
}
