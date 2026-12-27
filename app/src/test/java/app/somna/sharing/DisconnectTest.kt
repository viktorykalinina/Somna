package app.somna.sharing

import org.junit.Assert.*
import org.junit.Test

class DisconnectTest {
    @Test fun failedPersistenceHidesDownloadedTotalsButReservesTheOwnerUntilRetry() {
        val before = SharingState(account = "owner@example.invalid", ownerId = "owner",
            busy = true, people = listOf(Person("reader","reader@example.invalid", emptyMap())),
            loadedFiles = setOf("file"))
        val failed = before.afterDisconnect(cleared = false)
        assertTrue(failed.disconnectPending)
        assertEquals(before.ownerId, failed.ownerId)
        assertEquals(before.account, failed.account)
        assertTrue(failed.people.isEmpty() && failed.loadedFiles.isEmpty())
        assertFalse(failed.busy)
        val done = failed.afterDisconnect(cleared = true)
        assertFalse(done.connected || done.disconnectPending)
        assertNull(done.account)
    }
}
