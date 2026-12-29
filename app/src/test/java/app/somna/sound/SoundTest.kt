package app.somna.sound

import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class SoundTest {
    private val zone = ZoneOffset.UTC
    private val day = LocalDate.of(2026, 12, 27)
    private val now = day.atStartOfDay(zone).toInstant().toEpochMilli()
    private fun clip(id: String, time: Long = now) =
        SoundClip(id, time, 1_000, 600, session = now - 12_000)
    private fun slice(vararg runs: Int): List<Snippet> {
        val saved = mutableListOf<Snippet>()
        val sampler = SoundDetector { saved.add(it) }
        var time = now
        for (length in runs) repeat(kotlin.math.abs(length)) {
            sampler.frame(ShortArray(1600) { if (length < 0) 0 else if (it % 100 < 50) 5_000 else -5_000 }, time)
            time += 100
        }
        sampler.finish()
        sampler.finish()
        return saved
    }

    @Test fun silenceAndOneFrameTransientAreNeverSaved() {
        assertTrue(slice(-110, 1, -100).isEmpty())
    }

    @Test fun trimSilenceKeepPausesSeparateAudibleDurationAndOfferOnlyAHint() {
        val item = slice(-10, 6, -14, 6, -14, 6, -50).single()
        assertEquals(now + 1_000, item.start)
        assertEquals(4_600L, item.durationMs)
        assertEquals(1_800L, item.activeMs)
        assertEquals(73_600, item.pcm.size)
        assertEquals(SoundHint.RHYTHM, item.hint)
        assertTrue(item.pcm.first() != 0.toShort() && item.pcm.last() != 0.toShort())
    }

    @Test fun longPausesSplitEventsAndLongEventsCannotCreateAnOverlongClip() {
        val samples = slice(4, -60, 5, -40, 400)
        assertEquals(400L, samples.first().durationMs)
        assertEquals(now + 6_400L, samples[1].start)
        assertTrue(samples.all { it.durationMs in 200..15_000 && it.activeMs <= it.durationMs })
    }

    @Test fun onlyMarkedSnoringContributesAndChangesFollowTheLabel() {
        val a = clip("a").copy(kind = SoundKind.SNORE)
        val b = clip("b").copy(kind = SoundKind.SNORE, activeMs = 300)
        val c = clip("c").copy(kind = SoundKind.COUGH)
        val d = clip("d").copy(kind = SoundKind.SPEECH)
        val pending = clip("e").copy(hint = SoundHint.RHYTHM)
        val catalog = SoundCatalog(listOf(a, b, c, d, pending))
        assertEquals(900L, catalog.snoringMs(day, zone))
        assertEquals(listOf(a, b), catalog.visible(SoundFilter.SNORING))
        assertEquals(listOf(pending), catalog.visible(SoundFilter.UNREVIEWED))
        assertEquals(catalog.clips, catalog.visible(SoundFilter.ALL))
        val edited = catalog.review("a", SoundKind.NOISE).review("e", SoundKind.SNORE)
        assertEquals(listOf(b, pending.copy(kind = SoundKind.SNORE)), edited.visible(SoundFilter.SNORING))
        assertTrue(edited.visible(SoundFilter.UNREVIEWED).isEmpty())
        assertEquals(300L, edited.review("e", SoundKind.UNREVIEWED).snoringMs(day, zone))
        assertThrows(IllegalArgumentException::class.java) { edited.review("missing", SoundKind.SNORE) }
    }

    @Test fun weeklySnoringIncludesSixPreviousDaysAndExcludesFutureClips() {
        fun event(n: Int) = clip("day$n", now + n * 86_400_000L).copy(kind = SoundKind.SNORE)
        val catalog = SoundCatalog(listOf(event(-7), event(-6), event(-1), event(0), event(1)))
        assertEquals(600L, catalog.snoringMs(day, zone))
        assertEquals(1_800L, catalog.snoringMs(day, zone, 7))
        assertEquals(0L, catalog.snoringMs(day.minusDays(8), zone, 7))
    }

    @Test fun sessionCrossingMidnightUsesWakeDateAndWeeklySummaryExcludesOlderStoredSessions() {
        val before = clip("a", now - 10_000).copy(kind = SoundKind.SNORE)
        val prior = clip("b", now - 7 * 86_400_000L).copy(kind = SoundKind.SNORE, session = now - 7 * 86_400_000L)
        val after = clip("c", now + 3_000).copy(kind = SoundKind.SNORE)
        val ended = SoundCatalog(clips = listOf(before, prior, after)).ended(before.session, now + 12_000, zone)
        assertEquals(1_200L, ended.snoringMs(day, zone))
        assertEquals(0L, ended.snoringMs(day.minusDays(1), zone))
        assertEquals(1_200L, ended.snoringMs(day, zone, days = 7))
        assertEquals(setOf("a", "b", "c"), ended.recent(now + 12_000).clips.map { it.id }.toSet())
    }

    @Test fun oldIndexDefaultsToTemporaryAndExpiresAtThirtyFullDaysFromStart() {
        val legacy = """{"clips":[{"id":"a","start":$now,"durationMs":1000,"activeMs":600,"kind":"SNORE"}]}"""
        val data = Json.decodeFromString<SoundCatalog>(legacy).ended(now, now + 20_000L, zone)
        val item = data.clips.single()
        assertFalse(item.keepForever)
        val deadline = now + 30L * 24 * 60 * 60 * 1_000
        assertFalse(item.pastRetention(deadline - 1))
        assertTrue(item.pastRetention(deadline))
        assertEquals(data, data.recent(deadline - 1))
        assertTrue(data.recent(deadline).clips.isEmpty())
        assertEquals(item.copy(keepForever = true), data.keep("a", true).recent(deadline + 1).clips.single())
        assertThrows(IllegalArgumentException::class.java) { data.keep("missing", true) }
    }

    @Test fun savedFilterShowsOnlyPinnedClipsAcrossDatesRegardlessOfCategory() {
        val recent = clip("r").copy(kind = SoundKind.SNORE, keepForever = true)
        val old = clip("o", now - 2 * SOUND_RETENTION_MS).copy(keepForever = true)
        val temporary = clip("t").copy(kind = SoundKind.SNORE)
        val catalog = SoundCatalog(clips = listOf(recent, old, temporary))
        assertEquals(listOf(recent, old), catalog.visible(SoundFilter.SAVED))
    }

    @Test fun allAudioInsideTheRetentionPeriodSurvivesEvenBeyondTheOldCountLimit() {
        val clips = (0..185).map { clip("clip$it", now - it * 1000) }
        val kept = SoundCatalog(clips = clips.reversed()).recent(now).clips
        assertEquals(clips, kept)
        assertEquals("clip0", kept.first().id)
        assertEquals("clip185", kept.last().id)
    }

    @Test fun audioKeepsLocalRecordingTimeAndTheSessionEndDateAfterTravel() {
        val offset = ZoneOffset.ofHoursMinutes(5, 30)
        val arrival = ZoneOffset.ofHours(-8)
        val item = clip("travel").copy(kind = SoundKind.SNORE,
            startOffset = offset.totalSeconds, endOffset = offset.totalSeconds)
        val finished = SoundCatalog(clips = listOf(item)).ended(item.session, now + 3_600_000L, arrival)
        val reopened = finished.clips.single()
        assertEquals(offset, reopened.recordedZone(zone))
        assertEquals(day.minusDays(1), reopened.date(ZoneOffset.ofHours(12)))
        assertEquals(600L, finished.snoringMs(day.minusDays(1), zone))
        assertEquals(0L, finished.snoringMs(day, zone))
        assertFalse(reopened.pastRetention(now + SOUND_RETENTION_MS - 1))
        assertTrue(reopened.pastRetention(now + SOUND_RETENTION_MS))
    }

    @Test fun firstReadResolvesEarlierAudioUsingTheZoneRulesAtEachBoundaryOnlyOnce() {
        val zoneAtRead = java.time.ZoneId.of("America/New_York")
        val first = java.time.Instant.parse("2026-11-01T05:15:00Z").toEpochMilli()
        val legacy = clip("legacy", first).copy(sessionEnd = first + 3_600_000L)
        val upgraded = SoundCatalog(clips = listOf(legacy)).withOffsets(zoneAtRead)
        val resolved = upgraded.clips.single()
        assertEquals(-4 * 3600, resolved.startOffset)
        assertEquals(-5 * 3600, resolved.endOffset)
        assertSame(upgraded, upgraded.withOffsets(ZoneOffset.UTC))
    }
}
