package app.somna.ui

import org.junit.Assert.*
import org.junit.Test

class SkyPositionTest {
    @Test fun onlyFreshRoundedCoordinatesFromTheCurrentZoneAreUsed() {
        val now = 100_000_000L
        val limit = now - 6 * 60 * 60_000L
        assertEquals(MoonLocation(51.5, -.5), skyPoint(51.628, -.36, limit, now, 0))
        assertNull(skyPoint(51.0, 0.0, limit - 1, now, 0))
        assertNull(skyPoint(51.0, 0.0, now - 1, now, now))
        assertNull(skyPoint(51.0, 0.0, now + 1, now, 0))
        assertNull(skyPoint(51.0, 0.0, 0, 100L, 0))
        assertNull(skyPoint(Double.NaN, 0.0, now, now, 0))
        assertNull(skyPoint(0.0, -180.01, now, now, 0))
        assertNull(skyPoint(91.0, 0.0, now, now, 0))
    }

    @Test fun showingMoonNeverStartsActiveLocationAndClosingDiscardsPendingIntent() {
        val sky = SkyPosition()
        sky.show()
        assertTrue(sky.visible)
        assertFalse(sky.requested)
        sky.permission(false)
        assertNull(sky.location)
        assertFalse(sky.requested)
        sky.permission(true)
        assertTrue(sky.requested)
        sky.clear()
        assertFalse(sky.requested)
        sky.permission(true)
        sky.dismiss()
        sky.permission(true)
        assertFalse(sky.visible)
        assertFalse(sky.requested)
    }
}
