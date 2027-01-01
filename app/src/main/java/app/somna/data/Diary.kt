package app.somna.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

const val MINUTE = 60_000L
const val HOUR = 60 * MINUTE
const val INITIAL_GOAL = 480
const val MAX_MINUTES = 24 * 60
internal const val IDLE_THRESHOLD = 15 * MINUTE
internal const val JOIN_GAP_LIMIT = 2 * MINUTE

@Serializable
data class ScreenSpan(val start: Long, val end: Long, val active: Boolean,
                      val startZone: String? = null, val endZone: String? = null) {
    val id get() = (if (active) "on" else "off") + "_${start}_${end}"
    val suggested get() = !active && end - start > IDLE_THRESHOLD
    fun valid() = start > 0 && end in (start + 1)..MAX_TIMESTAMP &&
        validZone(startZone) && validZone(endZone)
}

private const val MAX_TIMESTAMP = 253402300799999L

@Serializable
data class Part(val start: Long, val end: Long, val delay: Int, val selected: Boolean,
                val startZone: String? = null, val endZone: String? = null) {
    val sleepStart get() = start + delay * MINUTE
    val duration get() = end - sleepStart
    val maxDelay get() = ((end - start) / MINUTE).toInt()
    fun valid() = start in 1 until end && end <= MAX_TIMESTAMP && delay in 0..maxDelay && validZone(startZone) && validZone(endZone)

    fun split(from: Long, until: Long, defaultDelay: Int): List<Part> {
        require(from > start && until < end && from < until)
        return listOf(
            copy(end = from, endZone = startZone, delay = minOf(delay, ((from - start) / MINUTE).toInt())),
            create(until, end, defaultDelay, selected).copy(startZone = endZone, endZone = endZone)
        )
    }

    companion object {
        fun create(start: Long, end: Long, default: Int, selected: Boolean = false): Part {
            require(start in 1 until end && end <= MAX_TIMESTAMP)
            return Part(start, end, default.coerceIn(0, ((end - start) / MINUTE).toInt()), selected)
        }
    }
}

@Serializable
data class Entry(val parts: List<Part>, val changed: Long) {
    fun valid() = changed > 0 && parts.isNotEmpty() && parts.all { it.valid() } &&
        parts.zipWithNext().all { (first, second) -> first.end <= second.start }
}

@Serializable
data class Setting(val minutes: Int, val changed: Long)

@Serializable
data class NoSleep(val checked: Boolean, val changed: Long)

private val json = Json { encodeDefaults = true }

@Serializable
data class Diary(
    val schema: Int = 1,
    val spans: List<ScreenSpan> = emptyList(),
    val reviews: Map<String, Entry> = emptyMap(),
    val goals: Map<String, Setting> = emptyMap(),
    val noSleep: Map<String, NoSleep> = emptyMap(),
    val latency: Setting = Setting(10, 0),
    val weekStart: WeekStart = WeekStart(),
    @Serializable(with = ProfileImport::class)
    val profile: SleepProfile = SleepProfile()
) {
    fun goal(day: LocalDate) = goals.filterKeys { it <= day.toString() }
        .maxByOrNull { it.key }?.value?.minutes ?: INITIAL_GOAL

    fun checkValid(): Diary {
        require(schema == 1 && spans.all { it.valid() })
        require(reviews.all { (id, entry) -> id.isNotBlank() && id.length <= 100 && entry.valid() })
        require(weekStart.day in listOf(1, 7) && weekStart.changed in 0 until Long.MAX_VALUE)
        require(profile.valid())
        require(latency.minutes in 0..MAX_MINUTES && latency.changed >= 0)
        require(noSleep.all { (date, mark) -> runCatching { LocalDate.parse(date) }.isSuccess && mark.changed > 0 })
        require(goals.all { (date, setting) ->
            runCatching { LocalDate.parse(date) }.isSuccess &&
                setting.minutes in 1..MAX_MINUTES && setting.changed in 1 until Long.MAX_VALUE
        })
        return this
    }

    fun encode(): String = json.encodeToString(copy(
        reviews = reviews.toSortedMap(), noSleep = noSleep.toSortedMap(), goals = goals.toSortedMap(), spans = spans.ordered()
    ))

    fun addSpans(new: List<ScreenSpan>) = copy(spans = (spans + new).ordered())

    // Resolve even same-millisecond edits identically on either device.
    fun merged(other: Diary): Diary {
        val settingOrder = compareBy<Setting> { it.changed }.thenBy { it.minutes }
        return Diary(
            spans = (spans + other.spans).ordered(),
            reviews = mergeMap(reviews, other.reviews,
                compareBy<Entry> { it.changed }
                    .thenBy { entry -> entry.parts.count { it.startZone != null && it.endZone != null } }
                    .thenBy { json.encodeToString(it.parts) }),
            goals = mergeMap(goals, other.goals, settingOrder),
            noSleep = mergeMap(noSleep, other.noSleep,
                compareBy<NoSleep> { it.changed }.thenBy { it.checked }),
            latency = maxOf(latency, other.latency, settingOrder),
            weekStart = maxOf(weekStart, other.weekStart, compareBy<WeekStart> { it.changed }.thenBy { it.day }),
            profile = maxOf(profile, other.profile,
                compareBy<SleepProfile> { it.changed }.thenBy { json.encodeToString(it) })
        )
    }

    companion object {
        fun decode(raw: String): Diary = json.decodeFromString<Diary>(raw).checkValid()
    }
}

// Endpoint identity stays the same across devices and older backups.
private val orderSpans = compareBy<ScreenSpan> { it.start }.thenBy { it.end }.thenBy { it.active }
    .thenByDescending { it.startZone != null && it.endZone != null && it.startZone != it.endZone }
    .thenByDescending { it.endZone }.thenByDescending { it.startZone }

private fun List<ScreenSpan>.ordered(): List<ScreenSpan> {
    var ordered = true
    for (i in 1 until size) {
        val a = this[i-1]
        val b = this[i]
        if (a.start > b.start || a.start == b.start && (a.end > b.end ||
            a.end == b.end && (a.active || !b.active))) {
            ordered = false
            break
        }
    }
    if (ordered) return this
    return sortedWith(orderSpans).distinctBy { it.id }
}

private fun <T : Any> mergeMap(a: Map<String, T>, b: Map<String, T>, order: Comparator<T>) =
    a.toMutableMap().also { map ->
        b.forEach { (id, value) -> if (map[id]?.let { order.compare(it, value) < 0 } != false) map[id] = value }
    }.toSortedMap()

fun Long.local(zone: ZoneId) = Instant.ofEpochMilli(this).atZone(zone)
fun Long.day(zone: ZoneId): LocalDate = local(zone).toLocalDate()

data class Range(val start: Long, val end: Long) {
    val duration get() = end - start
}

internal class SleepCoverage(ranges: List<Range>) {
    val sleeps = ranges.union()
    val total = sleeps.sumOf { it.duration }
    val overlaps = sleeps.size < ranges.size && ranges.sumOf { it.duration } > total
}

data class Daily(val day: LocalDate, private val intervals: List<Range>, val goal: Long, val recorded: Boolean,
                 val guide: SleepGuide = SleepGuide.ADULT) {
    private val coverage = SleepCoverage(intervals)
    val sleeps get() = coverage.sleeps
    val total get() = coverage.total
    val overlaps get() = coverage.overlaps
    internal val rating = if (recorded) guide.rate(total) else null
}

data class Period(val days: List<Daily>) {
    val count = days.count { it.recorded }
    val total = days.sumOf { it.total }
    val average = if (count == 0) 0L else total / count
    val goal = days.filter { it.recorded }.sumOf { it.goal }
}

fun List<Range>.union(): List<Range> {
    val result = ArrayList<Range>()
    for (range in sortedBy { it.start }) {
        val last = result.lastOrNull()
        if (last == null || last.end <= range.start) result.add(range)
        else result[result.lastIndex] = last.copy(end = maxOf(last.end, range.end))
    }
    return result
}

data class Group(
    val id: String,
    val source: ScreenSpan?,
    val parts: List<Part>,
    val reviewed: Boolean,
    val sourceCount: Int = if (source == null) 0 else 1
) {
    val selected get() = parts.any { it.selected }
    fun visible(index: Int, original: Group?, activity: Boolean, archive: Boolean): Boolean {
        if (archive) return true
        val chosen = parts[index].selected
        val wasChosen = original?.parts?.getOrNull(index)?.selected == true
        if (activity) return source?.active == true && (!reviewed || chosen || wasChosen)
        if (chosen || wasChosen) return true
        return !reviewed && (source == null || source.suggested)
    }
}

// Keep the source bounds in the existing review key. Editing the sleep times or
// splitting a saved suggestion must not release the underlying screen events.
private data class Source(val span: ScreenSpan, val count: Int = 1) {
    val id get() = if (count == 1) span.id else "joined_${span.start}_${span.end}_$count"
}

private fun joinedSource(id: String): Source? {
    if (!id.startsWith("joined_")) return null
    val fields = id.split('_')
    if (fields.size != 4) return null
    val start = fields[1].toLongOrNull() ?: return null
    val end = fields[2].toLongOrNull() ?: return null
    val count = fields[3].toIntOrNull() ?: return null
    val span = ScreenSpan(start, end, false)
    if (!span.valid() || count < 2 || end - start < count * IDLE_THRESHOLD) return null
    return Source(span, count)
}

// Called on sorted, disjoint half-open ranges produced by union().
private fun List<Range>.overlap(start: Long, end: Long): Range? =
    getOrNull(binarySearch { range ->
        when {
            range.end <= start -> -1
            range.start >= end -> 1
            else -> 0
        }
    })

private fun Diary.freshSources(now: Long): List<Source> {
    val joined = reviews.keys.mapNotNull { joinedSource(it)?.span?.let { s -> Range(s.start, s.end) } }.union()
    val reserved = (joined + reviews.values.map { Range(it.parts.first().start, it.parts.last().end) }).union()
    val raw = spans.filter { it.end <= now }.ordered()
    val result = mutableListOf<Source>()
    var tail = -1
    var latestEnd = 0L
    for ((index, span) in raw.withIndex()) {
        // Other devices can contribute overlapping timelines. Only join when
        // neither side overlaps any raw event, including events on another phone.
        val overlaps = latestEnd > span.start || (raw.getOrNull(index + 1)?.start ?: Long.MAX_VALUE) < span.end
        latestEnd = maxOf(latestEnd, span.end)
        if (span.id in reviews) {
            tail = -1
            continue
        }
        if (span.active) {
            result.add(Source(span))
            continue
        }
        if (span.end - span.start < IDLE_THRESHOLD) {
            // A brief off/on flicker inside the gap is still editable in the
            // archive. Measure the *whole* gap from the previous long pause.
            result.add(Source(span))
            if (overlaps) tail = -1
            continue
        }
        val owner = joined.overlap(span.start, span.end)
        if (owner != null && owner.start <= span.start && span.end <= owner.end) {
            tail = -1
            continue
        }
        val eligible = !overlaps && reserved.overlap(span.start, span.end) == null
        val previous = result.getOrNull(tail)
        if (eligible && previous != null && span.start - previous.span.end in 0L until JOIN_GAP_LIMIT &&
            reserved.overlap(previous.span.end, span.start) == null
        ) {
            result[tail] = Source(previous.span.copy(end = span.end, endZone = span.endZone), previous.count + 1)
        } else {
            result.add(Source(span))
            tail = if (eligible) result.lastIndex else -1
        }
    }
    return result
}

// A split night belongs to its final wake date. An evening session that ended
// before midnight also joins the night if there is an early morning continuation.
class Journal(val diary: Diary, val zone: ZoneId, val now: Long = System.currentTimeMillis()) {
    private val ageGuide = diary.profile.sleepGuide
    val guide = ageGuide ?: SleepGuide.ADULT
    val defaultGuide = ageGuide == null

    // Keep the original data for sync. A split entry is one edit, so never
    // expose only a prefix that could overwrite the rest when saved.
    private val completed = diary.reviews.filterValues { it.parts.last().end <= now }
    private val today = now.day(zone)
    // Health Connect may give a UTC offset while a phone supplies a city.
    private fun nightKey(day: LocalDate, local: ZoneId) = day to day.atStartOfDay(local).offset
    private val early = completed.values.flatMap { it.parts }.filter { it.selected }.mapNotNull {
        val wakeZone = it.endZone.orZone(zone)
        val start = it.start.local(it.startZone.orZone(wakeZone))
        val end = it.end.day(wakeZone)
        when {
            end > start.toLocalDate() -> nightKey(end, wakeZone)
            start.hour < 8 && end == start.toLocalDate() -> nightKey(end, wakeZone)
            else -> null
        }
    }.toSet()

    fun date(end: Long, zoneAtEnd: ZoneId = zone): LocalDate {
        val time = end.local(zoneAtEnd)
        val day = time.toLocalDate()
        return if (time.hour >= 20 && nightKey(day.plusDays(1), zoneAtEnd) in early) day.plusDays(1) else day
    }

    private fun Entry.wakeDate(): LocalDate {
        val last = parts.lastOrNull { it.selected } ?: parts.last()
        val local = last.endZone.orZone(zone)
        return if (inTransit(zone)) last.end.day(local) else date(last.end, local)
    }

    // A union may take its first and last boundaries from different entries.
    private val savedParts by lazy { completed.values.flatMap { it.parts }.filter { it.selected } }
    private val starts by lazy { savedParts.associateBy { it.sleepStart } }
    private val ends by lazy { savedParts.associateBy { it.end } }
    internal fun onsetZone(range: Range) = starts[range.start]?.startZone.orZone(zone)
    internal fun wakeZone(range: Range) = ends[range.end]?.endZone.orZone(zone)
    internal fun localZone(day: LocalDate): ZoneId =
        totals[day]?.maxByOrNull { it.end }?.let(::wakeZone) ?: zone

    // Find the final wake-up for each connected set before assigning dates.
    // An earlier, overlapping manual entry must remain editable with the rest
    // of its night even when its own end falls on the preceding date.
    private val intervals = completed.values.flatMap { entry ->
        val day = entry.wakeDate()
        entry.parts.filter { it.selected }.map { Range(it.sleepStart, it.end) to day }
    }
    private val connected = intervals.map { it.first }.filter { it.duration > 0 }.union()
    private val wakeDays = intervals.groupBy { it.first.end }.mapValues { (_, items) -> items.maxOf { it.second } }

    private fun wakeDay(range: Range): LocalDate {
        val last = if (range.duration > 0) connected.overlap(range.start, range.end)?.end else null
        return wakeDays.getValue(last ?: range.end)
    }

    private val entries by lazy {
        completed.entries.groupBy { (_, entry) ->
            val selected = entry.parts.lastOrNull { it.selected }
            if (selected == null) entry.wakeDate()
            else wakeDay(Range(selected.sleepStart, selected.end))
        }
    }
    // Match the date shown by history after merging overlapping and overnight entries.
    internal fun savedWakeDay(ids: Set<String>): LocalDate? =
        entries.flatMap { (date, items) ->
            items.mapNotNull { (id, entry) ->
                if (id !in ids) null else entry.parts.lastOrNull { it.selected && it.duration > 0 }
                    ?.let { date to it.end }
            }
        }.maxByOrNull { it.second }?.first

    internal val confirmedSleep get() = connected
    internal fun confirmedEntries(day: LocalDate) = entries[day].orEmpty().map { it.value }

    private val sources by lazy { diary.spans.associateBy { it.id } }
    private val byDay by lazy { diary.freshSources(now).groupBy {
        val span = it.span
        val wakeZone = span.endZone.orZone(zone)
        if (span.startZone != null && span.startZone != span.endZone) span.end.day(wakeZone)
        else date(span.end, wakeZone)
    } }

    fun groups(day: LocalDate): List<Group> {
        val reviewed = entries[day].orEmpty().map { (id, entry) ->
            val joined = joinedSource(id)
            if (joined == null) Group(id, sources[id], entry.parts, true)
            else Group(id, joined.span, entry.parts, true, joined.count)
        }
        val fresh = byDay[day].orEmpty().map { source ->
            val span = source.span
            val part = Part.create(span.start, span.end, diary.latency.minutes)
                .copy(startZone = span.startZone, endZone = span.endZone)
            Group(source.id, span, listOf(part), false, source.count)
        }
        return (reviewed + fresh).sortedBy { it.parts.first().start }
    }

    private val totals by lazy {
        intervals.groupBy({ wakeDay(it.first) }, { it.first })
    }

    fun recordedDays(): Set<LocalDate> =
        totals.keys + diary.noSleep.filterValues { it.checked }.keys.map(LocalDate::parse).filter { it <= today }

    fun daily(day: LocalDate): Daily {
        val ranges = totals[day].orEmpty()
        val marked = day <= today && diary.noSleep[day.toString()]?.checked == true
        return Daily(day, ranges, diary.goal(day) * MINUTE, ranges.isNotEmpty() || marked, guide)
    }

    fun period(start: LocalDate, end: LocalDate): Period {
        val days = generateSequence(start) { it.plusDays(1) }.takeWhile { it <= end }
        return Period(days.map { daily(it) }.toList())
    }
}

class EditingConflict : IllegalStateException()

/** Archive only the suggestions for the day that was actually shown.
 * Refuse stale drafts instead of overwriting simultaneous remote edits. */
fun Diary.saveBatch(original: List<Group>, edited: List<Group>, now: Long, zone: ZoneId = ZoneId.systemDefault()): Diary {
    val before = original.associateBy { it.id }
    val available by lazy { freshSources(now).mapTo(HashSet()) { it.id } }
    val updates = reviews.toMutableMap()
    edited.forEach { group ->
        val previous = before[group.id]
        val modified = previous?.parts != group.parts
        if (modified || (group.source?.suggested == true && !group.reviewed)) {
            require(group.parts.all { it.end <= now })
            // A later import or another device may have changed the chain or
            // already reviewed one of its members while the editor was open.
            if (!group.reviewed && group.source != null && group.id !in available) throw EditingConflict()
            val current = reviews[group.id]
            if (current?.parts != previous?.takeIf { it.reviewed }?.parts) throw EditingConflict()
            val anchored = group.parts.mapIndexed { index, part ->
                val old = current?.parts?.getOrNull(index)
                part.copy(startZone = part.startZone ?: old?.startZone ?: zone.id,
                    endZone = part.endZone ?: old?.endZone ?: zone.id)
            }
            updates[group.id] = Entry(anchored, maxOf(now, (current?.changed ?: 0) + 1)).also {
                require(it.valid())
            }
        }
    }
    val result = copy(reviews = updates)
    if (noSleep.none { it.value.checked }) return result
    val journal = Journal(result, zone, now)
    return result.copy(noSleep = noSleep.mapValues { (date, mark) ->
        if (mark.checked && journal.daily(LocalDate.parse(date)).sleeps.isNotEmpty())
            NoSleep(false, maxOf(now, mark.changed + 1)) else mark
    })
}

fun Diary.markNoSleep(day: LocalDate, zone: ZoneId, checked: Boolean, now: Long,
                      watch: List<Range> = emptyList(), pendingIds: Set<String>? = null): Diary {
    val journal = Journal(this, zone, now)
    require(!checked || journal.daily(day).sleeps.isEmpty())
    val key = day.toString()
    val stamp = maxOf(now, (noSleep[key]?.changed ?: 0L) + 1)
    val archived = if (checked) {
        // Use the same wake date and visible pauses as the editor. A synced
        // continuation can move yesterday's evening to a different draft.
        val draft = journal.sleepDraft(day, watch)
        if (pendingIds != null && draft.pendingIds != pendingIds) throw EditingConflict()
        saveBatch(draft.original, draft.original, now, zone)
    } else this
    return archived.copy(noSleep = archived.noSleep + (key to NoSleep(checked, stamp)))
}
