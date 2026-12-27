package app.somna.watch

import app.somna.data.*
import app.somna.ui.asSleep
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class WatchMatchTest {
    private val day = LocalDate.of(2026, 12, 25)
    private val zone = ZoneOffset.UTC
    private val start = day.atStartOfDay(zone).toInstant().toEpochMilli() - HOUR
    private fun m(minutes: Int) = start + minutes * MINUTE
    private fun span(a: Int, b: Int) = WatchSpan(m(a), m(b))
    private val night = WatchSession(m(0), m(480), listOf(span(0, 120), span(150, 480)), "band", "one")
    private val screen = listOf(ScreenSpan(m(-10), m(110), true), ScreenSpan(m(110), m(430), false),
        ScreenSpan(m(430), m(481), true))

    @Test fun videoCanRunThroughSleepAndDoesNotBridgeWatchAwakenings() {
        val match = night.matchPhone(screen + screen, emptyList(), emptyList())
        assertEquals(night.asleep, match.proposed)
        assertEquals(160 * MINUTE, match.screenOn)
        assertTrue(match.possibleWakes.isEmpty())
    }

    @Test fun onlySustainedNavigationInsideScreenAndSleepCanBeExcludedAndRestored() {
        val activity = listOf(Range(m(103), m(131)), Range(m(428), m(432)), Range(m(430), m(434)))
        val match = night.matchPhone(screen, activity, emptyList())
        assertEquals(listOf(span(103, 110), span(430, 434)), match.possibleWakes)
        assertEquals(listOf(span(0, 103), span(110, 120), span(150, 430), span(434, 480)), match.proposed)
        assertEquals(night.asleep, match.available)
    }

    @Test fun eachPossibleAwakeningCanBeKeptSeparately() {
        val match = night.matchPhone(screen,
            listOf(Range(m(10), m(16)), Range(m(460), m(469))), emptyList())
        assertEquals(listOf(span(0, 120), span(150, 460), span(469, 480)),
            match.keeping(setOf(span(10, 16))))
        assertEquals(match.available, match.keeping(match.possibleWakes.toSet()))
        assertEquals(match.proposed, match.keeping(emptySet()))
    }

    @Test fun briefPhoneNavigationInsideLongSleepIsOptionalAndKeptByDefault() {
        val activity = listOf(Range(m(15), m(16)), Range(m(31), m(32)), Range(m(50), m(52)))
        val match = night.matchPhone(screen, activity, emptyList())
        assertEquals(listOf(span(15, 16), span(31, 32), span(50, 52)), match.possibleWakes)
        assertEquals(listOf(span(0, 50), span(52, 120), span(150, 480)), match.proposed)
        val explicit = match.keeping(setOf(span(31, 32)))
        assertEquals(listOf(span(0, 15), span(16, 50), span(52, 120), span(150, 480)), explicit)
        val draft = night.copy(asleep = explicit).asSleep()
        val saved = Diary().saveBatch(emptyList(), listOf(draft), m(600), zone)
        assertEquals(447 * MINUTE, Journal(saved, zone).daily(day).total)
    }

    @Test fun togglesUseFullGapAndDoNotCombineAcrossWatchWakesOrSavedBoundaries() {
        val activity = listOf(Range(m(15), m(15) + 15_000), Range(m(16), m(17) - 1))
        val almost = night.matchPhone(screen, activity, emptyList())
        assertEquals(night.asleep, almost.proposed)
        val exact = night.matchPhone(screen, activity.dropLast(1) + Range(m(16), m(17)), emptyList())
        assertEquals(exact.keeping(emptySet()), exact.proposed)
        val tooShort = night.matchPhone(screen, listOf(Range(m(15) - 1, m(16))), emptyList())
        assertEquals(tooShort.keeping(emptySet()), tooShort.proposed)
        val manual = Group("manual", null, listOf(Part(m(30), m(31), 1, true)), true)
        val split = night.copy(asleep = listOf(span(0, 50), span(51, 480)))
        val match = split.matchPhone(screen, listOf(Range(m(15), m(16)), Range(m(70), m(71))), listOf(manual))
        assertEquals(listOf(span(0, 15), span(16, 30), span(31, 50), span(51, 480)), match.proposed)
    }

    @Test fun absentScreenAndBoundaryEventsNeverRemoveWatchSleep() {
        val activity = listOf(Range(m(-9), m(0)), Range(m(120), m(150)), Range(m(480), m(510)))
        assertEquals(night.asleep, night.matchPhone(screen, activity, emptyList()).proposed)
        assertEquals(night.asleep, night.matchPhone(emptyList(), listOf(Range(m(10), m(50))), emptyList()).proposed)
    }

    @Test fun acceptedWatchOnlyAddsMissingSleepPreservingManuallySplitWakeAndDelay() {
        val manual = Group("manual", null, listOf(Part(m(35), m(48), 5, true), Part(m(70), m(180), 3, true)), true)
        val match = night.matchPhone(screen, listOf(Range(m(40), m(46))), listOf(manual))
        assertEquals(listOf(span(0, 35), span(180, 480)), match.proposed)
        val draft = night.copy(asleep = match.proposed).asSleep()
        val before = Diary(reviews = mapOf("manual" to Entry(manual.parts, m(500))))
        val saved = before.saveBatch(listOf(manual), listOf(manual, draft), m(600), zone)
        assertEquals(450 * MINUTE, Journal(saved, zone).daily(day).total)
        assertEquals(before.reviews["manual"], saved.reviews["manual"])
        assertEquals(listOf(0, 0), draft.parts.map { it.delay })
        assertNull(newestSuggestion(listOf(night), Journal(saved, zone), day))
    }

    @Test fun fullCoverageLeavesNothingAndArchivedPhoneGapsDoNotBlockImport() {
        val group = Group("on", null, listOf(Part(m(0), m(480), 0, true)), true)
        assertTrue(night.matchPhone(screen, emptyList(), listOf(group)).available.isEmpty())
        val archived = group.copy(parts = listOf(group.parts.single().copy(selected = false)))
        assertEquals(night.asleep, night.matchPhone(screen, emptyList(), listOf(archived)).proposed)
    }

    @Test fun doNotRetainPhoneNavigationAfterLeavingWatchReview() {
        val state = WatchState(sessions = listOf(night), navigation = listOf(Range(m(1), m(3))))
        assertTrue(state.paused().navigation.isEmpty())
    }
}
