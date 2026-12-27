package app.somna.document

import app.somna.data.Diary
import app.somna.data.Setting
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class DocumentCipherTest {
    private companion object {
        fun password() = CharArray(18) { ('а'.code + it).toChar() }
        val cipher by lazy { DocumentCipher.create(password()) }
    }

    private val phone = Diary(latency = Setting(7, 42))
    private val remote = Diary(goals = mapOf("2026-02-10" to Setting(430, 12)))
    private var current = phone
    private var file = byteArrayOf()
    private var writes = 0
    private var merges = 0

    private fun sync(creating: Boolean = false, key: DocumentCipher? = cipher, read: () -> ByteArray = { file }) =
        runBlocking {
            transferFile(creating, key, read, { file = it; writes++ }, { current.encode() }) {
                merges++
                current = current.merged(Diary.decode(it))
                current.encode()
            }
        }

    @Test fun newFileRequiresProtectionAndReopensOnAnotherInstallation() {
        assertThrows(InvalidDocument::class.java) { sync(true, null) }
        assertEquals(0, writes)
        sync(true)
        assertFalse(file.decodeToString().contains("latency"))
        val portable = DocumentCipher.unlock(password(), file)
        assertEquals(phone.encode(), portable.open(file))
        assertEquals(1, writes)
        sync(key = DocumentCipher.fromPreferences(portable.forPreferences()))
        assertEquals(1, writes)
    }

    @Test fun freshNonceOnEveryWriteAndSeparateSaltForEachFile() {
        val bytes = phone.encode().encodeToByteArray()
        val first = cipher.seal(bytes)
        val updated = cipher.seal(bytes)
        assertFalse(first.contentEquals(updated))
        assertEquals(cipher.open(first), cipher.open(updated))
        val other = DocumentCipher.create(password())
        assertFalse(other.forPreferences() == cipher.forPreferences())
        assertThrows(UnlockFailed::class.java) { other.open(first) }
    }

    @Test fun wrongPasswordOrCorruptedDataNeverReachesMergeOrWrite() {
        file = cipher.seal(remote.encode().encodeToByteArray())
        val before = file.copyOf()
        assertThrows(UnlockFailed::class.java) { DocumentCipher.unlock(CharArray(18) { 'x' }, file) }
        for (index in listOf(7, 25, file.lastIndex)) {
            val changed = file.copyOf()
            changed[index] = (changed[index].toInt() xor 1).toByte()
            assertThrows(UnlockFailed::class.java) { sync(read = { changed }) }
        }
        assertEquals(0, writes)
        assertEquals(0, merges)
        assertEquals(phone, current)
        assertArrayEquals(before, file)
    }

    @Test fun synchronizationMergesAndVerifiesWithoutSwitchingFormats() {
        file = cipher.seal(remote.encode().encodeToByteArray())
        sync()
        assertEquals(phone.merged(remote), current)
        assertEquals(current.encode(), cipher.open(file))
        assertThrows(InvalidDocument::class.java) { sync(key = null) }
        assertThrows(InvalidDocument::class.java) { sync(read = { remote.encode().encodeToByteArray() }) }
        assertThrows(InvalidDocument::class.java) { sync(read = { file.copyOf(16) }) }
        assertEquals(1, writes)
        assertEquals(1, merges)
    }

    @Test fun existingJsonWaitsForExplicitConsentAndRemainsReadableAfterSync() {
        assertEquals(DocumentMode.PAUSED_JSON, DocumentMode.restore(hasKey = false, consent = false))
        assertEquals(DocumentMode.CONFIRMED_JSON, DocumentMode.restore(hasKey = false, consent = true))
        assertEquals(DocumentMode.ENCRYPTED, DocumentMode.restore(hasKey = true, consent = true))
        file = remote.encode().encodeToByteArray()
        sync(key = null)
        assertEquals(phone.merged(remote), Diary.decode(file.decodeToString()))
    }

    @Test fun protectedCreationDoesNotReplaceContentAppearingDuringSelection() {
        val existing = cipher.seal(remote.encode().encodeToByteArray())
        var reads = 0
        assertThrows(InvalidDocument::class.java) {
            sync(creating = true, read = { if (++reads == 1) byteArrayOf() else existing })
        }
        assertEquals(0, writes)
        assertEquals(0, merges)
    }

    @Test fun passwordAndKeyValidationFailClosed() {
        for (bad in listOf(CharArray(0), CharArray(MIN_PASSWORD) { ' ' }, CharArray(MAX_PASSWORD + 1))) {
            assertThrows(IllegalArgumentException::class.java) { DocumentCipher.create(bad) }
        }
        for (bad in listOf(null, "", "bad!", "MTIzNA==")) {
            assertThrows(UnlockFailed::class.java) { DocumentCipher.fromPreferences(bad) }
        }
    }
}
