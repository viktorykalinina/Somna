package app.somna.data

import java.time.LocalDate

private const val MAX_BREAK = 30 * MINUTE
private const val MIN_TOTAL = 3 * HOUR

internal data class SleepDraft(val original: List<Group>, val autoIds: Set<String>) {
    val pendingIds = original.filter { !it.reviewed && it.source?.suggested == true }.mapTo(mutableSetOf()) { it.id }
}

// Run on the latest diary under the store lock. A new manual sleep, watch
// reading or overlapping device timeline need not share an existing source id.
internal fun Journal.validateAutoSleep(day: LocalDate, ids: Set<String>, latest: Diary, watch: List<Range>) {
    if (ids.isEmpty()) return
    val draft = Journal(latest, zone).sleepDraft(day, watch)
    val yesterday = day.minusDays(1)
    val newZero = latest.noSleep[yesterday.toString()]?.checked == true &&
        diary.noSleep[yesterday.toString()]?.checked != true
    if (latest.latency.minutes != diary.latency.minutes || !draft.autoIds.containsAll(ids) ||
        newZero && draft.original.any { it.id in ids && it.parts.first().let { part -> part.end.day(part.endZone.orZone(zone)) == yesterday } }
    ) throw EditingConflict()
}

// Work on the existing suggestions so source ids, joined gaps and latency
// survive a round trip through saveBatch. Only the editor changes selection.
internal fun Journal.sleepDraft(day: LocalDate, watch: List<Range> = emptyList()): SleepDraft {
    val current = groups(day)
    fun Group.eveningOf(date: LocalDate): Boolean {
        val end = parts.first().let { it.end.local(it.endZone.orZone(zone)) }
        return !reviewed && source?.active == false && !parts.first().inTransit(zone) &&
            end.hour >= 20 && end.toLocalDate() == date
    }

    // Before a night's first save, Journal.date cannot yet see its morning
    // continuation. Offer the evening only on the eventual wake date, so
    // saving the previous day's other pauses won't archive it by accident.
    val evening = current.filter { it.eveningOf(day) }
    val deferred = if (evening.isNotEmpty()) {
        val next = day.plusDays(1)
        autoSleepIds(next, evening + groups(next), watch)
    } else emptySet()
    val today = current.filterNot { it.id in deferred }
    val yesterday = day.minusDays(1)
    val previous = groups(yesterday).filter { it.eveningOf(yesterday) }
    val ids = autoSleepIds(day, previous + today, watch)
    val original = previous.filter { it.id in ids } + today
    return SleepDraft(original, ids)
}

private fun Journal.autoSleepIds(day: LocalDate, groups: List<Group>, watch: List<Range>): Set<String> {
    if (diary.noSleep[day.toString()]?.checked == true) return emptySet()
    val candidates = groups.filter { group ->
        val source = group.source
        !group.reviewed && source != null && !source.active && source.end - source.start >= HOUR &&
            group.parts.single().duration > 0
    }.sortedBy { it.parts.first().start }
    if (candidates.isEmpty()) return emptySet()
    val start = candidates.first().parts.first().start
    val end = candidates.maxOf { it.parts.first().end }
    val raw = diary.spans.filter { it.start < end && it.end > start }.distinct()
    // Protect archived decisions, manually split wakes and watch proposals,
    // including those spanning midnight or received from another device.
    val reserved = diary.reviews.values.mapNotNull { entry ->
        val from = entry.parts.first().start
        val until = entry.parts.last().end
        if (from < end && until > start) Range(from, until) else null
    } + watch
    fun blocked(from: Long, until: Long) = reserved.any { it.start < until && it.end > from }

    val result = mutableSetOf<String>()
    val run = mutableListOf<Group>()
    fun finish() {
        val last = run.lastOrNull()?.parts?.first() ?: return
        val local = last.endZone.orZone(zone)
        val wakeDay = if (last.inTransit(zone)) last.end.day(local) else date(last.end, local)
        if (wakeDay == day) {
            val total = run.sumOf { group -> group.parts.first().let { it.end - it.start } }
            if (run.size >= 2 && total >= MIN_TOTAL) result.addAll(run.map { it.id })
            // Two large intervals can already be one editable suggestion
            // after the existing sub-two-minute join. Verify its raw pauses.
            if (run.size == 1 && run.first().sourceCount > 1 && total >= MIN_TOTAL) {
                val long = raw.filter { !it.active && it.start >= last.start && it.end <= last.end && it.end - it.start >= HOUR }
                if (long.size >= 2 && long.sumOf { it.end - it.start } >= MIN_TOTAL) result += run.first().id
            }
        }
        run.clear()
    }
    for (candidate in candidates) {
        val source = requireNotNull(candidate.source)
        // Joined sources were checked for raw overlaps in Diary.freshSources.
        val conflict = candidate.sourceCount == 1 && raw.any {
            it != source && it.start < source.end && it.end > source.start
        }
        if (conflict || blocked(source.start, source.end)) {
            finish()
            continue
        }
        val previousEnd = run.lastOrNull()?.parts?.first()?.end
        if (previousEnd != null && (source.start - previousEnd !in 0L..MAX_BREAK || blocked(previousEnd, source.start))) {
            finish()
        }
        run += candidate
    }
    finish()
    return result
}
