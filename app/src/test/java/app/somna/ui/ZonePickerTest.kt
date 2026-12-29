package app.somna.ui

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class ZonePickerTest {
    @Test fun crossingDateLineUsesElapsedTimeEvenWhenArrivalLooksEarlier() {
        val departure = ZoneId.of("Asia/Tokyo")
        val arrival = ZoneId.of("America/Los_Angeles")
        val bedtime = LocalDateTime.of(2026, 12, 29, 22, 0)
        val wake = LocalDateTime.of(2026, 12, 29, 14, 0)
        val start = bedtime.flightInstants(departure).single()
        val end = wake.flightInstants(arrival).single()
        assertEquals(9 * 3_600_000L, end - start)
        val sameMoment = Instant.ofEpochMilli(end).atZone(departure).toLocalDateTime()
        assertEquals(LocalDateTime.of(2026, 12, 30, 7, 0), sameMoment)
        assertNotEquals(end, wake.flightInstants(departure).single())
    }

    @Test fun gapsRequireCorrectionAndFoldsExposeBothMoments() {
        val berlin = ZoneId.of("Europe/Berlin")
        assertTrue(LocalDateTime.of(2026, 3, 29, 2, 30).flightInstants(berlin).isEmpty())
        val repeated = LocalDateTime.of(2026, 10, 25, 2, 30).flightInstants(berlin)
        assertEquals(2, repeated.size)
        assertEquals(3_600_000L, repeated.last() - repeated.first())
        assertEquals(listOf("UTC+02:00", "UTC+01:00"), repeated.map {
            Instant.ofEpochMilli(it).atZone(berlin).offset.utcLabel()
        })
    }

    @Test fun pickerMatchesCitiesAndCommonOffsetFormatsWithoutNetworkAccess() {
        val nepal = FlightZone("Asia/Kathmandu", "Kathmandu", ZoneOffset.of("+05:45"))
        for (query in listOf("Kath", "asia/kathmandu", "+5", "UTC+05:45", "545", "GMT+0545")) {
            assertTrue(query, nepal.matches(query))
        }
        assertFalse(nepal.matches("-5"))
        val nyc = FlightZone("America/New_York", "Nueva York", ZoneOffset.ofHours(-5))
        for (query in listOf("nueva", "new york", "New_York", "−5", "UTC-05")) {
            assertTrue(query, nyc.matches(query))
        }
        assertFalse(nyc.matches("UTC+5"))
        val reversed = FlightZone("Etc/GMT+3", "Etc/GMT+3", ZoneOffset.ofHours(-3))
        assertFalse(reversed.matches("+3"))
        assertTrue(reversed.matches("-3"))
        assertTrue(reversed.matches(""))
        assertEquals("UTC+00:00", ZoneOffset.UTC.utcLabel())
    }

    @Test fun missingBoundaryZonesUseTheSameDeviceFallbackAsLegacyEntries() {
        val fallback = ZoneId.of("Asia/Bangkok")
        assertEquals(fallback, flightZone(null, fallback))
        assertEquals(fallback, flightZone("missing/timezone", fallback))
        assertEquals(ZoneId.of("Asia/Tokyo"), flightZone("Asia/Tokyo", fallback))
    }
}
