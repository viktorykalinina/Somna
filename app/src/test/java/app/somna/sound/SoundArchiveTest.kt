package app.somna.sound

import app.somna.security.*
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import javax.crypto.KeyGenerator
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SoundArchiveTest {
    @get:Rule val folder = TemporaryFolder()
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val now = System.currentTimeMillis()
    private val snippet = Snippet(now - 2_000, ShortArray(16_000) { (it % 31).toShort() }, 600, SoundHint.BURST)
    private var failIndex = false
    private var clock = now
    private var indexReads = 0
    private val directory get() = File(folder.root, SOUND_DIR)
    private fun archive() = SoundArchive(directory, { name ->
        val path = File(directory, "$name.sealed")
        ProtectedRecord("$SOUND_DIR/$name", object : RecordFile {
            override fun read(): ByteArray? {
                if (name == "index") indexReads++
                return path.takeIf { it.exists() }?.readBytes()
            }
            override fun replace(data: ByteArray) {
                if (failIndex && name == "index") throw IOException("full")
                path.writeBytes(data)
            }
        }, RecordCipher { key })
    }, { clock })

    @Test fun audioAndLabelsRoundTripOnlyThroughProtectedRecords() {
        val vault = archive()
        val id = vault.add(now - 4_000, snippet).clips.single().id
        vault.keep(id, true)
        vault.review(id, SoundKind.SNORE)
        val reopened = archive()
        val item = reopened.read().clips.single()
        assertEquals(SoundKind.SNORE, item.kind)
        assertTrue(item.keepForever)
        assertArrayEquals(snippet.pcm, reopened.samples(id))
        assertEquals(2, directory.listFiles()!!.size)
        assertFalse(File(directory, "index.sealed").readText().contains(id))
        val bytes = File(directory, "$id.sealed")
        bytes.writeBytes(bytes.readBytes().apply { this[lastIndex] = (last().toInt() xor 1).toByte() })
        assertThrows(GeneralSecurityException::class.java) { reopened.samples(id) }
        reopened.delete(id)
        assertFalse(bytes.exists())
        assertTrue(archive().read().clips.isEmpty())
    }

    @Test fun cleanupAndDeletionStayInsideTheCurrentArchive() {
        val other = folder.newFolder("sound")
        val index = File(other, "index.sealed").apply { writeText("preserve") }
        val audio = File(other, "other.sealed").apply { writeText("audio") }
        val vault = archive()
        vault.add(now - 4_000, snippet)
        vault.clear()
        assertTrue(archive().read().clips.isEmpty())
        assertEquals("preserve", index.readText())
        assertEquals("audio", audio.readText())
    }

    @Test fun expiryRemovesOnlyTemporaryAudioAndUnpinningOldAudioRemovesItImmediately() {
        val vault = archive()
        val id = vault.add(now, snippet).clips.single().id
        vault.keep(id, true)
        val temporary = vault.add(now, snippet).clips.single { it.id != id }.id
        clock = snippet.start + SOUND_RETENTION_MS - 1
        assertEquals(2, archive().read().clips.size)
        clock++
        val reopened = archive()
        assertEquals(id, reopened.read().clips.single().id)
        assertFalse(File(directory, "$temporary.sealed").exists())
        assertThrows(NoSuchElementException::class.java) { reopened.samples(temporary) }
        clock += 4 * SOUND_RETENTION_MS
        assertArrayEquals(snippet.pcm, reopened.samples(id))
        assertTrue(reopened.keep(id, false).clips.isEmpty())
        assertFalse(File(directory, "$id.sealed").exists())
        assertTrue(archive().read().clips.isEmpty())
    }

    @Test fun unpinningRecentAudioRestoresTheOriginalDeadline() {
        val vault = archive()
        val id = vault.add(now, snippet).clips.single().id
        vault.keep(id, true)
        clock = snippet.start + SOUND_RETENTION_MS - 1
        assertFalse(vault.keep(id, false).clips.single().keepForever)
        assertArrayEquals(snippet.pcm, archive().samples(id))
        clock++
        assertTrue(archive().read().clips.isEmpty())
        assertFalse(File(directory, "$id.sealed").exists())
    }

    @Test fun failedIndexWriteCannotRemoveAnExpiredPinOrTemporaryAudio() {
        val vault = archive()
        val id = vault.add(now, snippet).clips.single().id
        val pinned = vault.keep(id, true)
        clock = snippet.start + SOUND_RETENTION_MS
        failIndex = true
        assertThrows(IOException::class.java) { vault.keep(id, false) }
        assertEquals(pinned, vault.state.value)
        assertArrayEquals(snippet.pcm, archive().samples(id))
        failIndex = false
        val temporary = vault.add(clock, snippet.copy(start = clock)).clips.single { it.id != id }.id
        clock += SOUND_RETENTION_MS
        failIndex = true
        assertThrows(IOException::class.java) { vault.read() }
        assertTrue(File(directory, "$temporary.sealed").exists())
        failIndex = false
        assertEquals(pinned, archive().read())
        assertFalse(File(directory, "$temporary.sealed").exists())
        assertArrayEquals(snippet.pcm, archive().samples(id))
    }

    @Test fun interruptedCleanupRetriesEvenAfterTheIndexHasBeenCommitted() {
        val vault = archive()
        val id = vault.add(now, snippet).clips.single().id
        val saved = vault.keep(id, true)
        val temporary = vault.add(now, snippet).clips.single { it.id != id }.id
        val orphan = File(directory, "$temporary.sealed")
        assertTrue(orphan.delete())
        assertTrue(orphan.mkdir())
        val blocker = File(orphan, "busy").apply { writeText("busy") }
        val expired = vault.add(now, snippet).clips.single { it.id != id && it.id != temporary }.id
        clock = snippet.start + SOUND_RETENTION_MS
        assertThrows(IOException::class.java) { vault.read() }
        assertEquals(saved, vault.state.value)
        assertFalse(File(directory, "$expired.sealed").exists())
        assertTrue(blocker.delete())
        assertEquals(saved, archive().read())
        assertFalse(orphan.exists())
        assertArrayEquals(snippet.pcm, archive().samples(id))
    }

    @Test fun ongoingCaptureReusesVerifiedIndexAndStillExpiresClipsOnTime() {
        val vault = archive()
        val first = vault.add(now, snippet).clips.single().id
        clock = snippet.start + SOUND_RETENTION_MS
        val readsBefore = indexReads
        val newest = vault.add(now, snippet.copy(start = clock)).clips.single()
        // The post-write verification is still required.
        assertEquals(readsBefore + 1, indexReads)
        assertFalse(File(directory, "$first.sealed").exists())
        vault.keep(newest.id, true)
        vault.add(now, snippet.copy(start = clock + 1))
        assertTrue(archive().read().clips.single { it.id == newest.id }.keepForever)
        vault.clear()
        assertTrue(directory.listFiles()!!.isEmpty())
        assertEquals(1, vault.add(now, snippet.copy(start = clock + 2)).clips.size)
    }

    @Test fun interruptedPublishRecoversOrphansWithoutReplacingTheOldIndex() {
        val vault = archive()
        val original = vault.add(now - 4_000, snippet)
        failIndex = true
        assertThrows(IOException::class.java) { vault.add(now - 4_000, snippet.copy(start = now - 1_000)) }
        failIndex = false
        assertEquals(original, vault.state.value)
        assertEquals(original, archive().read())
        assertEquals(2, directory.listFiles()!!.size)
        val afterFailure = indexReads
        vault.add(now - 4_000, snippet.copy(start = now - 500))
        assertEquals(afterFailure + 2, indexReads)
        assertEquals(2, archive().read().clips.size)
    }
}
