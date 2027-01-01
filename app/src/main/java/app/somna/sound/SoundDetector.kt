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

// Five 20 ms measurements avoid mistaking a tap or a DC offset for a loud
// 100 ms frame. No FFT or allocation per frame. Levels are PCM, not dB SPL.
private class FrameGate {
    private var floor = 90.0
    var level = 0.0
        private set

    fun learnSteadyLevel() {
        floor = maxOf(floor, level * .5)
    }

    fun audible(samples: ShortArray): Boolean {
        val limit = maxOf(460.0, floor * 3.0)
        var sections = 0
        var energy = 0.0
        var difference = 0.0
        var crossings = 0
        var previousRise = -1
        var shortest = FRAME_SIZE
        var longest = 0
        var previous = samples[0].toInt()
        val size = FRAME_SIZE / 5
        for (part in 0..4) {
            var sum = 0L
            var power = 0L
            for (i in part * size until (part + 1) * size) {
                val x = samples[i].toInt()
                sum += x
                power += x * x
                val delta = x - previous
                difference += delta.toDouble() * delta
                if (x >= 0 && previous < 0) {
                    crossings++
                    if (previousRise >= 0) {
                        shortest = minOf(shortest, i - previousRise)
                        longest = maxOf(longest, i - previousRise)
                    }
                    previousRise = i
                }
                previous = x
            }
            val ac = (power - sum.toDouble() * sum / size).coerceAtLeast(0.0)
            if (ac >= limit * limit * size) sections++
            energy += ac
        }
        level = sqrt(energy / FRAME_SIZE)
        // Prefer low/mid-band bursts. Reject hiss, very low rumble and high
        // pitched chimes even when the OS does not identify their playback.
        val regularTone = crossings >= 30 && longest - shortest <= 2
        val signal = sections >= 3 && level >= limit && crossings in 7..64 &&
            !regularTone && difference < energy * .65
        // Let sustained background raise the floor, without allowing a single
        // loud impulse to hide softer sounds for the remainder of the session.
        val bounded = level.coerceAtMost(maxOf(1200.0, floor * 6))
        floor += (bounded - floor) * if (signal) .003 else .06
        return signal
    }
}

// Only consecutive audible frames can start an event. Gaps between confirmed
// bursts still retain their original timing for the rhythm hint.
internal class SoundDetector(private val emit: (Snippet) -> Unit) {
    private val audio = ShortArray(MAX_FRAMES * FRAME_SIZE)
    private val gate = FrameGate()
    private var count = 0
    private var lastSound = 0
    private var active = 0
    private var consecutive = 0
    private var quietest = Double.MAX_VALUE
    private var loudest = 0.0
    private var start = 0L
    private var startOffset = 0
    private val pulses = mutableListOf<Int>()

    fun frame(samples: ShortArray, time: Long) {
        require(samples.size == FRAME_SIZE)
        val audible = gate.audible(samples)
        if (!audible && lastSound == 0) {
            if (count != 0) finish()
            return
        }
        if (count == 0) {
            start = time
            startOffset = ZoneId.systemDefault().rules.getOffset(Instant.ofEpochMilli(time)).totalSeconds
        }
        samples.copyInto(audio, count * FRAME_SIZE)
        count++
        consecutive = if (audible) consecutive + 1 else 0
        if (consecutive >= MIN_RUN) {
            if (consecutive == MIN_RUN) {
                val onset = count - MIN_RUN
                if (lastSound == 0 || onset - lastSound >= 3) pulses.add(onset)
                active += MIN_RUN
            } else active++
            lastSound = count
            loudest = maxOf(loudest, gate.level)
            quietest = minOf(quietest, gate.level)
        }
        // Learn a constant background before a clip boundary. Otherwise its
        // short tail could be saved as a new event after the 15-second split.
        if (count == 25 && consecutive == count && loudest <= quietest * 1.12) {
            gate.learnSteadyLevel()
            clear()
        } else if (count == MAX_FRAMES || (count - lastSound >= 35 && !audible)) finish()
    }

    fun finish() {
        try {
            if (active >= MIN_RUN) {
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
            clear()
        }
    }

    private fun clear() {
        audio.fill(0, 0, count * FRAME_SIZE)
        count = 0
        lastSound = 0
        active = 0
        consecutive = 0
        loudest = 0.0
        quietest = Double.MAX_VALUE
        pulses.clear()
    }

    private companion object {
        const val MIN_RUN = 4
    }
}
