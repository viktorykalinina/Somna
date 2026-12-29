package app.somna.sound

import app.somna.security.*
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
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
    private var failAudio: String? = null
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
                if ((failIndex && name == "index") || name == failAudio) throw IOException("full")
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

    // Install the exact encrypted payload used before audio compression.
    private fun legacy(id: String, samples: ShortArray = snippet.pcm): File {
        val bytes = ByteArray(samples.size * 2)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(samples)
        return File(directory, "$id.sealed").apply {
            writeBytes(RecordCipher { key }.encrypt("$SOUND_DIR/$id", bytes))
        }
    }

    @Test fun legacyPackingPreservesEverySampleAndLeavesTheVerifiedIndexUntouched() {
        val vault = archive()
        val id = vault.add(now, snippet).clips.single().id
        vault.keep(id, true)
        vault.review(id, SoundKind.SNORE)
        val audio = legacy(id)
        val original = audio.readBytes()
        val index = File(directory, "index.sealed")
        val metadata = index.readBytes()
        clock += 2 * SOUND_RETENTION_MS
        val reopened = archive()
        val catalog = reopened.read()
        assertArrayEquals(snippet.pcm, reopened.samples(id))
        assertEquals("", reopened.compactLegacy("") { false })
        assertArrayEquals(original, audio.readBytes())
        assertNull(reopened.compactLegacy("") { true })
        val compressed = audio.readBytes()
        assertTrue(compressed.size < original.size)
        assertArrayEquals(metadata, index.readBytes())
        assertEquals(catalog, archive().read())
        assertArrayEquals(snippet.pcm, archive().samples(id))
        assertNull(reopened.compactLegacy("") { true })
        assertArrayEquals(compressed, audio.readBytes())
        assertTrue(archive().keep(id, false).clips.isEmpty())
        assertFalse(audio.exists())
    }

    @Test fun legacyBatchesAdvancePastCorruptionNoiseAndFailedWritesAcrossRestarts() {
        val vault = archive()
        repeat(4) { vault.add(now, snippet) }
        val ids = vault.read().clips.map { it.id }.sorted()
        val noise = ShortArray(snippet.pcm.size)
        val random = kotlin.random.Random(4242)
        for (i in noise.indices) noise[i] = random.nextInt().toShort()
        val broken = legacy(ids[0])
        broken.writeBytes(broken.readBytes().apply { this[lastIndex] = (last().toInt() xor 1).toByte() })
        val noisy = legacy(ids[1], noise)
        val blocked = legacy(ids[2])
        failAudio = ids[2]
        val valid = legacy(ids[3])
        val originals = listOf(broken, noisy, blocked, valid).map { it.readBytes() }
        val cursor = vault.compactLegacy("", limit = 3) { true }
        assertEquals(ids[2], cursor)
        val reopened = archive()
        reopened.read()
        assertNull(reopened.compactLegacy(checkNotNull(cursor), limit = 1) { true })
        listOf(broken, noisy, blocked).forEachIndexed { i, file ->
            assertArrayEquals(originals[i], file.readBytes())
        }
        assertTrue(valid.length() < originals.last().size)
        assertThrows(GeneralSecurityException::class.java) { reopened.samples(ids[0]) }
        assertArrayEquals(noise, reopened.samples(ids[1]))
        assertArrayEquals(snippet.pcm, reopened.samples(ids[2]))
        assertArrayEquals(snippet.pcm, reopened.samples(ids[3]))
    }

    @Test fun interruptedCompactionCannotResurrectDeletedAudio() {
        val vault = archive()
        val id = vault.add(now, snippet).clips.single().id
        val audio = legacy(id)
        assertEquals("", vault.compactLegacy("") {
            vault.delete(id)
            true
        })
        assertFalse(audio.exists())
        assertTrue(archive().read().clips.isEmpty())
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

    @Test fun legacyOffsetsArePersistedOnceInTheEncryptedIndexWithoutChangingAudio() {
        val id = archive().add(now, snippet).clips.single().id
        val audio = File(directory, "$id.sealed")
        val original = audio.readBytes()
        val index = File(directory, "index.sealed")
        val legacy = """{"clips":[{"id":"$id","start":${snippet.start},"durationMs":1000,"activeMs":600,"keepForever":true}]}"""
        index.writeBytes(RecordCipher { key }.encrypt("$SOUND_DIR/index", legacy.toByteArray()))
        val upgraded = archive().read().clips.single()
        assertNotNull(upgraded.startOffset)
        assertNotNull(upgraded.endOffset)
        assertTrue(upgraded.keepForever)
        val persisted = index.readBytes()
        assertEquals(upgraded, archive().read().clips.single())
        assertArrayEquals(persisted, index.readBytes())
        assertArrayEquals(original, audio.readBytes())
        assertArrayEquals(snippet.pcm, archive().samples(id))
    }
}
