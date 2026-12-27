package app.somna.document

import androidx.work.ExistingWorkPolicy.APPEND_OR_REPLACE
import androidx.work.ExistingWorkPolicy.KEEP
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Test

class FileWorkTest {
    @Test fun offlineChangesReusePendingWorkAndNeverCancelWrites() {
        val queue = FileWork("test")
        repeat(500) { assertEquals(KEEP, queue.policy()) }
        val running = UUID.randomUUID()
        queue.started(running)
        assertEquals(APPEND_OR_REPLACE, queue.policy())
        repeat(500) { assertEquals(KEEP, queue.policy()) }
        repeat(30) {
            queue.started(running)
            assertEquals(KEEP, queue.policy())
        }
        queue.started(UUID.randomUUID())
        assertEquals(APPEND_OR_REPLACE, queue.policy())
        assertEquals(KEEP, queue.policy())
    }
}
