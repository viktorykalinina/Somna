package app.somna.document

import app.somna.data.Diary
import app.somna.data.ScreenSpan
import app.somna.data.Setting
import app.somna.network.NetworkUnavailable
import app.somna.progressfile.reportBytes
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class DocumentTransferTest {
    private val original = Diary(spans = listOf(ScreenSpan(1, 2, true)))
    private val remote = Diary(latency = Setting(20, 42))
    private var local = original
    private var file = ""
    private var writes = 0

    private fun sync(
        create: Boolean = false,
        read: () -> String = { file },
        write: (ByteArray) -> Unit = { file = it.decodeToString(); writes++ },
    ) = runBlocking {
        transfer(create, read, write, { local.encode() }) {
            local = local.merged(Diary.decode(it))
            local.encode()
        }
    }

    @Test
    fun onlyTheCreateActionCanInitializeAnEmptyDocument() {
        assertThrows(InvalidDocument::class.java) { sync() }
        assertEquals(0, writes)
        sync(create = true)
        assertEquals(original.encode(), file)
        sync()
        assertEquals(1, writes)
    }

    @Test
    fun existingDocumentRequiresExplicitOpenBeforeEitherCopyCanChange() {
        file = remote.encode()
        assertThrows(InvalidDocument::class.java) { sync(create = true) }
        assertEquals(original, local)
        assertEquals(remote.encode(), file)
        assertEquals(0, writes)
        sync()
        assertEquals(original.merged(remote), local)
        assertEquals(local.encode(), file)
        assertEquals(1, writes)
    }

    @Test
    fun openingRequiresAnIdentifiableValidDiaryBeforeKeepingPermissions() {
        checkDiaryFile(original.encode())
        val old = """{"schema":1,"spans":[],"reviews":{},"goals":{},"latency":{"minutes":5,"changed":0}}"""
        checkDiaryFile(old)
        val report = reportBytes("a918e44e-8fc9-4417-9035-2210f6d14dfd", emptyMap()).decodeToString()
        for (invalid in listOf(report, "", "{}", remote.copy(schema = 2).encode(),
            old.replace("\"minutes\":5", "\"minutes\":-5"))) {
            assertThrows(InvalidDocument::class.java) { checkDiaryFile(invalid) }
        }
        file = report
        for (create in listOf(true, false)) {
            assertThrows(InvalidDocument::class.java) { sync(create = create) }
        }
        assertEquals(original, local)
        assertEquals(report, file)
        assertEquals(0, writes)
    }

    @Test
    fun createCannotReplaceContentThatAppearsBetweenChecks() {
        var reads = 0
        assertThrows(InvalidDocument::class.java) {
            sync(create = true, read = { if (++reads == 1) "" else remote.encode() })
        }
        assertEquals(original, local)
        assertEquals(0, writes)
    }

    @Test
    fun invalidOrUnrelatedContentNeverOverwritesEitherCopy() {
        for (invalid in listOf("{}", "[]", "{", "{\"schema\":1}", remote.copy(schema = 2).encode(),
            remote.copy(latency = Setting(-1, 0)).encode())) {
            file = invalid
            assertThrows(InvalidDocument::class.java) { sync() }
            assertEquals(original, local)
            assertEquals(invalid, file)
        }
        assertEquals(0, writes)
    }

    @Test
    fun concurrentEditIsMergedBeforeWrite() {
        var reads = 0
        val updated = remote.copy(latency = Setting(23, 43))
        file = remote.encode()
        sync(read = {
            if (++reads == 2) file = updated.encode()
            file
        })
        assertEquals(original.merged(updated), local)
        assertEquals(local.encode(), file)
        assertEquals(1, writes)
    }

    @Test
    fun repeatedRacesStopInsteadOfOverwritingAnotherWriter() {
        var reads = 0
        assertThrows(DocumentConflict::class.java) {
            sync(read = { if (++reads % 2 == 0) Diary().encode() else remote.encode() })
        }
        assertEquals(6, reads)
        assertEquals(0, writes)
    }

    @Test
    fun partialWriteOrFailedVerificationLeavesMergedDataOnDevice() {
        file = remote.encode()
        assertThrows(IOException::class.java) { sync(write = { throw IOException() }) }
        assertEquals(original.merged(remote), local)
        assertThrows(DocumentConflict::class.java) { sync(write = { file = "{" }) }
        assertThrows(InvalidDocument::class.java) { sync() }
        assertEquals(original.merged(remote), local)
        assertEquals("{", file)
    }

    @Test
    fun utf8AndSizeAreCheckedBeforeParsing() {
        assertEquals("сон", "сон".byteInputStream().readDocument(limit = 6))
        assertThrows(TooLarge::class.java) { "сон".byteInputStream().readDocument(limit = 5) }
        assertThrows(InvalidDocument::class.java) { byteArrayOf(-1).inputStream().readDocument() }
    }

    @Test
    fun networkLossAfterMergeDefersWritingAndRetryUsesLatestLocalRevision() {
        file = remote.encode()
        assertThrows(NetworkUnavailable::class.java) {
            sync(write = { throw NetworkUnavailable() })
        }
        assertEquals(remote.encode(), file)
        assertEquals(original.merged(remote), local)
        local = local.copy(latency = Setting(12, 43))
        sync()
        assertEquals(local.encode(), file)
        assertEquals(1, writes)
    }

    @Test
    fun networkLossAfterClosingStreamDoesNotCauseADuplicateWrite() {
        file = remote.encode()
        assertThrows(NetworkUnavailable::class.java) {
            sync(read = { if (writes > 0) throw NetworkUnavailable() else file })
        }
        assertEquals(original.merged(remote).encode(), file)
        sync()
        assertEquals(1, writes)
    }
}
