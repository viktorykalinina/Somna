package app.somna.watch

import androidx.annotation.StringRes
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import app.somna.R
import app.somna.data.Journal
import app.somna.i18n.UiText
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Base64
import java.util.TreeMap

data class WatchSpan(val start: Long, val end: Long)

data class WatchSession(
    val start: Long,
    val end: Long,
    val asleep: List<WatchSpan>,
    val source: String,
    val id: String,
    val label: UiText? = null,
    val stages: List<Stage> = emptyList(),
    val startZoneOffset: ZoneOffset? = null,
    val endZoneOffset: ZoneOffset? = null,
) {
    // Health Connect supplies offsets for session boundaries, not each stage.
    // Use one available offset throughout if its counterpart is missing.
    internal val onsetOffset get() = startZoneOffset ?: endZoneOffset
    internal val wakeOffset get() = endZoneOffset ?: startZoneOffset

    internal fun wakeDate(journal: Journal): LocalDate {
        val wake = asleep.last().end
        val zone = wakeOffset ?: journal.zone
        return if (onsetOffset != wakeOffset) Instant.ofEpochMilli(wake).atZone(zone).toLocalDate()
        else journal.date(wake, zone)
    }
}

data class WatchSteps(val start: Long, val end: Long, val count: Long, val source: String)

// Use the same last sleep stage and diary day as the editor. Archived
// suggestions are already reviewed and must not prompt for another import.
internal fun newestSuggestion(
    sessions: List<WatchSession>, journal: Journal, today: LocalDate,
): LocalDate? = sessions.asSequence()
    .filter { "watch-" + it.id !in journal.diary.reviews }
    .filter { it.asleep.isNotEmpty() }
    .map { it.wakeDate(journal) }
    .filter { it <= today }
    .maxOrNull()

internal enum class Origin(@param:StringRes val title: Int) {
    WATCH(R.string.health_device_watch), BAND(R.string.health_device_band), UNKNOWN(R.string.health_device_unknown);

    val label get() = name
}

internal fun origin(device: Int?, method: Int): Origin? {
    if (method == Metadata.RECORDING_METHOD_MANUAL_ENTRY) return null
    return when (device) {
        Device.TYPE_WATCH -> Origin.WATCH
        Device.TYPE_FITNESS_BAND -> Origin.BAND
        Device.TYPE_UNKNOWN, null -> Origin.UNKNOWN
        else -> null
    }
}

internal fun sessionId(provider: String, clientId: String?, recordId: String, start: Long): String {
    val key = when {
        !clientId.isNullOrBlank() -> "client:$clientId"
        recordId.isNotBlank() -> "record:$recordId"
        else -> "start:$start"
    }
    val bytes = MessageDigest.getInstance("SHA-256").digest("$provider/$key".toByteArray())
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes.copyOf(12))
}

data class Stage(val start: Long, val end: Long, val type: Int)

internal fun sleepSpans(start: Long, end: Long, stages: List<Stage>): List<WatchSpan> {
    if (end <= start) return emptyList()
    if (stages.isEmpty()) return listOf(WatchSpan(start, end))
    val result = mutableListOf<WatchSpan>()
    // Health Connect stages are non-overlapping. Gaps and unknown stages never count as sleep.
    for (stage in stages.sortedBy { it.start }) {
        when (stage.type) {
            SleepSessionRecord.STAGE_TYPE_SLEEPING, SleepSessionRecord.STAGE_TYPE_LIGHT,
            SleepSessionRecord.STAGE_TYPE_DEEP, SleepSessionRecord.STAGE_TYPE_REM -> Unit
            else -> continue
        }
        val from = maxOf(stage.start, start)
        val until = minOf(stage.end, end)
        if (from >= until) continue
        val previous = result.lastOrNull()
        if (previous != null && previous.end >= from) {
            result[result.lastIndex] = previous.copy(end = maxOf(previous.end, until))
        } else result += WatchSpan(from, until)
    }
    return result
}

internal data class Sample<T>(val value: T, val origin: Origin, val modified: Long)

// Different providers may report the same night or the same walk. Never sum
// overlapping raw counts from multiple sources or invent fractional steps.
private fun <T> select(
    data: List<Sample<T>>,
    start: (T) -> Long,
    end: (T) -> Long,
): List<T> {
    val selected = TreeMap<Long, T>()
    for (item in data.sortedWith(compareBy<Sample<T>> { it.origin }.thenByDescending { it.modified })) {
        val value = item.value
        val from = start(value)
        val until = end(value)
        if (from >= until || (selected.floorEntry(from)?.value?.let(end) ?: Long.MIN_VALUE) > from ||
            (selected.ceilingKey(from) ?: Long.MAX_VALUE) < until
        ) continue
        selected[from] = value
    }
    return selected.values.toList()
}

internal fun selectSessions(data: List<Sample<WatchSession>>): List<WatchSession> = select(
    data.sortedByDescending { it.modified }.distinctBy { it.value.id }.filter { it.value.asleep.isNotEmpty() },
    WatchSession::start, WatchSession::end,
)

internal fun selectSteps(data: List<Sample<WatchSteps>>): List<WatchSteps> = select(
    data.filter { it.origin != Origin.UNKNOWN && it.value.count > 0 },
    WatchSteps::start, WatchSteps::end,
)
