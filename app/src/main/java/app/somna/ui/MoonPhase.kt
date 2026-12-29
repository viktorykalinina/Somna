package app.somna.ui

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

internal data class MoonLocation(val latitude: Double, val longitude: Double)

internal enum class MoonPhase {
    NEW, WAXING_CRESCENT, FIRST_QUARTER, WAXING_GIBBOUS,
    FULL, WANING_GIBBOUS, LAST_QUARTER, WANING_CRESCENT
}

internal data class MoonPicture(val phase: MoonPhase, val lit: Double, val rotation: Float)

// Use local midnight within the chosen sleep date for history. Never infer a
// time zone from longitude, since the user can also set a zone manually.
internal fun moonTime(day: LocalDate, zone: ZoneId, now: Long): Long =
    if (day == Instant.ofEpochMilli(now).atZone(zone).toLocalDate()) now
    else day.atStartOfDay(zone).toInstant().toEpochMilli()

private fun degrees(value: Double) = Math.toRadians(value % 360.0)

private data class Direction(val x: Double, val y: Double, val z: Double) {
    fun dot(v: Direction) = x * v.x + y * v.y + z * v.z
    fun cross(v: Direction) = Direction(y * v.z - z * v.y, z * v.x - x * v.z, x * v.y - y * v.x)

    fun from(observer: Direction, parallax: Double): Direction {
        val v = Direction(x - parallax * observer.x, y - parallax * observer.y, z - parallax * observer.z)
        val norm = sqrt(v.dot(v))
        return Direction(v.x / norm, v.y / norm, v.z / norm)
    }
}

// Truncated solar and lunar series (Meeus, Astronomical Algorithms, ch. 25/47/48).
// For the diary illustration only. No horizon, refraction or eclipse simulation.
internal fun moonAt(time: Long, location: MoonLocation?): MoonPicture {
    val days = time / 86_400_000.0 - 10_957.5 // from 2000-01-01 12:00 UTC
    val obliquity = degrees(23.43929 - 0.000000356 * days)
    fun equatorial(lon: Double, lat: Double): Direction {
        val y = cos(lat) * sin(lon)
        return Direction(cos(lat) * cos(lon), y * cos(obliquity) - sin(lat) * sin(obliquity),
            y * sin(obliquity) + sin(lat) * cos(obliquity))
    }
    val solarAnomaly = degrees(357.52911 + 0.98560028 * days)
    val sunLon = degrees(280.46646 + 0.98564736 * days + 1.9146 * sin(solarAnomaly) +
        0.0200 * sin(2 * solarAnomaly))
    val sun = equatorial(sunLon, 0.0)
    val d = degrees(297.85019 + 12.19074912 * days)
    val m = degrees(134.96340 + 13.06499295 * days)
    val f = degrees(93.27210 + 13.22935024 * days)
    val lon = degrees(218.31645 + 13.17639648 * days +
        6.289 * sin(m) + 1.274 * sin(2 * d - m) + 0.658 * sin(2 * d) + 0.214 * sin(2 * m) -
        0.186 * sin(solarAnomaly) - 0.114 * sin(2 * f) + 0.059 * sin(2 * d - 2 * m) +
        0.057 * sin(2 * d - solarAnomaly - m) + 0.053 * sin(2 * d + m) +
        0.046 * sin(2 * d - solarAnomaly) + 0.041 * sin(m - solarAnomaly) - 0.035 * sin(d))
    val lat = degrees(5.128 * sin(f) + 0.281 * sin(m + f) + 0.278 * sin(m - f) +
        0.173 * sin(2 * d - f) + 0.055 * sin(2 * d + f - m) + 0.046 * sin(2 * d - f - m))
    val distance = 385001 - 20905 * cos(m) - 3699 * cos(2 * d - m) - 2956 * cos(2 * d) - 570 * cos(2 * m)
    val moon = equatorial(lon, lat)
    val separation = moon.dot(sun)
    val ratio = distance / 149_597_871.0
    val lit = (1 + (ratio - separation) / sqrt(1 - 2 * ratio * separation + ratio * ratio)) / 2

    // A primary phase name covers about half a day either side of the event.
    // The illuminated area is continuous, independent of that naming window.
    val age = (Math.toDegrees(lon - sunLon) + 720) % 360
    val phase = when {
        age < 6 || age >= 354 -> MoonPhase.NEW
        age < 84 -> MoonPhase.WAXING_CRESCENT
        age < 96 -> MoonPhase.FIRST_QUARTER
        age < 174 -> MoonPhase.WAXING_GIBBOUS
        age < 186 -> MoonPhase.FULL
        age < 264 -> MoonPhase.WANING_GIBBOUS
        age < 276 -> MoonPhase.LAST_QUARTER
        else -> MoonPhase.WANING_CRESCENT
    }

    // Project sunlight onto the observer's sky plane. Without a location,
    // show the conventional celestial north at the top of the illustration.
    val here = location?.takeIf { it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0 }
    val up = if (here != null) {
        val latitude = degrees(here.latitude)
        val sidereal = degrees(280.460618 + 360.985647366 * days + here.longitude)
        Direction(cos(latitude) * cos(sidereal), cos(latitude) * sin(sidereal), sin(latitude))
    } else Direction(0.0, 0.0, 1.0)
    val view = if (here == null) moon else moon.from(up, 6371 / distance)
    val right = view.cross(up)
    val down = view.cross(right)
    val rotation = Math.toDegrees(atan2(sun.dot(down), sun.dot(right))).toFloat()
    return MoonPicture(phase, lit.coerceIn(0.0, 1.0), rotation)
}
