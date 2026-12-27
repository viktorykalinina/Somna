package app.somna.habits

import app.somna.data.EditingConflict
import app.somna.security.ProtectedRecord
import app.somna.security.RecordCipher
import app.somna.security.RecordFile
import java.io.IOException
import java.time.LocalDate
import javax.crypto.KeyGenerator
import org.junit.Assert.*
import org.junit.Test

class HabitLogTest {
    private val day = LocalDate.of(2026, 12, 26)
    private val detail = Exposure(true, "Test only", "1")
    private val entry = HabitEntry(4, 2, mapOf(Factor.MEDICATION to detail, Factor.STRESS to Exposure(false)))

    private class MemoryFile : RecordFile {
        var bytes: ByteArray? = null
        var fail = false
        override fun read() = bytes
        override fun replace(data: ByteArray) {
            if (fail) throw IOException()
            bytes = data
        }
    }
    private val file = MemoryFile()
    private val key = KeyGenerator.getInstance("AES").generateKey()
    private fun vault() = ProtectedRecord("habits", file, RecordCipher { key })

    @Test fun protectedRoundTripAndRemovalDoNotTouchOtherDays() {
        val empty = readHabits(vault())
        val next = empty.update(day, null, entry).update(day.plusDays(1), null, HabitEntry(quality = 5))
        writeHabits(vault(), next)
        assertFalse(String(requireNotNull(file.bytes)).contains("Test only"))
        val restored = readHabits(vault())
        assertEquals(entry, restored[day])
        assertNull(restored[day]?.factors?.get(Factor.CAFFEINE))
        assertEquals(false, restored[day]?.factors?.get(Factor.STRESS)?.present)
        writeHabits(vault(), restored.update(day, entry, null))
        assertNull(readHabits(vault())[day])
        assertEquals(5, readHabits(vault())[day.plusDays(1)]?.quality)
    }

    @Test fun failedWriteAndDamagedDataCannotSilentlyDiscardAnExistingRecord() {
        val original = HabitLog().update(day, null, entry)
        writeHabits(vault(), original)
        file.fail = true
        assertThrows(IOException::class.java) { writeHabits(vault(), HabitLog()) }
        assertEquals(original, readHabits(vault()))
        file.bytes = byteArrayOf(0)
        assertThrows(Exception::class.java) { readHabits(vault()) }
    }

    @Test fun noStaleChangeOrDeletingFromAnOldScreen() {
        val log = HabitLog().update(day, null, entry)
        assertThrows(EditingConflict::class.java) { log.update(day, null, entry.copy(quality = 4)) }
        assertThrows(EditingConflict::class.java) { log.update(day, HabitEntry(quality = 4), null) }
    }

    @Test fun rejectsInvalidEntriesAndInvalidDates() {
        val bad = listOf(HabitEntry(), HabitEntry(quality = 6), HabitEntry(wellbeing = 0),
            HabitEntry(factors = mapOf(Factor.EXERCISE to Exposure(false, "hidden"))),
            HabitEntry(factors = mapOf(Factor.CAFFEINE to Exposure(true, "a".repeat(500)))))
        for (e in bad) assertThrows(IllegalArgumentException::class.java) { HabitLog().update(day, null, e) }
        vault().write("""{"days":{"2026-02-31":{"wellbeing":1}}}""".toByteArray())
        assertThrows(Exception::class.java) { readHabits(vault()) }
    }
}
