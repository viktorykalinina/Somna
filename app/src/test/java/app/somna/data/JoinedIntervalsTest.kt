package app.somna.data

import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class JoinedIntervalsTest {
    private val zone = ZoneOffset.UTC
    private val day = LocalDate.of(2026, 2, 7)
    private val midnight = day.atStartOfDay(zone).toInstant().toEpochMilli()
    private val now = midnight + 24 * HOUR
    private fun at(minutes: Int) = midnight + minutes * MINUTE
    private fun off(from: Int, to: Int) = ScreenSpan(at(from), at(to), false)
    private val first = off(0, 15)
    private val flash = ScreenSpan(at(15), at(16), true)
    private val second = off(16, 31)
    private val pair = Diary(spans = listOf(first, flash, second))
    private fun Diary.groups() = Journal(this, zone).groups(day)
    private fun Diary.idle() = groups().filter { it.source?.active == false }
    private fun Diary.save(selected: Boolean): Diary {
        val original = groups()
        val edited = original.map { group ->
            if (group.source?.active == false) group.copy(parts = group.parts.map { it.copy(selected = selected) })
            else group
        }
        return saveBatch(original, edited, now, zone)
    }

    @Test fun exactFifteenMinutePairBecomesOneSuggestionAndRetainsActivity() {
        val joined = pair.idle().single()
        assertEquals(2, joined.sourceCount)
        assertEquals(off(0, 31), joined.source)
        assertTrue(joined.visible(0, joined, activity = false, archive = false))
        val active = pair.groups().single { it.source == flash }
        assertTrue(active.visible(0, active, activity = true, archive = false))
        val saved = pair.save(true)
        assertEquals(pair.spans, saved.spans)
        assertEquals(21 * MINUTE, Journal(saved, zone).daily(day).total)
        assertEquals(1, saved.reviews.size)
    }

    @Test fun multipleScreenTogglesInOneMinuteDoNotSplitLongSleepOrDoubleLatency() {
        val left = off(0, 60)
        val right = off(61, 181)
        val brief = ScreenSpan(at(60) + 12_000, at(61) - 8_000, false)
        val firstOn = ScreenSpan(left.end, brief.start, true)
        val lastOn = ScreenSpan(brief.end, right.start, true)
        val local = Diary(spans = listOf(left, firstOn, brief, lastOn))
        val other = Diary(spans = listOf(firstOn, brief, lastOn, right))
        val diary = local.merged(other)
        assertEquals(diary, other.merged(local))
        val journal = Journal(diary, zone)
        val draft = journal.sleepDraft(day)
        val shown = draft.original.filter { it.visible(0, it, activity = false, archive = false) }
        assertEquals(listOf(off(0, 181)), shown.map { it.source })
        val joined = shown.single()
        assertEquals(2, joined.sourceCount)
        assertEquals(setOf(joined.id), draft.autoIds)
        val edited = draft.original.map { group ->
            if (group.id == joined.id) group.copy(parts = group.parts.map { it.copy(selected = true) }) else group
        }
        val conflicting = diary.merged(Diary(spans = listOf(brief.copy(active = true))))
        assertThrows(EditingConflict::class.java) {
            conflicting.saveBatch(draft.original, edited, now, zone)
        }
        val saved = Diary.decode(diary.saveBatch(draft.original, edited, now, zone).encode())
        assertEquals(diary.spans, saved.spans)
        assertEquals(listOf(Range(at(10), at(181))), Journal(saved, zone).daily(day).sleeps)
        assertTrue(saved.groups().any { it.source == brief && it.visible(0, it, false, true) })
        assertTrue(Journal(saved, zone).sleepDraft(day).pendingIds.isEmpty())
    }

    @Test fun shortPausesCannotExtendTheTwoMinuteLimitOrBypassConflictingEvidence() {
        val brief = ScreenSpan(at(15) + 1_000, at(16) - 1_000, false)
        val events = listOf(first, brief, off(17, 32))
        assertTrue(Diary(spans = events).idle().all { it.sourceCount == 1 })
        val beforeLimit = events.last().copy(start = at(17) - 1)
        val close = Diary(spans = listOf(beforeLimit, brief, first, brief))
        assertEquals(listOf(off(0, 32)), close.idle().filter { it.sourceCount > 1 }.map { it.source })
        assertTrue(close.addSpans(listOf(flash)).idle().all { it.sourceCount == 1 })
        val reviewed = Entry(listOf(Part(brief.start, brief.end, 0, false)), now)
        assertTrue(close.copy(reviews = mapOf(brief.id to reviewed)).idle().all { it.sourceCount == 1 })
    }

    @Test fun gapThresholdIsExclusiveAndDurationThresholdIsInclusiveOnlyForPairs() {
        val secondAtLimit = off(17, 32)
        val apart = Diary(spans = listOf(first, secondAtLimit)).idle()
        assertEquals(2, apart.size)
        assertTrue(apart.none { it.visible(0, it, activity = false, archive = false) })
        val almost = secondAtLimit.copy(start = at(17) - 1)
        assertEquals(2, Diary(spans = listOf(first, almost)).idle().single().sourceCount)
        assertEquals(2, Diary(spans = listOf(first, off(15, 30))).idle().single().sourceCount)
        val short = first.copy(end = first.end - 1)
        assertEquals(2, Diary(spans = listOf(short, second)).idle().size)
    }

    @Test fun chainCrossesMidnightIsOrderIndependentAndIgnoresDuplicateImports() {
        val third = off(32, 60)
        val evening = off(-21, -1)
        val diary = Diary(spans = listOf(second, third, first, evening, flash, second))
        val joined = diary.idle().single()
        assertEquals(4, joined.sourceCount)
        assertEquals(off(-21, 60), joined.source)
        assertEquals(joined, diary.addSpans(diary.spans.reversed()).idle().single())
        assertTrue(Journal(diary, zone).groups(day.minusDays(1)).isEmpty())
    }

    @Test fun archivedChainIsNotOfferedAgainAfterAnotherIntervalArrives() {
        val saved = pair.save(false)
        val later = off(32, 60)
        val other = Diary(spans = listOf(second, first, later))
        val merged = Diary.decode(saved.encode()).merged(other)
        assertEquals(other.merged(saved), merged)
        val (archived, fresh) = merged.idle()
        assertTrue(archived.reviewed)
        assertEquals(2, archived.sourceCount)
        assertFalse(archived.visible(0, archived, activity = false, archive = false))
        assertTrue(archived.visible(0, archived, activity = false, archive = true))
        assertEquals(later, fresh.source)
        assertFalse(fresh.reviewed)
        assertEquals(1, fresh.sourceCount)
    }

    @Test fun splitAndEditedBoundsStaySeparateFromRawSourceBoundsAfterReload() {
        val original = pair.groups()
        val split = Part(at(3), at(30), 0, true).split(at(12), at(19), 2)
        val draft = original.map { if (it.sourceCount > 1) it.copy(parts = split) else it }
        val saved = pair.saveBatch(original, draft, now, zone)
        val restored = Diary.decode(saved.encode()).addSpans(pair.spans + off(32, 58))
        val reviewed = restored.idle().first()
        assertEquals(2, restored.idle().size)
        assertEquals(split.map { it.copy(startZone = zone.id, endZone = zone.id) }, reviewed.parts)
        assertEquals(off(0, 31), reviewed.source)
        assertEquals(18 * MINUTE, Journal(restored, zone).daily(day).total)
        val removed = saved.save(false)
        assertFalse(removed.idle().single().selected)
        assertTrue(removed.idle().single().reviewed)
        assertEquals(2, removed.idle().single().parts.size)
    }

    @Test fun archivedAndSelectedLegacyRecordsCannotBecomePartOfAChain() {
        val legacy = off(16, 36)
        val diary = Diary(spans = listOf(legacy))
        for (selected in listOf(true, false)) {
            val saved = Diary.decode(diary.save(selected).encode())
            val groups = saved.addSpans(listOf(first, flash, off(37, 60))).idle()
            assertEquals(listOf(1, 1, 1), groups.map { it.sourceCount })
            assertTrue(groups[1].reviewed)
            assertEquals(selected, groups[1].selected)
        }
    }

    @Test fun conflictingRawEventsAndExistingManualRecordsPreventJoining() {
        val overlapping = pair.merged(Diary(spans = listOf(off(1, 16))))
        assertEquals(3, overlapping.idle().size)
        assertTrue(overlapping.idle().all { it.sourceCount == 1 })
        val activeAcrossBoth = ScreenSpan(at(-1), at(60), true)
        assertEquals(2, pair.addSpans(listOf(activeAcrossBoth)).idle().size)
        val manual = Entry(listOf(Part(flash.start, flash.end, 0, true)), now)
        assertEquals(2, pair.copy(reviews = mapOf("manual" to manual)).idle().size)
        assertEquals(3, pair.addSpans(listOf(off(15, 16))).idle().size)
    }

    @Test fun staleDraftCannotOverrideAConstituentReviewedOnAnotherPhone() {
        val draft = pair.groups()
        val elsewhere = Diary(spans = listOf(first)).save(true)
        val updated = pair.merged(elsewhere)
        assertThrows(EditingConflict::class.java) { updated.saveBatch(draft, draft, now, zone) }
        assertEquals(2, updated.idle().size)
        assertTrue(updated.idle().first().selected)
    }
}
