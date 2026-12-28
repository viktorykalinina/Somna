package app.somna.sound

import java.io.IOException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RecordingPermitTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun noAutomaticCaptureWithoutBothConsentAndMarker() {
        val permit = RecordingPermit(folder.root.resolve("permission"))
        assertFalse(permit.allowed(true))
        assertFalse(permit.grant { false })
        assertFalse(permit.allowed(true))
        assertTrue(permit.grant { true })
        assertFalse(permit.allowed(false))
        assertTrue(permit.allowed(true))
    }

    @Test fun stopSurvivesFailedSettingsWriteAndRestart() {
        val file = folder.root.resolve("permission")
        val permit = RecordingPermit(file)
        assertTrue(permit.grant { true })
        assertTrue(permit.revoke { throw IOException("full") })
        assertFalse(RecordingPermit(file).allowed(true))
        assertFalse(permit.grant { false })
        assertFalse(RecordingPermit(file).allowed(true))
    }

    @Test fun consentCannotBeSharedBetweenTwoArchives() {
        val one = RecordingPermit(folder.root.resolve("a"))
        val two = RecordingPermit(folder.root.resolve("b"))
        assertTrue(one.grant { true })
        assertFalse(two.allowed(true))
    }
}
