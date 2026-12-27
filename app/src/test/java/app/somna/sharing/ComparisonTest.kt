package app.somna.sharing

import app.somna.data.*
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class ComparisonTest {
    private val day = LocalDate.of(2026, 2, 27)
    private val dates = (0L..3).map { day.plusDays(it) }
    private val alice = Person("a", "A", mapOf(day.toString() to 7 * HOUR, dates[2].toString() to 0L))
    private val bob = Person("b", "B", mapOf(dates[1].toString() to 8 * HOUR))
    private val me = mapOf(day.toString() to 9 * HOUR)

    @Test fun changingThePersonKeepsMyRowAndReplacesTheirResults() {
        val people = listOf(bob, alice, bob)
        val first = compareSleep(dates, me, people, alice.id, "Me")
        val second = compareSleep(dates, me, people, bob.id, "Me")
        assertEquals(listOf(SELF, alice.id), first.map { it.id })
        assertEquals(listOf(SELF, bob.id), second.map { it.id })
        assertEquals(first.first(), second.first())
        assertEquals(Slice(9 * HOUR, 1), first.first().result)
        assertEquals(Slice(7 * HOUR, 2), first.last().result)
        assertEquals(210 * MINUTE, first.last().result.average)
        assertEquals(Slice(8 * HOUR, 1), second.last().result)
        assertEquals(Slice(0, 0), compareSleep(dates.drop(2), me, people, bob.id, "Me").last().result)
        assertEquals(Slice(0, 1), compareSleep(dates.drop(2), me, people, alice.id, "Me").last().result)
    }

    @Test fun noSelectionOrRevokedAccessShowsOnlyMyResults() {
        val people = listOf(bob, alice.copy(id = SELF), alice.copy(id = ""))
        for (id in listOf(null, SELF, "", alice.id)) {
            val only = compareSleep(dates, me, people, id, "Me").single()
            assertEquals(SELF, only.id)
            assertEquals(Slice(9 * HOUR, 1), only.result)
        }
    }

    @Test fun selectionIsSeparateForFilesAndEachAccount() {
        assertNotEquals(peerPreferenceKey(null), peerPreferenceKey("files"))
        assertNotEquals(peerPreferenceKey("a"), peerPreferenceKey("b"))
        assertNotEquals("profile-a", peerPreferenceKey("a"))
    }

    @Test fun languageSwitchChangesOnlyTheSelfLabel() {
        val ru = compareSleep(dates, me, listOf(alice), alice.id, "Я")
        val en = compareSleep(dates, me, listOf(alice), alice.id, "Me")
        assertEquals("Я", ru.first().label)
        assertEquals("Me", en.first().label)
        assertEquals(ru.first().copy(label = "Me"), en.first())
        assertEquals(ru.last(), en.last())
    }

    @Test fun exportsOnlyDailyTotalsIncludingNoSleepAndMergingOverlaps() {
        val zone = ZoneOffset.UTC
        val midnight = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val wake = midnight + 7 * HOUR
        val night = Part(midnight - HOUR, wake, 10, true)
        val diary = Diary(
            spans = listOf(ScreenSpan(wake, wake + HOUR, true)),
            reviews = mapOf(
                "night" to Entry(listOf(night), 1),
                "overlap" to Entry(listOf(night.copy(start = midnight)), 1),
                "skipped" to Entry(listOf(Part(wake + 24*HOUR, wake + 25*HOUR, 0, false)), 2)
            ),
            noSleep = mapOf(dates[2].toString() to NoSleep(true, 1), dates[3].toString() to NoSleep(false, 1))
        )
        assertEquals(mapOf(day.toString() to 470 * MINUTE, dates[2].toString() to 0L), diary.confirmedTotals(zone))
    }
}
