package app.somna.sound

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal const val MAX_SESSION_MS = 12 * 60 * 60 * 1000L

internal data class SoundWindow(val start: Long, val end: Long) {
    operator fun contains(time: Long) = time >= start && time < end
}

internal data class RecordingPlan(val from: Int = 23 * 60, val until: Int = 7 * 60) {
    val valid: Boolean get() = from in 0..1439 && until in 0..1439 &&
        (until - from + 1440) % 1440 in 1..720

    // Choose the first occurrence of a repeated local time. A nonexistent time
    // falls on the first real minute after the gap, never in the previous day.
    private fun at(day: LocalDate, minute: Int, zone: ZoneId): Long {
        val local = day.atStartOfDay().plusMinutes(minute.toLong())
        val transition = zone.rules.getTransition(local)
        val instant = if (transition != null && transition.isGap) transition.instant
            else local.atZone(zone).toInstant()
        return instant.toEpochMilli()
    }

    fun nextWindow(now: Long, zone: ZoneId, exhausted: SoundWindow?): SoundWindow {
        val current = window(now, zone)
        return if (current == exhausted) window(current.end, zone) else current
    }

    // Returns the current window or the next one. Its end is always exclusive.
    fun window(now: Long, zone: ZoneId): SoundWindow {
        require(valid)
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        for (offset in -1L..3L) {
            val date = today.plusDays(offset)
            val start = at(date, from, zone)
            val endDate = if (until < from) date.plusDays(1) else date
            val end = minOf(at(endDate, until, zone), start + MAX_SESSION_MS)
            if (end > start && now < end) return SoundWindow(start, end)
        }
        error("Missing local recording window")
    }
}
