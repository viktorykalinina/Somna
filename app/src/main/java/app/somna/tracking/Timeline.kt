package app.somna.tracking

import app.somna.data.ScreenSpan
import java.util.concurrent.TimeUnit

// A null state ends observation. In particular, powering off is not a screen-off event.
internal data class Transition(val time: Long, val active: Boolean?)

internal data class Timeline(val spans: List<ScreenSpan>, val open: Transition?)

/** Replay the opening event from Android instead of joining a saved state across a hole in the log. */
internal fun queryStart(
    now: Long,
    lastUpdate: Long?,
    openSince: Long?,
    earliest: Long = 0L,
): Long {
    val floor = maxOf(earliest, now - TimeUnit.DAYS.toMillis(10))
    if (lastUpdate == null || lastUpdate !in floor..now) return floor
    if (openSince != null && openSince in 0..lastUpdate) return maxOf(floor, openSince)
    // Include recent transitions that may have reached the system log after an empty query.
    return maxOf(floor, lastUpdate - TimeUnit.MINUTES.toMillis(5))
}

internal fun reconstruct(events: List<Transition>): Timeline {
    val ordered = events.sortedBy { it.time }
    val spans = mutableListOf<ScreenSpan>()
    var open: Transition? = null
    var index = 0
    while (index < ordered.size) {
        val event = ordered[index++]
        var ambiguous = event.active == null
        while (index < ordered.size && ordered[index].time == event.time) {
            if (ordered[index++].active != event.active) ambiguous = true
        }
        if (ambiguous) {
            open = null
            continue
        }
        val start = open
        if (start?.active != null && start.active != event.active) {
            spans += ScreenSpan(start.time, event.time, start.active)
        }
        // Repeated same-state transitions may hide a missing opposite transition.
        // Keep only the part with the most recent confirmed start.
        open = event
    }
    return Timeline(spans, open)
}
