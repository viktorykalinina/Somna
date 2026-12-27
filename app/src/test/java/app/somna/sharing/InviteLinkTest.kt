package app.somna.sharing

import org.junit.Assert.*
import org.junit.Test

class InviteLinkTest {
    private val id = "1Qw_9-ABC017xy"
    private val site = "https://viktorykalinina.github.io/Somna/invite/#"

    @Test fun linkDoesNotPutAnIdentifierInTheRequestToTheSite() {
        assertEquals(site + id, InviteLink.url(id))
        assertEquals(id, InviteLink.parse("  " + InviteLink.url(id) + "\n"))
        assertEquals(id, InviteLink.parse("https://viktorykalinina.github.io/Somna/en/invite/#$id"))
        assertEquals(id, InviteLink.parse("somna://invite/$id"))
        assertEquals(id, InviteLink.parse(id))
    }

    @Test fun standardDriveLinksCanBePastedWithoutFollowingThem() {
        assertEquals(id, InviteLink.parse("https://drive.google.com/file/d/$id/view?usp=sharing"))
        assertEquals(id, InviteLink.parse("https://drive.google.com/open?id=$id&usp=drive_copy"))
    }

    @Test fun rejectsLookalikesListsAndEmbeddedCommands() {
        listOf("", " ", "some@email.test", "somna://invite/", "somna://invite/../$id",
            "$site$id,$id", "$site$id?extra", "$site$id%2Fmore", "$site$id\n$id",
            "somna://invite/$id#Intent;scheme=https;end", "https://drive.google.com.evil.test/file/d/$id/view",
            "https://drive.google.com/file/d/$id/view?x=1&id=other", "https://drive.google.com/open?id=$id&id=other",
            "https://viktorykalinina.github.io@invalid.test/Somna/invite/#$id", "x".repeat(257)
        ).forEach { assertNull(it, InviteLink.parse(it)) }
        assertThrows(IllegalArgumentException::class.java) { InviteLink.url("a/b") }
    }
}
