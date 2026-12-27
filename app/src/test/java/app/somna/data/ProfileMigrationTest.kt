package app.somna.data

import org.junit.Assert.*
import org.junit.Test

class ProfileMigrationTest {
    private val retired = setOf("sex", "recovering", "irregular", "sleepy", "hormonalChanges")
    private val old = """{"profile":{"years":"37","hours":"8","minutes":"23","changed":99,"basis":"TYPICAL",
        "restedDays":["2026-11-01"],"sex":"FEMALE","recovering":true,"irregular":true,"sleepy":true,"hormonalChanges":true},
        "goals":{"2026-10-31":{"minutes":477,"changed":15}}}"""

    @Test fun importingOlderAnswersKeepsTheSelectedMethodAndTheGoalHistory() {
        val restored = Diary.decode(old)
        val estimate = restored.profile.estimate(emptyList())!!
        assertEquals(Basis.TYPICAL, estimate.basis)
        assertEquals(505, estimate.minutes)
        assertEquals(99L, restored.profile.changed)
        assertEquals(listOf("2026-11-01"), restored.profile.restedDays)
        assertEquals(477, restored.goals.getValue("2026-10-31").minutes)
    }

    @Test fun reimportingOldCopiesDoesNotReintroduceRetiredFields() {
        val imported = Diary.decode(old)
        listOf(Diary(), imported, Diary().merged(imported), imported.merged(Diary())).forEach { diary ->
            val next = diary.encode()
            retired.forEach { assertFalse(it, next.contains("\"$it\"")) }
            assertEquals(diary, Diary.decode(next))
        }
    }

    @Test fun unrelatedUnknownFieldsAreStillRejected() {
        assertThrows(IllegalArgumentException::class.java) { Diary.decode(old.replace("sleepy", "unknownAnswer")) }
    }
}
