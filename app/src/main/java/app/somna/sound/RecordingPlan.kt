package app.somna.sound

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal const val MAX_SESSION_MS = 12 * 60 * 60 * 1000L

// Unknown state must never grant access to the microphone.
internal enum class PhoneState {
    SCREEN_OFF, LOCKED, ACTIVE;

    fun allowsAutoRecording(watchRest: Boolean) =
        this == SCREEN_OFF || (this == LOCKED && watchRest)

    companion object {
        // Non-interactive also includes an illuminated ambient display. During
        // a transition, wait for both signals to agree before opening the mic.
        fun resolve(interactive: Boolean?, locked: Boolean?, displayOff: Boolean?) = when {
            interactive == false && displayOff == true -> SCREEN_OFF
            interactive == true && displayOff == false && locked == true -> LOCKED
            else -> ACTIVE
        }
    }
}

internal data class SoundWindow(val start: Long, val end: Long) {
    operator fun contains(time: Long) = time >= start && time < end

    fun canRecord(now: Long, restart: Long, phone: PhoneState) =
        now in this && now >= restart && phone.allowsAutoRecording(watchRest = false)
}

internal data class RecordingPlan(
    val from: Int = 23 * 60, val until: Int = 7 * 60, val onRest: Boolean = false
) {
    val valid: Boolean get() = from in 0..1439 && until in 0..1439 &&
        (onRest || (until - from + 1440) % 1440 in 1..720)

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
        require(valid && !onRest)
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
