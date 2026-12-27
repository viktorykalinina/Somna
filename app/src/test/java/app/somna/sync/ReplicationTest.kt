package app.somna.sync

import app.somna.data.Diary
import app.somna.data.ScreenSpan
import app.somna.data.Setting
import java.io.IOException
import java.util.zip.ZipException
import kotlinx.coroutines.runBlocking
import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplicationTest {
    private class FakeDrive : ReplicaStore {
        val files = mutableMapOf<String, Pair<String, ByteArray>>()
        var reads = 0
        var writes = 0
        var onUpload: () -> Unit = {}

        override suspend fun owner() = DriveUser("owner", "person@example.invalid")
        override suspend fun files() = files.map { (id, value) ->
            DriveFile(id, value.first, value.second.toByteString().sha256().hex())
        }

        override suspend fun download(file: DriveFile): String {
            reads++
            return decompress(files.getValue(file.id).second.inputStream())
        }

        override suspend fun upload(id: String?, name: String, content: ByteArray) {
            writes++
            onUpload()
            files[id ?: files.size.toString()] = name to content
        }
    }

    private val drive = FakeDrive()
    private val first = Diary(spans = listOf(ScreenSpan(100, 500, false)))
    private val second = Diary(latency = Setting(5, 1200))
    private var local = first

    private fun run(
        name: String = "phone",
        owner: String = "owner",
        cache: MutableSet<String> = mutableSetOf(),
    ) = runBlocking {
        replicate(drive, owner, name, cache, export = { local.encode() }) {
            local = local.merged(Diary.decode(it))
            local.encode()
        }
    }

    @Test
    fun recentUploadsAreNotDownloadedAgainButAnIndependentEditIsRead() {
        val session = mutableSetOf<String>()
        run(cache = session)
        local = local.merged(second)
        run(cache = session)
        assertEquals(0, drive.reads)
        val third = Diary(latency = Setting(15, 1300))
        drive.files["1"] = "tablet" to compress(third.encode())
        run(cache = session)
        assertEquals(1, drive.reads)
        assertEquals(first.merged(second).merged(third), local)
        run(cache = session)
        assertEquals(1, drive.reads)
    }

    @Test
    fun firstUploadAndSubsequentNoOp() {
        assertTrue(run())
        assertTrue(run())
        assertEquals(0, drive.reads)
        assertEquals(1, drive.writes)
        assertEquals(first.encode(), decompress(drive.files.getValue("0").second.inputStream()))
    }

    @Test
    fun twoOfflineDevicesRetainBothEditsAndCanRestoreToThird() {
        run("phone")
        local = second
        run("tablet")
        val expected = first.merged(second)
        assertEquals(expected, local)
        assertEquals(2, drive.files.size)
        assertEquals(first.encode(), decompress(drive.files.getValue("0").second.inputStream()))
        local = Diary()
        run("new")
        assertEquals(expected, local)
        assertEquals(3, drive.files.size)
    }

    @Test
    fun changedAccountBlocksTransferBeforeReadingRemoteFiles() {
        run()
        local = second
        assertThrows(AccountMismatch::class.java) { run(owner = "other") }
        assertEquals(0, drive.reads)
        assertEquals(1, drive.writes)
        assertEquals(second, local)
    }

    @Test
    fun concurrentLocalEditRequiresAnotherPass() {
        drive.onUpload = { local = local.merged(second) }
        assertFalse(run())
        assertTrue(run())
        assertEquals(2, drive.writes)
        assertEquals(first.merged(second).encode(), decompress(drive.files.getValue("0").second.inputStream()))
    }

    @Test
    fun duplicateFilesAfterTimeoutAreAllMerged() {
        drive.files["1"] = "phone" to compress(first.encode())
        drive.files["2"] = "phone" to compress(second.encode())
        local = Diary()
        run()
        assertEquals(first.merged(second), local)
        assertEquals(1, drive.writes)
    }

    @Test
    fun invalidDataNeverGetsOverwritten() {
        drive.files["1"] = "phone" to compress("{\"schema\": 99}")
        assertThrows(IllegalArgumentException::class.java) { run() }
        drive.files["1"] = "phone" to byteArrayOf(1, 2, 3)
        assertThrows(ZipException::class.java) { run() }
        assertEquals(0, drive.writes)
        assertEquals(first, local)
    }

    @Test
    fun failedWriteLeavesMergedChangesForRetry() {
        run("phone")
        local = second
        drive.onUpload = { throw IOException("offline") }
        assertThrows(IOException::class.java) { run("tablet") }
        assertEquals(first.merged(second), local)
        drive.onUpload = {}
        assertTrue(run("tablet"))
        assertEquals(2, drive.files.size)
    }
}
