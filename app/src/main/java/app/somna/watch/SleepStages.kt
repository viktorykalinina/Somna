package app.somna.watch

import androidx.health.connect.client.records.SleepSessionRecord as HC
import app.somna.data.Journal
import app.somna.data.Range
import java.time.LocalDate

// In priority order. A known stage overrides NO_STAGE. Screen states come last.
internal enum class Signal { AWAKE, REM, LIGHT, DEEP, UNSPECIFIED, NO_STAGE, ON, OFF, NO_SCREEN }

internal data class Segment(val start: Long, val end: Long, val type: Signal)

internal data class SleepTimeline(val stages: List<Segment>, val screen: List<Segment>) {
    val start get() = stages.first().start
    val end get() = stages.last().end
}

private fun Stage.signal(): Signal? = when (type) {
    HC.STAGE_TYPE_AWAKE, HC.STAGE_TYPE_AWAKE_IN_BED, HC.STAGE_TYPE_OUT_OF_BED -> Signal.AWAKE
    HC.STAGE_TYPE_LIGHT -> Signal.LIGHT
    HC.STAGE_TYPE_DEEP -> Signal.DEEP
    HC.STAGE_TYPE_REM -> Signal.REM
    HC.STAGE_TYPE_SLEEPING -> Signal.UNSPECIFIED
    else -> null
}

// Use the diary's actual sleep after onset delay, edits, day assignment and deduplication.
// An unreviewed watch can add detail to a manual entry, but never restore a dismissed session.
internal fun sleepTimelines(journal: Journal, day: LocalDate, sessions: List<WatchSession>): List<SleepTimeline> {
    val diary = journal.diary
    val sleeps = journal.daily(day).sleeps.filter { it.duration > 0 }
    if (sleeps.isEmpty() || diary.noSleep[day.toString()]?.checked == true) return emptyList()
    val start = sleeps.first().start
    val end = sleeps.last().end
    val signals = mutableListOf<Segment>()
    for (session in sessions) {
        if (session.end <= start || session.start >= end || session.stages.isEmpty()) continue
        val review = diary.reviews["watch-" + session.id]
        if (review != null && review.parts.none { it.selected && it.duration > 0 }) continue
        val hidden = review?.parts.orEmpty().filterNot { it.selected && it.duration > 0 }
        val matches = sleeps.filter { it.start < session.end && it.end > session.start }
        if (matches.isEmpty()) continue
        val from = maxOf(session.start, matches.first().start)
        val until = minOf(session.end, matches.last().end)
        for (stage in session.stages) {
            val type = stage.signal() ?: continue
            var a = maxOf(from, stage.start)
            val b = minOf(until, stage.end)
            // A manual entry can overlap a dismissed part of a split watch record.
            for (part in hidden) {
                if (part.start >= b || a >= b) break
                if (part.end <= a) continue
                if (a < part.start) signals += Segment(a, part.start, type)
                a = part.end
            }
            if (a < b) signals += Segment(a, b, type)
        }
    }
    for (span in diary.spans) {
        if (span.end <= start || span.start >= end) continue
        signals += Segment(maxOf(start, span.start), minOf(end, span.end), if (span.active) Signal.ON else Signal.OFF)
    }
    return timelines(sleeps, signals)
}

private data class Edge(val time: Long, val signal: Signal, val delta: Int)

private fun MutableList<Segment>.append(from: Long, until: Long, type: Signal) {
    val previous = lastOrNull()
    if (previous != null && previous.end == from && previous.type == type) {
        this[lastIndex] = previous.copy(end = until)
    } else add(Segment(from, until, type))
}

// Sweep half-open intervals once. Duplicate evidence must never count twice. In a
// merged screen history an active device takes precedence over an inactive one.
private fun timelines(sleeps: List<Range>, signals: List<Segment>): List<SleepTimeline> {
    val edges = buildList {
        fun span(start: Long, end: Long, type: Signal) {
            add(Edge(start, type, 1))
            add(Edge(end, type, -1))
        }
        for (sleep in sleeps) span(sleep.start, sleep.end, Signal.NO_STAGE)
        for (signal in signals) span(signal.start, signal.end, signal.type)
    }.sortedBy { it.time }
    val active = IntArray(Signal.entries.size)
    val result = mutableListOf<SleepTimeline>()
    var phases = mutableListOf<Segment>()
    var screen = mutableListOf<Segment>()
    var cursor = edges.first().time
    for ((time, type, delta) in edges) {
        if (time > cursor) {
            // Only explicit watch wake events may bridge separate diary periods.
            if (active[Signal.NO_STAGE.ordinal] > 0 || active[Signal.AWAKE.ordinal] > 0) {
                val phase = Signal.entries.first { active[it.ordinal] > 0 }
                val phone = when {
                    active[Signal.ON.ordinal] > 0 -> Signal.ON
                    active[Signal.OFF.ordinal] > 0 -> Signal.OFF
                    else -> Signal.NO_SCREEN
                }
                phases.append(cursor, time, phase)
                screen.append(cursor, time, phone)
            } else if (phases.isNotEmpty()) {
                result += SleepTimeline(phases, screen)
                phases = mutableListOf()
                screen = mutableListOf()
            }
        }
        active[type.ordinal] += delta
        cursor = time
    }
    if (phases.isNotEmpty()) result += SleepTimeline(phases, screen)
    return result
}
