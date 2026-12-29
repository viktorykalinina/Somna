package app.somna.data

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DiaryTest {
    private val zone = ZoneOffset.UTC
    private val day = LocalDate.of(2026, 3, 1)
    private val midnight = day.atStartOfDay(zone).toInstant().toEpochMilli()
    private val now = midnight + 48 * HOUR

    private fun at(hour: Int, minute: Int = 0) = midnight + hour * HOUR + minute * MINUTE
    private fun off(start: Int, end: Int) = ScreenSpan(at(start), at(end), false)
    private fun nap(start: Int, end: Int) = Part(at(start), at(end), 0, true)
    private fun Group.select(value: Boolean) = copy(parts = parts.map { it.copy(selected = value) })
    private fun Diary.groups() = Journal(this, zone).groups(day)
    private fun Diary.daily() = Journal(this, zone).daily(day)

    @Test fun suggestsOnlyInactiveIntervalsStrictlyLongerThanFifteenMinutes() {
        val exact = ScreenSpan(midnight, at(0, 15), false)
        assertFalse(exact.suggested)
        assertFalse(exact.copy(end = exact.end - 1).suggested)
        assertTrue(exact.copy(end = exact.end + 1).suggested)
        assertFalse(exact.copy(end = at(9), active = true).suggested)
    }

    @Test fun delayIsBoundedByWholeMinutesAndCanConsumeTheEntireInterval() {
        val start = at(12)
        val end = at(12, 7)
        val delay = Diary().latency.minutes
        assertEquals(10, delay)
        val part = Part.create(start, end, delay, selected = true)
        assertEquals(7, part.delay)
        assertEquals(0L, part.duration)
        assertTrue(part.valid())
        assertEquals(7 * MINUTE, part.copy(delay = 0).duration)
        assertFalse(part.copy(delay = -1).valid())
        assertFalse(part.copy(delay = 8).valid())
        assertEquals(7, Part.create(start, end + 59_999, delay).maxDelay)
    }

    @Test fun zeroDefaultSurvivesReloadAndOnlyAffectsNewSleepPeriods() {
        val diary = Diary(spans = listOf(off(1, 7)))
        val original = Journal(diary, zone, now).groups(day)
        val saved = diary.saveBatch(original, listOf(original.single().select(true)), now, zone)
        val updated = saved.copy(latency = Setting(0, now + 1)).addSpans(listOf(off(13, 14)))
        val restored = Diary.decode(updated.encode())
        assertEquals(0, restored.latency.minutes)
        val groups = Journal(restored, zone, now + 2).groups(day)
        assertEquals(listOf(10, 0), groups.map { it.parts.single().delay })
        val withNap = restored.saveBatch(groups, groups.map { it.select(true) }, now + 2, zone)
        assertEquals(7 * HOUR - 10 * MINUTE, Journal(withNap, zone, now + 2).daily(day).total)
    }

    @Test fun splitNightPreservesBothDelaysAndExcludesTimeAwakeAfterReload() {
        val diary = Diary(spans = listOf(off(-2, 7)), latency = Setting(12, 1))
        val original = diary.groups()
        val night = original.single()
        assertEquals(12, night.parts.single().delay)
        val parts = night.parts.single().copy(delay = 0, selected = true)
            .split(at(2), at(2, 30), diary.latency.minutes)
        val saved = diary.saveBatch(original, listOf(night.copy(parts = parts)), now)
        val restored = Diary.decode(saved.encode()).copy(latency = Setting(25, now + 1))
        assertEquals(listOf(0, 12), restored.groups().single().parts.map { it.delay })
        assertEquals(listOf(Range(at(-2), at(2)), Range(at(2, 42), at(7))), restored.daily().sleeps)
        assertEquals(8 * HOUR + 18 * MINUTE, restored.daily().total)
        assertFalse(Journal(restored, zone).daily(day.minusDays(1)).recorded)
    }

    @Test fun splitKeepsNonemptyPartsAndClampsDelaysAtBothEnds() {
        val part = nap(1, 2).copy(delay = 10)
        val parts = part.split(at(1, 3), at(1, 55), 15)
        assertEquals(listOf(3, 5), parts.map { it.delay })
        assertTrue(parts.all { it.valid() && it.selected })
        assertThrows(IllegalArgumentException::class.java) { part.split(at(1), at(1, 2), 0) }
        assertThrows(IllegalArgumentException::class.java) { part.split(at(1, 2), at(2), 0) }
        assertThrows(IllegalArgumentException::class.java) { part.split(at(1, 3), at(1, 3), 0) }
        assertThrows(IllegalArgumentException::class.java) { part.split(at(1, 4), at(1, 3), 0) }
    }

    @Test fun multipleAwakeningsKeepDeselectedFragmentsInTheArchive() {
        val diary = Diary(spans = listOf(off(-2, 7)))
        val original = diary.groups()
        val (first, rest) = nap(-2, 7).split(at(-1), at(0, 15), 10)
        val (middle, last) = rest.split(at(3), at(3, 30), 5)
        val parts = listOf(first, middle.copy(selected = false), last)
        val draft = original.single().copy(parts = parts)
        val saved = Diary.decode(diary.saveBatch(original, listOf(draft), now).encode())
        assertEquals(parts.map { it.copy(startZone = ZoneId.systemDefault().id, endZone = ZoneId.systemDefault().id) }, saved.groups().single().parts)
        assertEquals(listOf(Range(at(-2), at(-1)), Range(at(3, 35), at(7))), saved.daily().sleeps)
        assertFalse(Journal(saved, zone).daily(day.minusDays(1)).recorded)
    }

    @Test fun nightInterruptedAcrossMidnightAndDaytimeNapCountOnWakeDay() {
        val diary = Diary(reviews = mapOf(
            "yesterday" to Entry(listOf(nap(-11, -10)), now),
            "evening" to Entry(listOf(nap(-3, -1)), now),
            "morning" to Entry(listOf(nap(1, 7)), now),
            "nap" to Entry(listOf(nap(13, 14)), now)
        ))
        val journal = Journal(diary, zone)
        assertEquals(HOUR, journal.daily(day.minusDays(1)).total)
        assertEquals(9 * HOUR, journal.daily(day).total)
        assertEquals(listOf("evening", "morning", "nap"), journal.groups(day).map { it.id })
    }

    @Test fun springClockChangeUsesElapsedTimeAndLocalWakeDate() {
        val berlin = ZoneId.of("Europe/Berlin")
        val sunday = LocalDate.of(2026, 3, 29)
        val start = sunday.minusDays(1).atTime(23, 0).atZone(berlin).toInstant().toEpochMilli()
        val end = sunday.atTime(7, 0).atZone(berlin).toInstant().toEpochMilli()
        val diary = Diary(reviews = mapOf("night" to Entry(listOf(Part(start, end, 0, true)), end)))
        assertEquals(7 * HOUR, Journal(diary, berlin).daily(sunday).total)
    }

    @Test fun saveArchivesOnlyShownSuggestionsAndSupportsRemovingAndRestoringSleep() {
        val first = off(1, 7)
        val skipped = off(8, 9)
        val nap = off(12, 13)
        val short = ScreenSpan(at(14), at(14, 15), false)
        val active = ScreenSpan(at(15), at(17), true)
        val tomorrow = off(25, 26)
        val diary = Diary(spans = listOf(first, skipped, nap, short, active, tomorrow))
        val original = diary.groups()
        val saved = diary.saveBatch(original, original.map {
            it.select(it.source == first || it.source == nap)
        }, now)
        assertEquals(setOf(first.id, skipped.id, nap.id), saved.reviews.keys)
        assertEquals(6 * HOUR + 40 * MINUTE, saved.daily().total)
        val archive = saved.groups().filter { it.reviewed }
        assertEquals(listOf(true, false, true), archive.map { it.selected })
        val changed = saved.saveBatch(archive, archive.map { it.select(it.source == skipped) }, now + 1)
        assertEquals(50 * MINUTE, changed.daily().total)
        assertEquals(listOf(false, true, false), changed.groups().filter { it.reviewed }.map { it.selected })
        assertFalse(changed.groups().any { !it.reviewed && it.source?.suggested == true })
        assertFalse(Journal(changed, zone).groups(day.plusDays(1)).single().reviewed)
    }

    @Test fun manualSleepWorksWhileScreenIsOnAndOverlapsAreCountedOnce() {
        val active = ScreenSpan(at(9), at(15), true)
        val diary = Diary(spans = listOf(active))
        assertFalse(diary.daily().recorded)
        val manual = Group("manual", null, listOf(nap(10, 13)), false)
        val saved = diary.saveBatch(diary.groups(), diary.groups() + manual, now)
        assertEquals(3 * HOUR, saved.daily().total)
        assertFalse(active.id in saved.reviews)
        val other = Diary(reviews = mapOf(
            "contained" to Entry(listOf(nap(11, 12)), now),
            "overlap" to Entry(listOf(nap(12, 14)), now)
        ))
        assertEquals(listOf(Range(at(10), at(14))), saved.merged(other).daily().sleeps)
    }

    @Test fun missingDayIsExcludedFromAverageWhileConfirmedZeroIsIncluded() {
        val diary = Diary(spans = listOf(off(12, 13)), reviews = mapOf(
            "night" to Entry(listOf(nap(24, 32)), now)
        ))
        val marked = diary.markNoSleep(day, zone, true, now)
        assertTrue(marked.groups().single().reviewed)
        val period = Journal(marked, zone).period(day.minusDays(1), day.plusDays(1))
        assertEquals(listOf(false, true, true), period.days.map { it.recorded })
        assertEquals(2, period.count)
        assertEquals(8 * HOUR, period.total)
        assertEquals(4 * HOUR, period.average)
        assertEquals(16 * HOUR, period.goal)
        val cleared = marked.markNoSleep(day, zone, false, now)
        assertFalse(cleared.daily().recorded)
        assertEquals(0L, Journal(cleared, zone).period(day, day).average)
        assertFalse(cleared.merged(marked).daily().recorded)
        assertThrows(IllegalArgumentException::class.java) {
            marked.markNoSleep(day.plusDays(1), zone, true, now)
        }
    }

    @Test fun addingSleepClearsExplicitZeroEvenWhenSleepIsLaterRemoved() {
        val local = ZoneId.systemDefault()
        val localDay = at(13).day(local)
        val diary = Diary().markNoSleep(localDay, local, true, now)
        val manual = Group("manual", null, listOf(nap(12, 13)), false)
        val added = diary.saveBatch(emptyList(), listOf(manual), now + 1)
        val groups = Journal(added, local).groups(localDay)
        val cleared = added.saveBatch(groups, groups.map { it.select(false) }, now + 2)
        assertFalse(Journal(cleared, local).daily(localDay).recorded)
    }

    @Test fun datedGoalsApplyInclusivelyAndRemainInHistoricalTotals() {
        val first = day.minusDays(1)
        val last = day.plusDays(1)
        val diary = Diary(
            goals = mapOf(day.toString() to Setting(450, 1), last.toString() to Setting(420, 2)),
            noSleep = listOf(first, day, last).associate { it.toString() to NoSleep(true, now) }
        )
        assertEquals(480, diary.goal(first))
        assertEquals(450, diary.goal(day))
        assertEquals(420, diary.goal(last.plusMonths(1)))
        assertEquals((480 + 450 + 420) * MINUTE, Journal(diary, zone).period(first, last).goal)
    }

    @Test fun staleBatchCannotOverwriteNewerReviewAndFutureSleepIsRejected() {
        val diary = Diary(spans = listOf(off(1, 7)))
        val original = diary.groups()
        val saved = diary.saveBatch(original, original.map { it.select(true) }, now)
        assertThrows(EditingConflict::class.java) { saved.saveBatch(original, original, now + 1) }
        assertThrows(IllegalArgumentException::class.java) {
            diary.saveBatch(original, original.map { it.select(true) }, at(6))
        }
    }

    @Test fun mergeRoundTripIsStableForDuplicateSpansAndConcurrentEdits() {
        val id = off(1, 7).id
        val left = Diary(
            spans = listOf(off(1, 7)),
            reviews = mapOf(id to Entry(listOf(nap(1, 7)), now)),
            goals = mapOf(day.toString() to Setting(450, 1)),
            latency = Setting(10, now)
        )
        val right = Diary(
            spans = listOf(off(12, 13), off(1, 7)),
            reviews = mapOf(id to Entry(listOf(nap(1, 7).copy(selected = false)), now + 1)),
            goals = mapOf(day.toString() to Setting(420, 2)),
            latency = Setting(5, now)
        )
        val merged = Diary.decode(left.encode()).merged(Diary.decode(right.encode()))
        assertEquals(listOf(off(1, 7), off(12, 13)), merged.spans)
        assertFalse(merged.daily().recorded)
        assertEquals(420, merged.goal(day))
        assertEquals(merged.encode(), right.merged(left).encode())
        assertEquals(merged, merged.merged(left).merged(right))
        assertEquals(merged, Diary.decode(merged.encode()))
    }

    @Test fun invalidImportedDiaryIsRejectedBeforeMerge() {
        val invalid = listOf(
            Diary(schema = 2),
            Diary(spans = listOf(off(10, 9))),
            Diary(latency = Setting(-1, now)),
            Diary(goals = mapOf(day.toString() to Setting(0, now))),
            Diary(noSleep = mapOf("2026-02-29" to NoSleep(true, now))),
            Diary(reviews = mapOf("a" to Entry(listOf(nap(1, 3), nap(2, 4)), now))),
            Diary(reviews = mapOf("a" to Entry(listOf(nap(1, 2).copy(delay = 61)), now)))
        )
        invalid.forEach { diary ->
            assertThrows(IllegalArgumentException::class.java) { Diary.decode(diary.encode()) }
        }
    }

    @Test fun archivedSplitIsOnlyOfferedInArchiveAndSelectedPartsRemainVisible() {
        val group = Group("night", off(-1, 6), listOf(nap(-1, 2), nap(3, 6).copy(selected = false)), true)
        assertTrue(group.visible(0, group, activity = false, archive = false))
        assertFalse(group.visible(1, group, activity = false, archive = false))
        assertTrue(group.visible(1, group, activity = false, archive = true))
        assertTrue(group.visible(0, group, activity = false, archive = true))
    }

    @Test fun activeIntervalsAndShortGapsStayOutOfSuggestions() {
        val active = Group("on", ScreenSpan(at(1), at(2), true), listOf(nap(1, 2).copy(selected = false)), false)
        assertFalse(active.visible(0, active, activity = false, archive = false))
        assertTrue(active.visible(0, active, activity = true, archive = false))
        val short = active.copy(source = ScreenSpan(at(1), at(1, 15), false))
        assertFalse(short.visible(0, short, activity = false, archive = false))
        assertTrue(short.visible(0, short, activity = false, archive = true))
    }

    @Test fun separateEveningFragmentJoinsANightCrossingMidnight() {
        val diary = Diary(reviews = mapOf(
            "evening" to Entry(listOf(nap(-4, -2)), now),
            "night" to Entry(listOf(nap(-1, 7)), now)
        ))
        assertEquals(10 * HOUR, diary.daily().total)
        assertFalse(Journal(diary, zone).daily(day.minusDays(1)).recorded)
    }
}
