package app.somna.sound

import java.time.Instant
import java.time.ZoneId
import kotlin.math.sqrt

internal const val SAMPLE_RATE = 16_000
internal const val FRAME_SIZE = SAMPLE_RATE / 10
private const val MAX_FRAMES = 150

internal data class Snippet(
    val start: Long, val pcm: ShortArray, val activeMs: Long, val hint: SoundHint,
    val startOffset: Int = ZoneId.systemDefault().rules.getOffset(Instant.ofEpochMilli(start)).totalSeconds
) {
    val durationMs = pcm.size * 1000L / SAMPLE_RATE
}

// One 100 ms frame at a time. A changing noise floor suppresses steady room
// sounds. Rhythm is a listening cue, never a diagnosis or an identity label.
internal class SoundDetector(private val emit: (Snippet) -> Unit) {
    private val audio = ShortArray(MAX_FRAMES * FRAME_SIZE)
    private var floor = 65.0
    private var count = 0
    private var lastSound = 0
    private var active = 0
    private var start = 0L
    private var startOffset = 0
    private val pulses = mutableListOf<Int>()

    fun frame(samples: ShortArray, time: Long) {
        require(samples.size == FRAME_SIZE)
        var power = 0L
        for (sample in samples) power += sample * sample
        val rms = sqrt(power.toDouble() / samples.size)
        val audible = rms >= maxOf(180.0, floor * 2.6)
        floor += (rms - floor) * if (audible) .006 else .05
        if (count == 0) {
            if (!audible) return
            start = time
            // A zone change may arrive before this clip reaches the asynchronous writer.
            startOffset = ZoneId.systemDefault().rules.getOffset(Instant.ofEpochMilli(time)).totalSeconds
        }
        if (audible) {
            if (count == 0 || count - lastSound >= 3) pulses.add(count)
            lastSound = count + 1
            active++
        }
        samples.copyInto(audio, count * FRAME_SIZE)
        count++
        if (count == MAX_FRAMES || count - lastSound >= 35) finish()
    }

    fun finish() {
        try {
            if (active >= 2) {
                val gaps = pulses.zipWithNext { a, b -> b - a }
                val rhythm = gaps.size >= 2 && gaps.all { it in 12..60 } &&
                    gaps.max() <= gaps.min() * 1.45
                val hint = when {
                    rhythm -> SoundHint.RHYTHM
                    lastSound <= 8 -> SoundHint.BURST
                    pulses.size >= 2 -> SoundHint.VARIABLE
                    active >= 35 -> SoundHint.STEADY
                    else -> SoundHint.SOUND
                }
                emit(Snippet(start, audio.copyOf(lastSound * FRAME_SIZE), active * 100L, hint, startOffset))
            }
        } finally {
            audio.fill(0, 0, count * FRAME_SIZE)
            count = 0
            lastSound = 0
            active = 0
            pulses.clear()
        }
    }
}
