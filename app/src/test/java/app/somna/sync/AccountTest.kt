package app.somna.sync

import org.junit.Assert.*
import org.junit.Test

class AccountTest {
    @Test fun localAndFileCopiesHaveNoGoogleInitial() {
        assertNull(accountInitial(null, null))
        assertNull(accountInitial("", " "))
    }

    @Test fun sharingAloneIdentifiesTheAccountAndDiaryTakesPrecedence() {
        assertEquals("Я", accountInitial(null, "я@example.org"))
        assertEquals("V", accountInitial("v@example.org", "v@example.org"))
        assertEquals("7", accountInitial("7@example.org", null))
    }

    @Test fun acceptsPrivateFolderAliasButNoOtherScopes() {
        val prefix = "https://www.googleapis.com/auth/drive."
        assertTrue(hasDiaryScope(listOf(prefix + "appdata")))
        assertTrue(hasDiaryScope(listOf(prefix + "appfolder")))
        assertFalse(hasDiaryScope(listOf(prefix + "file", prefix + "appdata.other")))
        assertFalse(hasDiaryScope(emptyList()))
    }
}
