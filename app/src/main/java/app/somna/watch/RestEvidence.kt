package app.somna.watch

import app.somna.data.MINUTE

internal const val FRESH_REST = 3 * MINUTE

internal data class RestEvidence(
    val start: Long, val end: Long, val resting: Boolean, val sleepStage: Boolean = false,
)

// Absence of steps is not evidence. Only an explicit, short zero-count sample
// or an actual sleep stage can open the microphone. Movement wins conflicts.
internal fun restDeadline(now: Long, evidence: List<RestEvidence>): Long {
    val fresh = evidence.filter { it.start < it.end && it.end > now - FRESH_REST && it.end <= now }
    val lastActivity = fresh.filterNot { it.resting }.maxOfOrNull { it.end } ?: Long.MIN_VALUE
    val rest = fresh.filter {
        it.resting && it.start >= lastActivity && (it.sleepStage || it.end - it.start in MINUTE..10 * MINUTE)
    }.maxOfOrNull { it.end } ?: return 0L
    return rest + FRESH_REST
}
