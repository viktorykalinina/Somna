package app.somna.data

import app.somna.sharing.confirmedTotals
import app.somna.sync.*
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SleepProfileTest {
    private val day = LocalDate.of(2026, 12, 25)
    private val typical = SleepProfile("31", basis = Basis.TYPICAL, hours = "8", minutes = "13")
    private val zone = ZoneOffset.UTC

    @Test fun ageBandsChangeAtBoundaries() {
        val bounds = mapOf(1 to 11..14, 2 to 11..14, 3 to 10..13, 5 to 10..13, 6 to 9..12,
            12 to 9..12, 13 to 8..10, 17 to 8..10, 18 to 7..9, 60 to 7..9, 61 to 7..9,
            64 to 7..9, 65 to 7..8, 120 to 7..8)
        bounds.forEach { (age, expected) ->
            val profile = SleepProfile(years = age.toString())
            assertEquals(expected.first * 60..expected.last * 60, profile.ageBand())
            assertEquals((expected.first + expected.last) * 30, profile.estimate(emptyList())!!.minutes)
        }
        assertEquals(14 * 60..17 * 60, SleepProfile("0", "3").ageBand())
        assertEquals(12 * 60..16 * 60, SleepProfile("0", "4").ageBand())
        assertEquals(12 * 60..16 * 60, SleepProfile("0", "11").ageBand())
        listOf(SleepProfile(), SleepProfile("0"), SleepProfile("0", "12"), SleepProfile("121"),
            SleepProfile("-1")).forEach { assertNull(it.estimate(emptyList())) }
    }

    @Test fun roundToFiveAndShowClamping() {
        assertEquals(495, typical.estimate(emptyList())!!.minutes)
        assertEquals(490, typical.copy(minutes = "12").estimate(emptyList())!!.minutes)
        assertEquals(480, typical.copy(minutes = "").estimate(emptyList())!!.minutes)
        val short = typical.copy(hours = "5").estimate(emptyList())!!
        assertTrue(short.outsideBand)
        assertEquals(420, short.minutes)
        assertEquals(540, typical.copy(hours = "10").estimate(emptyList())!!.minutes)
        listOf(typical.copy(hours = ""), typical.copy(hours = "24"), typical.copy(minutes = "60"),
            typical.copy(hours = "0", minutes = "0")).forEach { assertNull(it.estimate(emptyList())) }
    }

    @Test fun chosenBasisIsRespectedEvenWithTheSameAge() {
        assertEquals(Estimate(480, Basis.AGE), typical.copy(basis = Basis.AGE).estimate(emptyList()))
        assertEquals(Basis.TYPICAL, typical.estimate(emptyList())!!.basis)
        assertNull(typical.copy(basis = Basis.DIARY).estimate(emptyList()))
    }

    private fun daily(index: Long, minutes: Int) =
        Daily(day.minusDays(index), listOf(Range(0, minutes * MINUTE)), 8 * HOUR, true)

    @Test fun medianOfDistinctRestedDaysIgnoresZerosAndUnselectedDates() {
        val sample = listOf(daily(1, 300), daily(2, 490), daily(3, 495), daily(4, 730), daily(5, 0))
        val profile = typical.copy(basis = Basis.DIARY, restedDays = sample.map { it.day.toString() })
        assertNull(profile.estimate(sample.take(2) + sample.last() + sample.first()))
        assertEquals(490, profile.estimate(sample.take(3))!!.minutes)
        val result = profile.estimate(sample + daily(6, 100) + sample.first())!!
        assertEquals(495, result.minutes)
        assertEquals(492 * MINUTE + MINUTE / 2, result.observed)
        assertEquals(Basis.DIARY, result.basis)
        assertFalse(result.outsideBand)
    }

    @Test fun calculatorUsesCompletedDaysIncludingNapsAndExcludesMissingAndConfirmedZero() {
        val dates = listOf(0L, 1L, 28L, 29L)
        val reviews = dates.associate { back ->
            val start = day.minusDays(back).atStartOfDay(zone).toInstant().toEpochMilli()
            back.toString() to Entry(listOf(Part(start, start + 8 * HOUR, 10, true),
                Part(start + 12 * HOUR, start + 13 * HOUR, 0, true)), 1)
        }
        val journal = Journal(Diary(reviews = reviews,
            noSleep = mapOf(day.minusDays(2).toString() to NoSleep(true, 1))), zone)
        val sample = journal.calculatorDays(day)
        assertEquals(listOf(day.minusDays(1), day.minusDays(28)), sample.map { it.day })
        assertTrue(sample.all { it.total == 9 * HOUR - 10 * MINUTE })
        val past = listOf(29L, 2L, 0L, -1L).map { day.minusDays(it).toString() }
        assertEquals(sample + journal.daily(day.minusDays(29)), journal.calculatorDays(day, past))
    }

    @Test fun onlyLastSameDayGoalSurvivesManualAndCalculatedRevisionsAndRestore() {
        val yesterday = day.minusDays(1)
        val first = Diary().withGoal(yesterday, 450, 1).withGoal(day, 545, 10)
        val second = first.withProfile(typical, 10).withGoal(day, typical.estimate(emptyList())!!.minutes, 10)
        val latest = second.withGoal(day, 430, 8)
        val restored = Diary.decode(latest.encode()).merged(first).merged(second)
        assertEquals(latest, restored)
        assertEquals(latest, first.merged(second).merged(latest))
        assertEquals(setOf(yesterday.toString(), day.toString()), restored.goals.keys)
        assertEquals(450, restored.goal(yesterday))
        assertEquals(430, restored.goal(day))
        assertEquals(430, restored.goal(day.plusDays(1)))
        assertEquals(12L, restored.goals.getValue(day.toString()).changed)
        val both = restored.copy(noSleep = listOf(day, yesterday).associate { it.toString() to NoSleep(true, 1) })
        assertEquals(880 * MINUTE, Journal(both, zone).period(yesterday, day).goal)
    }

    @Test fun invalidInputsAndInconsistentBackupsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { Diary().withGoal(day, 0, 1) }
        assertThrows(IllegalArgumentException::class.java) { Diary().withGoal(day, 1441, 1) }
        listOf(Diary(weekStart = WeekStart(2, 1)), Diary(profile = typical.copy(years = "A")),
            Diary(profile = typical.copy(restedDays = listOf("bad"))),
            Diary(profile = typical.copy(restedDays = List(2) { day.toString() }))).forEach {
            assertThrows(IllegalArgumentException::class.java) { Diary.decode(it.encode()) }
        }
    }

    @Test fun oldDiaryLoadsAndNewDraftRoundTripsWithoutChangingGoalsOrSharedTotals() {
        val old = Diary.decode("""{"schema":1,"latency":{"minutes":8,"changed":1},"goals":{"2026-12-24":{"minutes":445,"changed":8}}}""")
        assertEquals(SleepProfile(), old.profile)
        assertEquals(1, old.weekStart.day)
        val original = old.copy(noSleep = mapOf(day.toString() to NoSleep(true, 1)))
        val updated = original.withProfile(typical.copy(hours = "", restedDays = listOf(day.toString())), 4)
            .copy(weekStart = WeekStart(7, 5))
        assertEquals(updated, Diary.decode(updated.encode()))
        assertEquals(original.goals, updated.goals)
        assertEquals(original.confirmedTotals(zone), updated.confirmedTotals(zone))
        assertEquals(updated, old.merged(updated))
        assertEquals(updated, updated.merged(old))
        assertThrows(EditingConflict::class.java) { updated.withProfile(typical, 5) }
        val cleared = updated.withProfile(SleepProfile(changed = 4), 2)
        assertEquals(cleared, cleared.merged(updated))
        assertEquals(SleepProfile(changed = 5), cleared.profile)
    }

    @Test fun privateReplicationRestoresProfileOnSecondDeviceAndMergesWithStaleGoal() = runBlocking {
        val snapshots = mutableMapOf<String, String>()
        val drive = object : ReplicaStore {
            override suspend fun owner() = DriveUser("test", "local@example.invalid")
            override suspend fun files() = snapshots.keys.map { DriveFile(it, it) }
            override suspend fun download(file: DriveFile) = snapshots.getValue(file.id)
            override suspend fun upload(id: String?, name: String, content: ByteArray) {
                snapshots[name] = decompress(content.inputStream())
            }
        }
        suspend fun sync(name: String, initial: Diary): Diary {
            var local = initial
            assertTrue(replicate(drive, "test", name, export = { local.encode() }, merge = {
                local = local.merged(Diary.decode(it))
                local.encode()
            }))
            return local
        }
        val first = Diary(weekStart = WeekStart(7, 3)).withProfile(typical, 8).withGoal(day, 550, 10)
        sync("first", first)
        val restored = sync("second", Diary())
        assertEquals(first, restored)
        val latest = restored.withGoal(day, 465, 13)
            .withProfile(restored.profile.copy(hours = "7", minutes = "44"), 11)
        sync("second", latest)
        assertEquals(latest, sync("first", first))
        assertEquals(latest, sync("third", Diary()))
    }
}
