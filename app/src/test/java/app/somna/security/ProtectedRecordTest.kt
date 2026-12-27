package app.somna.security

import java.io.IOException
import java.security.GeneralSecurityException
import javax.crypto.KeyGenerator
import org.junit.Assert.*
import org.junit.Test

class ProtectedRecordTest {
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val cipher = RecordCipher { key }
    private val original = """{"sleep":"test value","days":[1,2]}""".toByteArray()

    private class MemoryFile : RecordFile {
        var bytes: ByteArray? = null
        var fail = false
        var truncate = false
        override fun read() = bytes?.copyOf()
        override fun replace(data: ByteArray) {
            if (fail) throw IOException("disk full")
            bytes = if (truncate) data.copyOf(8) else data.copyOf()
        }
    }

    private val file = MemoryFile()
    private val record = ProtectedRecord("diary", file, cipher)
    private var cleared = false

    private fun read() = record.open(
        decode = { it.decodeToString() },
        legacy = { original },
        clearLegacy = { cleared = true },
        empty = { error("Unexpected empty diary") }
    )

    @Test fun migrationVerifiesBeforeClearingAndDoesNotWriteAgain() {
        assertEquals(original.decodeToString(), read())
        assertTrue(cleared)
        val first = checkNotNull(file.bytes)
        assertFalse(first.decodeToString().contains("test value"))
        assertEquals(original.decodeToString(), read())
        assertArrayEquals(first, file.bytes)
        record.write(original)
        assertFalse(first.contentEquals(file.bytes))
        assertEquals(original.decodeToString(), read())
    }

    @Test fun freshInstallationDoesNotNeedALegacyFileOrWriteAnEmptyDiary() {
        val fresh = record.open({ "old" }, { null }, { error("No cleanup expected") }, { "new" })
        assertEquals("new", fresh)
        assertNull(file.bytes)
    }

    @Test fun diskFailureOrTruncationLeavesOriginalAvailable() {
        file.fail = true
        assertThrows(IOException::class.java) { read() }
        assertFalse(cleared)
        file.fail = false
        file.truncate = true
        assertThrows(IllegalStateException::class.java) { read() }
        assertFalse(cleared)
        assertThrows(GeneralSecurityException::class.java) { read() }
        assertFalse(cleared)
    }

    @Test fun interruptedCleanupRetriesWithoutReimportingOldData() {
        record.write("new".toByteArray())
        assertEquals("new", read())
        assertTrue(cleared)
    }

    @Test fun invalidLegacyRecordIsNeverReplaced() {
        assertThrows(IllegalArgumentException::class.java) {
            record.open({ throw IllegalArgumentException() }, { original }, { cleared = true }, { "empty" })
        }
        assertNull(file.bytes)
        assertFalse(cleared)
    }

    @Test fun ciphertextOrContextChangesFailClosed() {
        record.write(original)
        val bytes = checkNotNull(file.bytes)
        assertThrows(GeneralSecurityException::class.java) { cipher.decrypt("settings", bytes) }
        for (index in listOf(0, 8, bytes.lastIndex)) {
            file.bytes = bytes.copyOf().apply { this[index] = (this[index].toInt() xor 1).toByte() }
            assertThrows(GeneralSecurityException::class.java) { read() }
            assertFalse(cleared)
        }
        file.bytes = original
        assertThrows(GeneralSecurityException::class.java) { read() }
        assertFalse(cleared)
    }

    @Test fun missingKeyDoesNotRequestAReplacementOnRead() {
        val other = RecordCipher { create ->
            assertFalse(create)
            throw GeneralSecurityException("locked")
        }
        record.write(original)
        assertThrows(GeneralSecurityException::class.java) { other.decrypt("diary", file.read()!!) }
    }

    @Test fun aFailedSettingsEditKeepsPreviousRightsAndReportsFailure() {
        val prefs = PrivatePreferences(emptyMap(), record)
        val first = prefs.edit().putLong("last", 10)
        val second = prefs.edit().putBoolean("granted", false)
        assertTrue(first.commit())
        assertTrue(second.commit())
        assertEquals(10, prefs.getLong("last", -1L))
        file.fail = true
        assertFalse(prefs.edit().putBoolean("granted", true).commit())
        assertFalse(prefs.getBoolean("granted", true))
        assertFalse(checkNotNull(file.bytes).decodeToString().contains("granted"))
        file.fail = false
        assertTrue(prefs.edit().clear().putString("target","other").commit())
        assertFalse(prefs.contains("last"))
        assertFalse(prefs.contains("granted"))
        assertEquals("other", prefs.getString("target", null))
    }
}
