package app.somna.ui

import app.somna.data.*
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class HistoryDateTest {
    private val zone = ZoneId.of("Asia/Ho_Chi_Minh")
    private val yesterday = LocalDate.of(2026, 12, 26)
    private val today = yesterday.plusDays(1)
    private fun at(day: LocalDate, h: Int, m: Int) = day.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
    private val now = at(today, 13, 44)
    private fun evening(day: LocalDate) = Part(at(day, 17, 56), at(day, 19, 28), 10, true)

    @Test fun restoringTodayAfterMidnightFollowsTheClockButExplicitHistoryStaysPut() {
        val saved = historyChoice(yesterday, yesterday)
        assertEquals(today, historyDate(saved, today))
        assertEquals(yesterday, historyDate(historyChoice(yesterday, today), today))
        assertEquals(today, historyDate(historyChoice(today, today), today))
        assertEquals(today, historyDate(today.plusDays(1), today))
    }

    @Test fun completedEveningBelongsOnlyToYesterday() {
        val part = evening(yesterday)
        val diary = Diary(reviews = mapOf("manual" to Entry(listOf(part), part.end)))
        val journal = Journal(diary, zone, now)
        assertEquals(82 * MINUTE, journal.daily(yesterday).total)
        assertFalse(journal.daily(today).recorded)
        assertTrue(journal.sleepDraft(today).original.isEmpty())
    }

    @Test fun importedFutureSleepCannotCountOrBeOfferedBeforeItEnds() {
        val part = evening(today)
        val span = ScreenSpan(part.start, part.end, false)
        val extra = ScreenSpan(at(today, 19, 29), at(today, 19, 44), false)
        val stored = Diary(spans = listOf(span, extra), reviews = mapOf(span.id to Entry(listOf(part), part.end)))
        val diary = Diary().merged(Diary.decode(stored.encode()))
        val journal = Journal(diary, zone, now)
        assertEquals(0L, journal.daily(today).total)
        assertFalse(journal.daily(today).recorded)
        assertFalse(today in journal.recordedDays())
        assertTrue(journal.sleepDraft(today).original.isEmpty())
        assertTrue(journal.confirmedSleep.isEmpty())
        assertEquals(0, journal.period(today, today).count)
        assertEquals(0, Journal(diary, zone, part.end - 1).groups(today).size)
        assertEquals(82 * MINUTE, Journal(diary, zone, part.end).daily(today).total)
        assertEquals(2, Journal(diary, zone, extra.end).groups(today).size)
        assertEquals(stored.encode(), diary.encode())
    }

    @Test fun unfinishedMorningCannotPullYesterdaysEveningIntoToday() {
        val night = Part(at(yesterday, 21, 0), at(yesterday, 23, 0), 0, true)
        val morning = Part(at(today, 1, 0), at(today, 7, 0), 0, true)
        val diary = Diary(reviews = mapOf("a" to Entry(listOf(night), night.end), "b" to Entry(listOf(morning), morning.end)))
        val early = Journal(diary, zone, at(today, 6, 0))
        assertEquals(2 * HOUR, early.daily(yesterday).total)
        assertFalse(early.daily(today).recorded)
        assertEquals(8 * HOUR, Journal(diary, zone, now).daily(today).total)
    }

    @Test fun autoSelectionIgnoresFutureScreenEvents() {
        val completed = ScreenSpan(at(today, 10, 0), at(today, 12, 0), false)
        val later = ScreenSpan(at(today, 12, 6), at(today, 14, 0), false)
        val diary = Diary(spans = listOf(completed, later))
        val draft = Journal(diary, zone, now).sleepDraft(today)
        assertTrue(draft.autoIds.isEmpty())
        assertEquals(listOf(completed.id), draft.original.map { it.id })
        assertEquals(2, Journal(diary, zone, later.end).sleepDraft(today).autoIds.size)
    }

    @Test fun splitEntryIsNeverPartiallySavedOrCountedWhenClockMovesBack() {
        val parts = listOf(Part(at(today, 10, 0), at(today, 12, 0), 0, true),
            Part(at(today, 12, 20), at(today, 14, 0), 0, true))
        val source = ScreenSpan(parts.first().start, parts.last().end, false)
        val entry = Entry(parts, source.end)
        val diary = Diary(spans = listOf(source), reviews = mapOf(source.id to entry))
        val before = Journal(diary, zone, now)
        assertTrue(before.groups(today).isEmpty())
        assertFalse(before.daily(today).recorded)
        val after = Journal(diary, zone, source.end)
        assertEquals(parts, after.groups(today).single().parts)
        assertEquals(220 * MINUTE, after.daily(today).total)
    }
}
