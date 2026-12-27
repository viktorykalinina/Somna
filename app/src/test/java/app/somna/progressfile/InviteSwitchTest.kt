package app.somna.progressfile

import app.somna.document.ACCESS
import app.somna.document.READ
import org.junit.Assert.*
import org.junit.Test

class InviteSwitchTest {
    private val before = Links("self", "outgoing")
        .add("first", "a", "A")
        .add("second", "b", "B")

    @Test
    fun disconnectCommitsOneEmptyProfileBeforeReleasingOnlyReportGrants() {
        val saved = mutableListOf<Links>()
        val released = mutableMapOf<String, Int>()
        before.detachForInvites(
            save = { saved += it },
            release = { uri, mode ->
                assertEquals(listOf(Links(before.self)), saved)
                released[uri] = mode
            },
        )
        assertEquals(mapOf("outgoing" to ACCESS, "first" to READ, "second" to READ), released)
        assertEquals(Links(before.self), saved.single())
    }

    @Test
    fun failedDisconnectPreservesAllFileAccess() {
        assertThrows(IllegalStateException::class.java) {
            before.detachForInvites(
                save = { error("Save rejected") },
                release = { _, _ -> fail("Release before commit") },
            )
        }
    }

    @Test
    fun receiveOnlyProfileDoesNotReleaseWriteAccess() {
        val released = mutableListOf<Int>()
        before.copy(output = null).detachForInvites(
            save = { assertEquals(Links(before.self), it) },
            release = { _, mode -> released += mode },
        )
        assertEquals(listOf(READ, READ), released)
    }
}
