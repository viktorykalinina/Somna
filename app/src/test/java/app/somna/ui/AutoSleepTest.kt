package app.somna.ui

import app.somna.data.*
import app.somna.watch.WatchSession
import app.somna.watch.WatchSpan
import app.somna.watch.matchPhone
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class AutoSleepTest {
    private val zone = ZoneOffset.UTC
    private val day = LocalDate.of(2026, 5, 16)
    private val midnight = day.atStartOfDay(zone).toInstant().toEpochMilli()
    private val now = midnight + 24 * HOUR
    private fun at(minutes: Int) = midnight + minutes * MINUTE
    private fun off(from: Int, until: Int) = ScreenSpan(at(from), at(until), false)
    private val first = off(0, 60)
    private val second = off(90, 210)
    private val phone = Diary(spans = listOf(first, second))
    private val ids = setOf(first.id, second.id)
    private val watch = WatchSession(at(20), at(120), listOf(WatchSpan(at(20), at(120))), "Test", "night")
    private fun Diary.draft(date: LocalDate = day) = Journal(this, zone).sleepDraft(date, emptyList())
    private fun Diary.open(): Session {
        val draft = draft()
        return Session(day, draft.original, latency.minutes, Journal(this, zone), draft.autoIds)
    }

    @Test fun zeroLatencyChangesOnlyOnePartAndSurvivesSaving() {
        val parts = listOf(Part(at(0), at(90), 15, true), Part(at(100), at(200), 12, true))
        val diary = Diary(reviews = mapOf("manual" to Entry(parts, now - 1)), latency = Setting(15, now - 1))
        val session = diary.open()
        session.zeroLatency("manual", 1)
        assertTrue(session.hasEdits)
        assertEquals(parts, session.original.single().parts)
        val saved = diary.saveBatch(session.original, session.groups, now, zone)
        val restored = Diary.decode(saved.encode())
        assertEquals(listOf(parts[0], parts[1].copy(delay = 0)).map { it.copy(startZone = zone.id, endZone = zone.id) }, restored.open().groups.single().parts)
        assertEquals(175 * MINUTE, Journal(restored, zone).daily(day).total)
        assertEquals(diary.latency, restored.latency)
        val unchanged = restored.open()
        unchanged.zeroLatency("manual", 1)
        assertFalse(unchanged.changed)
    }

    @Test fun quickZeroKeepsTheSelectedPauseWhenClearingAutomaticMarks() {
        val session = phone.open()
        session.zeroLatency(first.id, 0)
        assertEquals(setOf(second.id), session.autoIds)
        session.clearAutomatic()
        assertEquals(listOf(first.id), session.groups.filter { it.selected }.map { it.id })
        assertEquals(listOf(0, 10), session.groups.map { it.parts.single().delay })
    }

    @Test fun thresholdsAreInclusiveAndGapsDoNotCountTowardsThreeHours() {
        assertEquals(ids, phone.draft().autoIds)
        assertEquals(ids, Diary(spans = listOf(second, first, first)).draft().autoIds)
        for (spans in listOf(
            listOf(first.copy(end = first.end - 1), off(80, 300)),
            listOf(first, second.copy(end = second.end - 1)),
            listOf(first, second.copy(start = second.start + 1, end = second.end + 1)),
            listOf(off(0, 480)), listOf(first.copy(active = true), second)
        )) assertTrue(Diary(spans = spans).draft().autoIds.isEmpty())
    }

    @Test fun saveDeductsLatencyForEachPauseAndLeavesUnselectedIntervalsArchived() {
        val nap = off(600, 690)
        val awake = ScreenSpan(first.end, second.start, true)
        val diary = phone.addSpans(listOf(nap, awake)).copy(latency = Setting(15, now))
        val session = diary.open()
        assertEquals(ids, session.autoIds)
        assertFalse(session.hasEdits)
        assertTrue(session.changed)
        assertTrue(diary.reviews.isEmpty())
        assertFalse(Journal(diary, zone).daily(day).recorded)
        assertTrue(session.original.none { it.selected })
        val saved = diary.saveBatch(session.original, session.groups, now, zone)
        assertEquals(150 * MINUTE, Journal(saved, zone).daily(day).total)
        assertEquals(listOf(Range(at(15), at(60)), Range(at(105), at(210))), Journal(saved, zone).daily(day).sleeps)
        assertFalse(saved.reviews.getValue(nap.id).parts.single().selected)
        assertFalse(awake.id in saved.reviews)
        assertTrue(Diary.decode(saved.encode()).draft().autoIds.isEmpty())
    }

    @Test fun eveningIsOnlyOfferedWithItsMorningContinuationAndNotArchivedByPriorEditor() {
        val evening = off(-140, -20)
        val morning = off(10, 70)
        val other = off(-540, -420)
        val diary = Diary(spans = listOf(evening, morning, other))
        val previous = diary.draft(day.minusDays(1))
        assertEquals(listOf(other.id), previous.original.map { it.id })
        val updated = diary.saveBatch(previous.original, previous.original, now, zone)
        val session = updated.open()
        assertEquals(setOf(evening.id, morning.id), session.autoIds)
        val saved = updated.saveBatch(session.original, session.groups, now, zone)
        val journal = Journal(saved, zone)
        assertEquals(160 * MINUTE, journal.daily(day).total)
        assertEquals(0L, journal.daily(day.minusDays(1)).total)
        assertEquals(session.autoIds, journal.groups(day).filter { it.selected }.map { it.id }.toSet())
    }

    @Test fun markingNoSleepArchivesOnlyThePausesShownOnTheWakeDate() {
        val yesterday = day.minusDays(1)
        val evening = off(-140, -20)
        val morning = off(10, 70)
        val other = off(-540, -420)
        val diary = Diary(spans = listOf(evening, morning, other))
        val previous = diary.markNoSleep(yesterday, zone, true, now, pendingIds = setOf(other.id))
        assertEquals(setOf(other.id), previous.reviews.keys)
        val night = setOf(evening.id, morning.id)
        assertEquals(night, previous.draft().autoIds)
        val session = previous.open()
        val slept = previous.saveBatch(session.original, session.groups, now, zone)
        assertTrue(slept.noSleep.getValue(yesterday.toString()).checked)
        assertEquals(160 * MINUTE, Journal(slept, zone).daily(day).total)
        val zero = previous.markNoSleep(day, zone, true, now, pendingIds = night)
        assertEquals(night + other.id, zero.reviews.keys)
        assertTrue(zero.reviews.values.none { it.parts.any { part -> part.selected } })
        assertTrue(zero.markNoSleep(day, zone, false, now + 1).draft().autoIds.isEmpty())
    }

    @Test fun staleNoSleepConfirmationCannotArchiveANewOvernightContinuation() {
        val yesterday = day.minusDays(1)
        val before = Diary(spans = listOf(off(-140, -20)))
        val pending = before.draft(yesterday).pendingIds
        val latest = before.merged(Diary(spans = listOf(off(10, 70))))
        assertThrows(EditingConflict::class.java) {
            latest.markNoSleep(yesterday, zone, true, now, pendingIds = pending)
        }
        assertEquals(2, latest.draft().autoIds.size)
    }

    @Test fun removingMorningCannotReplaceYesterdayZeroWithAutomaticEvening() {
        val yesterday = day.minusDays(1)
        val evening = off(-140, -20)
        val morning = off(10, 70)
        val phone = Diary(spans = listOf(evening, morning))
        val zero = phone.markNoSleep(yesterday, zone, true, now)
        val session = zero.open()
        assertEquals(setOf(evening.id, morning.id), session.autoIds)
        val unchosen = Part(morning.start, morning.end, 10, false)
        session.replace(morning.id, 0, listOf(unchosen))
        assertTrue(session.groups.none { it.selected })
        val saved = zero.saveBatch(session.original, session.groups, now + 1, zone)
        assertTrue(saved.noSleep.getValue(yesterday.toString()).checked)
        assertTrue(Journal(saved, zone).daily(yesterday).sleeps.isEmpty())
        val edited = zero.open()
        edited.replace(evening.id, 0, listOf(Part(evening.start, evening.end, 0, true)))
        edited.replace(morning.id, 0, listOf(unchosen))
        assertTrue(edited.groups.first().selected)
        assertThrows(EditingConflict::class.java) {
            Journal(phone, zone).validateAutoSleep(day, setOf(evening.id), zero, emptyList())
        }
    }

    @Test fun joinedPausesKeepOneSourceAndSingleDelay() {
        val shortGap = ScreenSpan(at(60), at(61), true)
        val diary = Diary(spans = listOf(first, shortGap, off(61, 181)))
        val session = diary.open()
        val joined = session.groups.single { it.selected }
        assertEquals(2, joined.sourceCount)
        assertEquals(setOf(joined.id), session.autoIds)
        val saved = diary.saveBatch(session.original, session.groups, now, zone)
        assertEquals(171 * MINUTE, Journal(saved, zone).daily(day).total)
        assertTrue(Diary(spans = listOf(first, off(61, 180))).draft().autoIds.isEmpty())
        assertTrue(Diary(spans = listOf(off(0, 200), off(201, 220))).draft().autoIds.isEmpty())
    }

    @Test fun archivedChoicesWakesAndZeroSleepDaysAreProtected() {
        for (selected in listOf(true, false)) {
            val saved = Entry(listOf(Part(at(10), at(20), 0, selected), Part(at(130), at(180), 0, selected)), now)
            val reviewed = phone.copy(reviews = mapOf("manual" to saved))
            assertTrue(reviewed.draft().autoIds.isEmpty())
            assertEquals(saved.parts, reviewed.open().groups.single { it.reviewed }.parts)
            val gap = Entry(listOf(Part(at(62), at(75), 0, selected)), now)
            assertTrue(phone.copy(reviews = mapOf("manual" to gap)).draft().autoIds.isEmpty())
        }
        val zero = Diary().markNoSleep(day, zone, true, now).merged(phone)
        assertTrue(zero.draft().autoIds.isEmpty())
        assertTrue(zero.open().groups.none { it.selected })
        assertTrue(phone.copy(latency = Setting(120, now)).draft().autoIds.isEmpty())
    }

    @Test fun clearAffectsOnlyUntouchedAutomaticChoices() {
        val nap = off(720, 810)
        val session = phone.addSpans(listOf(nap)).open()
        val edited = Part(first.start, first.end, 0, true).split(at(15), at(25), session.default)
        session.replace(first.id, 0, edited)
        session.replace(nap.id, 0, listOf(Part(nap.start, nap.end, 4, true)))
        assertEquals(setOf(second.id), session.autoIds)
        assertTrue(session.hasEdits)
        session.clearAutomatic()
        assertTrue(session.autoIds.isEmpty())
        assertEquals(edited, session.groups.first().parts)
        assertTrue(session.groups.last().selected)
        assertFalse(session.groups[1].selected)
    }

    @Test fun lateWatchDataWinsOnlyOverAutomaticCheckmarks() {
        val journal = Journal(phone, zone)
        assertTrue(journal.sleepDraft(day, listOf(watch).sleepWindows()).autoIds.isEmpty())
        val session = phone.open()
        session.reconcileWatch(listOf(watch))
        assertFalse(session.changed)
        assertEquals(watch.asleep, watch.matchPhone(phone.spans, emptyList(), session.groups).available)
        session.reconcileWatch(emptyList())
        assertTrue(session.autoIds.isEmpty())
        val edited = phone.open()
        edited.replace(first.id, 0, listOf(Part(first.start, first.end, 4, true)))
        edited.reconcileWatch(listOf(watch))
        assertEquals(listOf(first.id), edited.groups.filter { it.selected }.map { it.id })
    }

    @Test fun staleDraftCannotOverrideConflictingDataFromAnotherDevice() {
        val journal = Journal(phone, zone)
        val manual = Entry(listOf(Part(at(120), at(240), 0, true)), now)
        for (updated in listOf(
            phone.addSpans(listOf(off(40, 100))),
            phone.addSpans(listOf(ScreenSpan(at(40), at(55), true))),
            phone.copy(reviews = mapOf("manual" to manual)),
            phone.copy(noSleep = mapOf(day.toString() to NoSleep(true, now))),
            phone.copy(latency = Setting(5, now))
        )) assertThrows(EditingConflict::class.java) {
            journal.validateAutoSleep(day, ids, updated, emptyList())
        }
        assertThrows(EditingConflict::class.java) { journal.validateAutoSleep(day, ids, phone, listOf(watch).sleepWindows()) }
        journal.validateAutoSleep(day, ids, phone.addSpans(listOf(off(720, 740))), emptyList())
    }

    @Test fun confirmedZeroIsProtectedWhenPhoneZoneChanges() {
        val yesterday = day.minusDays(1)
        val evening = off(-140, -20).copy(startZone = zone.id, endZone = zone.id)
        val morning = off(10, 70).copy(startZone = zone.id, endZone = zone.id)
        val phone = Diary(spans = listOf(evening, morning))
        val zero = phone.markNoSleep(yesterday, zone, true, now)
        val abroad = Journal(zero, ZoneOffset.ofHours(9), now)
        val draft = abroad.sleepDraft(day)
        val session = Session(day, draft.original, zero.latency.minutes, abroad, draft.autoIds)
        assertEquals(setOf(evening.id, morning.id), session.autoIds)
        session.replace(morning.id, 0, listOf(session.groups.last().parts.single().copy(selected = false)))
        assertTrue(session.groups.none { it.selected })
        val trip = zero.copy(spans = listOf(evening.copy(startZone = "Asia/Tokyo"), morning))
        assertFalse(evening.id in trip.draft().autoIds)
    }
}
