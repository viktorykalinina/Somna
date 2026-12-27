package app.somna.watch

import app.somna.data.Group
import app.somna.data.IDLE_THRESHOLD
import app.somna.data.JOIN_GAP_LIMIT
import app.somna.data.Range
import app.somna.data.ScreenSpan
import app.somna.data.union

internal data class WatchMatch(
    val available: List<WatchSpan>,
    val screenOn: Long,
    val possibleWakes: List<WatchSpan>,
) {
    // Phone clues can be unconfirmed. Within each uninterrupted watch span,
    // apply the same rule as for screen pauses. Keep the checkboxes editable.
    val keptByDefault: Set<WatchSpan> = buildSet {
        var index = 0
        for (sleep in available) {
            var start = sleep.start
            var firstWake = -1
            while (start < sleep.end) {
                val wake = possibleWakes.getOrNull(index)?.takeIf { it.start < sleep.end }
                if ((wake?.start ?: sleep.end) - start >= IDLE_THRESHOLD) {
                    // Several quick toggles count as one gap, including the
                    // brief time between them. Never cross a watch or manual cut.
                    if (firstWake >= 0 && start - possibleWakes[firstWake].start < JOIN_GAP_LIMIT) {
                        addAll(possibleWakes.subList(firstWake, index))
                    }
                    firstWake = index
                }
                if (wake == null) break
                start = wake.end
                index++
            }
        }
    }

    val proposed get() = keeping(keptByDefault)

    fun keeping(asleep: Set<WatchSpan>) = available.masked(
        possibleWakes.filterNot { it in asleep }.map { Range(it.start, it.end) }, keepInside = false
    )
}

// Split disjoint chronological spans at the boundaries of an ordered mask.
// Both selections use half-open intervals, so a wake cannot cost an extra minute.
private fun List<WatchSpan>.masked(mask: List<Range>, keepInside: Boolean): List<WatchSpan> = buildList {
    var index = 0
    for (span in this@masked) {
        var cursor = span.start
        while (index < mask.size && mask[index].start < span.end) {
            val cut = mask[index]
            if (cut.end > cursor) {
                if (keepInside) add(WatchSpan(maxOf(cursor, cut.start), minOf(span.end, cut.end)))
                else if (cursor < cut.start) add(WatchSpan(cursor, cut.start))
                cursor = cut.end
            }
            if (cut.end > span.end) break
            index++
        }
        if (!keepInside && cursor < span.end) add(WatchSpan(cursor, span.end))
    }
}

internal fun WatchSession.matchPhone(
    screen: List<ScreenSpan>, navigation: List<Range>, selections: List<Group>,
): WatchMatch {
    // Reserve the entire selected group, including sleep latency and deliberate
    // wake gaps. Never patch these gaps with a second source of sleep.
    val reserved = selections.filter { it.selected }.map {
        Range(it.parts.first().start, it.parts.last().end)
    }.union()
    val available = asleep.masked(reserved, keepInside = false)
    val on = screen.filter { it.active && it.end > start && it.start < end }
        .map { Range(it.start, it.end) }.union()
    val lit = available.masked(on, keepInside = true)
    val wakes = lit.masked(navigation.union(), keepInside = true)
    return WatchMatch(available, lit.sumOf { it.end - it.start }, wakes)
}
