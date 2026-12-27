package app.somna.document

import android.content.Intent
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentGrantsTest {
    private val persist = Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
    private val write = Intent.FLAG_GRANT_WRITE_URI_PERMISSION

    @Test fun identityUsesProviderAndOpaqueIdNotDisplayNameOrUserPrefix() {
        val key = documentKey("local.documents", "primary:Sleep/A")
        assertEquals(key, documentKey("0@local.documents", "primary:Sleep/A"))
        assertNotEquals(key, documentKey("other.documents", "primary:Sleep/A"))
        assertNotEquals(key, documentKey("local.documents", "primary:Sleep/a"))
    }

    @Test fun incomingReportsOnlyNeedReadButNeitherFileMayUseATemporaryGrant() {
        assertTrue(offered(READ or persist, READ))
        assertTrue(offered(ACCESS or persist, READ))
        assertTrue(offered(ACCESS or persist, ACCESS))
        assertFalse(offered(READ or persist, ACCESS))
        assertFalse(offered(write or persist, ACCESS))
        assertFalse(offered(ACCESS, ACCESS))
        assertFalse(offered(ACCESS, READ))
    }

    @Test fun cleanupDropsOrphansAndTrimsOverbroadPermissions() {
        assertEquals(ACCESS, unusedModes(ACCESS, 0))
        assertEquals(READ, unusedModes(READ, 0))
        assertEquals(write, unusedModes(ACCESS, READ))
        assertEquals(0, unusedModes(READ, READ))
        assertEquals(0, unusedModes(ACCESS, ACCESS))
    }

    @Test fun grantIsRetainedOnlyAfterSuccessfulSetup() = runBlocking {
        var held = false
        retainIfConnected({ held = true }, { held = false }) { assertTrue(held) }
        assertTrue(held)
    }

    @Test fun revokedPermissionStorageFailureOrCancellationRollBackTheGrant() {
        for (failure in listOf(SecurityException(), IOException(), CancellationException())) {
            var held = false
            assertThrows(failure.javaClass) {
                runBlocking {
                    retainIfConnected({ held = true }, { held = false }) { throw failure }
                }
            }
            assertFalse(held)
        }
    }

    @Test fun failedAcquisitionNeverReleasesAnotherRolesAccess() {
        var releases = 0
        assertThrows(SecurityException::class.java) {
            runBlocking {
                retainIfConnected({ throw SecurityException() }, { releases++ }) { error("Unexpected access") }
            }
        }
        assertEquals(0, releases)
    }
}
