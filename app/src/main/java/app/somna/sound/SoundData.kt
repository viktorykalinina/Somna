package app.somna.sound

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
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
    val keepForever: Boolean = false
) {
    // Based on elapsed time from the clip, independent of the wake date and zone.
    fun pastRetention(now: Long) = start <= now - SOUND_RETENTION_MS

    fun date(zone: ZoneId): LocalDate =
        Instant.ofEpochMilli(maxOf(sessionEnd, start + durationMs)).atZone(zone).toLocalDate()
}

@Serializable
internal data class SoundCatalog(val clips: List<SoundClip> = emptyList()) {
    fun recent(now: Long) = copy(clips = clips.filter { it.keepForever || !it.pastRetention(now) }
        .sortedByDescending { it.start })

    fun keep(id: String, keepForever: Boolean): SoundCatalog {
        require(clips.any { it.id == id })
        return copy(clips = clips.map { if (it.id == id) it.copy(keepForever = keepForever) else it })
    }

    fun ended(session: Long, time: Long) = copy(clips = clips.map {
        if (it.session == session) it.copy(sessionEnd = time) else it
    })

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
