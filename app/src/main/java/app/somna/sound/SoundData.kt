package app.somna.sound

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.serialization.Serializable

internal const val SOUND_RETENTION_MS = 30L * 24 * 60 * 60 * 1_000

internal enum class SoundKind { UNREVIEWED, SNORE, SPEECH, COUGH, NOISE }
internal enum class SoundHint { SOUND, RHYTHM, BURST, VARIABLE, STEADY }
internal enum class SoundFilter { ALL, SAVED, SNORING, UNREVIEWED }

@Serializable
internal data class SoundClip(
    val id: String,
    val start: Long,
    val durationMs: Long,
    val activeMs: Long,
    val kind: SoundKind = SoundKind.UNREVIEWED,
    val hint: SoundHint = SoundHint.SOUND,
    val session: Long = start,
    val sessionEnd: Long = 0,
    val keepForever: Boolean = false,
    // Seconds east of UTC at the two instants. No location is stored.
    val startOffset: Int? = null,
    val endOffset: Int? = null
) {
    // Based on elapsed time from the clip, independent of the wake date and zone.
    fun pastRetention(now: Long) = start <= now - SOUND_RETENTION_MS

    fun recordedZone(fallback: ZoneId): ZoneId = startOffset?.let(ZoneOffset::ofTotalSeconds) ?: fallback

    private val wakeInstant get() = Instant.ofEpochMilli(maxOf(sessionEnd, start + durationMs))

    fun date(zone: ZoneId): LocalDate =
        wakeInstant.atZone(endOffset?.let(ZoneOffset::ofTotalSeconds) ?: zone).toLocalDate()

    fun withOffsets(zone: ZoneId) = if (startOffset != null && endOffset != null) this else copy(
        startOffset = startOffset ?: zone.rules.getOffset(Instant.ofEpochMilli(start)).totalSeconds,
        endOffset = endOffset ?: zone.rules.getOffset(wakeInstant).totalSeconds
    )
}

@Serializable
internal data class SoundCatalog(val clips: List<SoundClip> = emptyList()) {
    fun recent(now: Long) = copy(clips = clips.filter { it.keepForever || !it.pastRetention(now) }
        .sortedByDescending { it.start })

    fun keep(id: String, keepForever: Boolean): SoundCatalog {
        require(clips.any { it.id == id })
        return copy(clips = clips.map { if (it.id == id) it.copy(keepForever = keepForever) else it })
    }

    fun withOffsets(zone: ZoneId): SoundCatalog {
        if (clips.none { it.startOffset == null || it.endOffset == null }) return this
        return copy(clips = clips.map { it.withOffsets(zone) })
    }

    fun ended(session: Long, time: Long, zone: ZoneId): SoundCatalog {
        val offset = zone.rules.getOffset(Instant.ofEpochMilli(time)).totalSeconds
        return copy(clips = clips.map {
            if (it.session == session) it.copy(sessionEnd = time, endOffset = offset) else it
        })
    }

    fun snoringMs(day: LocalDate, zone: ZoneId, days: Int = 1): Long {
        val from = day.minusDays(days - 1L)
        return clips.sumOf { if (it.kind == SoundKind.SNORE && it.date(zone) in from..day) it.activeMs else 0L }
    }

    fun visible(filter: SoundFilter) = when (filter) {
        SoundFilter.ALL -> clips
        SoundFilter.SAVED -> clips.filter { it.keepForever }
        SoundFilter.SNORING -> clips.filter { it.kind == SoundKind.SNORE }
        SoundFilter.UNREVIEWED -> clips.filter { it.kind == SoundKind.UNREVIEWED }
    }

    fun review(id: String, kind: SoundKind): SoundCatalog {
        require(clips.any { it.id == id })
        return copy(clips = clips.map { if (it.id == id) it.copy(kind = kind) else it })
    }
}
