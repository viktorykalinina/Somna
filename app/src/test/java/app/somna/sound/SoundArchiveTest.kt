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
    private val directory get() = File(folder.root, SOUND_DIR)
    private fun archive() = SoundArchive(directory) { name ->
        val path = File(directory, "$name.sealed")
        ProtectedRecord("$SOUND_DIR/$name", object : RecordFile {
            override fun read() = path.takeIf { it.exists() }?.readBytes()
            override fun replace(data: ByteArray) {
                if (failIndex && name == "index") throw IOException("full")
                path.writeBytes(data)
            }
        }, RecordCipher { key })
    }

    @Test fun audioAndLabelsRoundTripOnlyThroughProtectedRecords() {
        val vault = archive()
        val id = vault.add(now - 4_000, snippet).clips.single().id
        vault.review(id, SoundKind.SNORE)
        val reopened = archive()
        val item = reopened.read().clips.single()
        assertEquals(SoundKind.SNORE, item.kind)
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

    @Test fun interruptedPublishRecoversOrphansWithoutReplacingTheOldIndex() {
        val vault = archive()
        val original = vault.add(now - 4_000, snippet)
        failIndex = true
        assertThrows(IOException::class.java) { vault.add(now - 4_000, snippet.copy(start = now - 1_000)) }
        failIndex = false
        assertEquals(original, archive().read())
        assertEquals(2, directory.listFiles()!!.size)
    }
}
