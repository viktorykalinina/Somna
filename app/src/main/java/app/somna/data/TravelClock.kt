package app.somna.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.somna.security.privatePreferences
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// Do not keep a continuous location log. Only zone changes are needed for the
// system usage importer (up to 10 days), including one preceding baseline.
@Serializable internal data class ZonePoint(val time: Long, val name: String)

@Serializable internal data class ZoneTimeline(val points: List<ZonePoint> = emptyList()) {
    fun observe(time: Long, zone: ZoneId): ZoneTimeline {
        val last = points.lastOrNull()
        val cutoff = time - 11 * 24 * HOUR
        if (last != null && last.time <= time && last.name == zone.id &&
            (points.size == 1 || points[1].time > cutoff)) return this
        val prior = points.filter { it.time < time }
        val first = prior.indexOfLast { it.time <= cutoff }.coerceAtLeast(0)
        val recent = prior.drop(first)
        val changes = if (recent.lastOrNull()?.name == zone.id) recent else recent + ZonePoint(time, zone.id)
        return ZoneTimeline(changes.takeLast(256))
    }

    fun zoneAt(time: Long): String = points.lastOrNull { it.time <= time }?.name
        ?: points.firstOrNull()?.name ?: ZoneId.systemDefault().id

    fun annotate(span: ScreenSpan) = span.copy(startZone = zoneAt(span.start), endZone = zoneAt(span.end))
    fun annotate(part: Part) = part.copy(startZone = zoneAt(part.start), endZone = zoneAt(part.end))
}

internal object TravelClock {
    @Volatile var current = ZoneTimeline()
        private set

    @Synchronized fun observe(context: Context): ZoneTimeline {
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        val prefs = privatePreferences(context, "screen_tracking")
        val previous = current.takeIf { it.points.isNotEmpty() }
            ?: prefs.getString("zoneTimeline", null)?.let { Json.decodeFromString<ZoneTimeline>(it) }
            ?: ZoneTimeline()
        val next = previous.observe(now, zone)
        if (previous != next) prefs.edit().putString("zoneTimeline", Json.encodeToString(next)).commit()
        current = next
        return next
    }
}

class ZoneChangeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_TIMEZONE_CHANGED) return
        val pending = goAsync()
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try { runCatching { TravelClock.observe(app) } } finally { pending.finish() }
        }
    }
}

private val namedZones by lazy { ZoneId.getAvailableZoneIds() }
internal fun validZone(name: String?): Boolean = name == null || name in namedZones ||
    name.length in 1..80 && runCatching { ZoneId.of(name) }.isSuccess

internal fun String?.orZone(fallback: ZoneId): ZoneId =
    if (this == null || this == fallback.id) fallback else ZoneId.of(this)

internal fun Part.inTransit(zone: ZoneId): Boolean =
    startZone != endZone && startZone.orZone(zone).rules != endZone.orZone(zone).rules

// A change of zone can happen in a gap between two selected fragments.
internal fun Entry.inTransit(zone: ZoneId): Boolean {
    val selected = parts.any { it.selected }
    var previous: String? = null
    for (part in parts) {
        if (selected && !part.selected) continue
        if (part.inTransit(zone)) return true
        if (previous != null && previous != part.startZone &&
            previous.orZone(zone).rules != part.startZone.orZone(zone).rules) return true
        previous = part.endZone ?: zone.id
    }
    return false
}

internal fun Part.anchored(zone: ZoneId): Part {
    if (startZone != null && endZone != null) return this
    return copy(startZone = startZone ?: zone.id, endZone = endZone ?: zone.id)
}

internal fun Diary.anchorLegacy(zone: ZoneId): Diary {
    val missing = reviews.values.any { entry -> entry.parts.any { it.startZone == null || it.endZone == null } }
    val raw = spans.any { it.startZone == null || it.endZone == null }
    if (!missing && !raw) return this
    return copy(
        reviews = if (!missing) reviews else reviews.mapValues { (_, entry) ->
            entry.copy(parts = entry.parts.map { it.anchored(zone) })
        },
        spans = if (!raw) spans else spans.map {
            it.copy(startZone = it.startZone ?: zone.id, endZone = it.endZone ?: zone.id)
        }
    )
}
