package app.somna.data

import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToLong

private const val DAY = 24 * HOUR
internal enum class Continuity { STEADY, MIXED, FRAGMENTED }
internal enum class RoutineBand { LOW, MIDDLE, HIGH }

// Position on the 20:00 to 20:00 dial. Split at offset changes before
// wrapping, otherwise a repeated hour looks like a full day of sleep.
internal fun Range.clockBars(zone: ZoneId): List<Range> {
    val bars = mutableListOf<Range>()
    var cursor = start
    while (cursor < end) {
        val local = cursor.local(zone)
        val transition = zone.rules.nextTransition(local.toInstant())?.instant?.toEpochMilli()
        val stop = minOf(end, transition ?: end)
        if (stop - cursor >= DAY) return listOf(Range(0, DAY))
        val a = (local.toLocalTime().toNanoOfDay() / 1_000_000 + 4 * HOUR) % DAY
        val b = a + (stop - cursor)
        bars.add(Range(a, minOf(b, DAY)))
        if (b > DAY) bars.add(Range(0, b - DAY))
        cursor = stop
    }
    return bars.union()
}

internal data class SleepDay(val daily: Daily, val main: List<Range>, val naps: List<Range>) {
    val mainTotal = main.sumOf { it.duration }
    val napTotal = naps.sumOf { it.duration }
    val awakenings = main.zipWithNext().mapNotNull { (a, b) ->
        if (b.start > a.end) Range(a.end, b.start) else null
    }
    val awake = awakenings.sumOf { it.duration }
    val longWakes = awakenings.count { it.duration > 5 * MINUTE }

    // Two diary-visible continuity measures from Ohayon et al., PMID 28346153.
    // A preset latency is not an observation. No inference about unrecorded wakes.
    val continuity: Continuity? get() {
        val age = daily.guide
        if (main.isEmpty() || age in listOf(SleepGuide.NEWBORN, SleepGuide.INFANT, SleepGuide.TODDLER)) return null
        val limit = if (age == SleepGuide.OLDER_ADULT) 2 else 1
        val high = when (age) {
            SleepGuide.ADULT, SleepGuide.YOUNG_ADULT, SleepGuide.SCHOOL -> 41 * MINUTE
            SleepGuide.OLDER_ADULT -> Long.MAX_VALUE
            else -> 51 * MINUTE
        }
        return when {
            awake <= 20 * MINUTE && longWakes <= limit -> Continuity.STEADY
            longWakes >= 4 || awake >= high -> Continuity.FRAGMENTED
            else -> Continuity.MIXED
        }
    }
}

// Diary adaptation of the longest sleep block rule (PLOS Medicine 1003782).
// Grouping affects labels only. Each real gap stays awake, even in a single entry.
internal fun Journal.sleepDay(daily: Daily): SleepDay {
    val sleeps = daily.sleeps.filter { it.duration > 0 }
    if (sleeps.isEmpty()) return SleepDay(daily, emptyList(), emptyList())
    val linked = confirmedEntries(daily.day).flatMap { entry ->
        entry.parts.zipWithNext().mapNotNull { (a,b) ->
            if (a.selected && b.selected && a.duration > 0 && b.duration > 0)
                Range(a.end, b.sleepStart) else null
        }
    }
    val blocks = mutableListOf<MutableList<Range>>()
    for (sleep in sleeps) {
        val last = blocks.lastOrNull()?.last()?.end
        if (last == null || sleep.start - last > HOUR && linked.none { it.start <= last && it.end >= sleep.start }) {
            blocks.add(mutableListOf())
        }
        blocks.last().add(sleep)
    }
    // Avoid treating an isolated, brief afternoon nap as the main sleep.
    val main = blocks.filter { group ->
        val total = group.sumOf { it.duration }
        total >= 3 * HOUR || total >= 30 * MINUTE && group.any {
            it.start.local(onsetZone(it)).hour !in 8..19 || it.end.day(wakeZone(it)) != it.start.day(onsetZone(it))
        }
    }.maxByOrNull { group -> group.sumOf { it.duration } }
    return SleepDay(daily, main.orEmpty(), blocks.filterNot { it === main }.flatten())
}

internal data class SleepRoutine(
    val rows: List<SleepDay>,
    val pairs: Int,
    val score: Double?,
    val band: RoutineBand?,
    val onsetShift: Long?,
    val wakeShift: Long?,
    val clockChange: Boolean
) {
    val recorded = rows.count { it.daily.recorded }
    val inRange = rows.count { it.daily.rating == SleepRating.RECOMMENDED }
    val noSleep = rows.count { it.daily.recorded && it.daily.total == 0L }
    val shortfall = rows.filter { it.daily.recorded }.sumOf { (it.daily.goal - it.daily.total).coerceAtLeast(0) }
    val napTotal = rows.sumOf { it.napTotal }
    val mainTotal = rows.sumOf { it.mainTotal }
}

// Compare true time-aligned intervals. A sleep that straddles the boundary
// contributes on both sides, but never twice to the same comparison.
private fun List<Range>.since(start: Long): List<Range> {
    val i = binarySearch { if (it.end <= start) -1 else 1 }.inv()
    return buildList {
        for (index in i until this@since.size) {
            val item = this@since[index]
            if (item.start >= start + DAY) break
            add(Range(maxOf(0, item.start - start), minOf(DAY, item.end - start)))
        }
    }
}

private fun mismatch(a: List<Range>, b: List<Range>): Long {
    var i = 0
    var j = 0
    var common = 0L
    while (i < a.size && j < b.size) {
        val x = a[i]
        val y = b[j]
        common += (minOf(x.end, y.end) - maxOf(x.start, y.start)).coerceAtLeast(0)
        if (x.end <= y.end) i++ else j++
    }
    return a.sumOf { it.duration } + b.sumOf { it.duration } - 2 * common
}

private fun clockShift(a: Long, b: Long, zone: ZoneId): Long {
    fun millis(t: Long) = t.local(zone).toLocalTime().toNanoOfDay() / 1_000_000
    val d = abs(millis(a) - millis(b))
    return minOf(d, DAY - d)
}

internal fun Journal.sleepRoutine(end: LocalDate): SleepRoutine {
    val rows = period(end.minusDays(6), end).days.map(::sleepDay)
    fun boundary(date: LocalDate, local: ZoneId) = date.atTime(20, 0).atZone(local).toInstant().toEpochMilli()
    var clockChange = false
    val zones = rows.map { localZone(it.daily.day) }
    val frames = rows.mapIndexed { i, row ->
        val date = row.daily.day
        val local = zones[i]
        val start = boundary(date.minusDays(1), local)
        // A flight does not represent an irregular night. Never align two
        // different local clocks as though they were one continuous day.
        val travel = confirmedEntries(date).any { entry -> entry.parts.any { it.selected } && entry.inTransit(zone) }
        if (travel || boundary(date, local) - start != DAY) {
            clockChange = true
            null
        } else if (!row.daily.recorded) null else confirmedSleep.since(start)
    }
    var pairs = 0
    var different = 0L
    var anySleep = false
    val onsets = mutableListOf<Long>()
    val wakes = mutableListOf<Long>()
    for (i in 1..rows.lastIndex) {
        val a = frames[i-1] ?: continue
        val b = frames[i] ?: continue
        val anchor = rows[i].daily.day.atStartOfDay(zones[i]).toInstant()
        if (zones[i-1].rules.getOffset(anchor) != zones[i].rules.getOffset(anchor)) {
            clockChange = true
            continue
        }
        if (a.isNotEmpty() || b.isNotEmpty()) anySleep = true
        pairs++
        different += mismatch(a, b)
        val x = rows[i-1].main
        val y = rows[i].main
        if (x.isNotEmpty() && y.isNotEmpty()) {
            onsets += clockShift(x.first().start, y.first().start, zones[i])
            wakes += clockShift(x.last().end, y.last().end, zones[i])
        }
    }
    // Phillips et al., 2017. Do not turn a week of wakefulness into a perfect score.
    val score = if (anySleep) 100.0 - 200.0 * different / (DAY * pairs) else null
    val minor = diary.profile.years.toIntOrNull()?.let { it < 18 } == true
    // Adult comparison bands from Chaput et al. (PMID 39603689), not clinical limits.
    val band = when {
        minor || score == null || pairs < 6 -> null
        score > 87.3 -> RoutineBand.HIGH
        score < 71.6 -> RoutineBand.LOW
        else -> RoutineBand.MIDDLE
    }
    return SleepRoutine(rows, pairs, score, band,
        onsets.takeIf { it.isNotEmpty() }?.average()?.roundToLong(),
        wakes.takeIf { it.isNotEmpty() }?.average()?.roundToLong(), clockChange)
}
