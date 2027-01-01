package app.somna.sound

import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class SoundFilterTest {
    private val saved = mutableListOf<Snippet>()
    private val detector = SoundDetector { saved.add(it) }
    private var elapsed = 0L
    private val noise = Random(18)
    private fun frames(count: Int, sample: (Int) -> Double) {
        repeat(count) {
            detector.frame(ShortArray(FRAME_SIZE) { sample(it).toInt().toShort() }, elapsed)
            elapsed += 100
        }
    }
    private fun tone(i: Int, hz: Int) = sin(2 * PI * i * hz / SAMPLE_RATE)
    private fun voiced(i: Int) = 2400 * tone(i, 130) + 1150 * tone(i, 390)

    @Test fun dcOffsetQuietRustleAndMildHissAreNotEvents() {
        frames(40) { 1300.0 }
        frames(50) { 0.0 }
        frames(20) { noise.nextDouble(-650.0, 650.0) }
        frames(60) { 0.0 }
        frames(15) { voiced(it) * 0.19 }
        detector.finish()
        assertTrue(saved.isEmpty())
    }

    @Test fun briefRustlesOrScatteredPeaksDoNotAccumulateIntoASound() {
        repeat(3) {
            frames(2) { voiced(it) }
            frames(9) { 0.0 }
        }
        frames(16) { if (it < 140) 15000 * tone(it, 240) else 0.0 }
        detector.finish()
        assertTrue(saved.isEmpty())
    }

    @Test fun rejectsSteadyRoomHissAndNotificationTonesWithoutSystemHints() {
        frames(100) { noise.nextDouble(-2100.0, 2100.0) }
        frames(80) { 0.0 }
        frames(6) { 5500 * tone(it, 880) }
        frames(1) { 0.0 }
        frames(7) { 4100 * tone(it, 1320) }
        detector.finish()
        assertTrue(saved.isEmpty())
    }

    @Test fun lowerElectronicChimesAreRejected() {
        frames(10) { 4600 * tone(it, 440) + noise.nextDouble(-40.0, 40.0) }
        detector.finish()
        assertTrue(saved.isEmpty())
    }

    @Test fun steadyBackgroundDoesNotCreateAShortTailAfterFifteenSeconds() {
        frames(160) { 2700 * tone(it, 120) + 400 * tone(it, 240) }
        detector.finish()
        assertTrue(saved.isEmpty())
    }

    @Test fun longSpeechLikeBurstsAndShortSoundsAboveThresholdSurvive() {
        repeat(50) { frame ->
            frames(1) { voiced(it) * (0.8 + 0.4 * (frame % 3)) }
        }
        frames(55) { 0.0 }
        frames(4) { voiced(it) }
        detector.finish()
        assertEquals(listOf(5000L, 400L), saved.map { it.activeMs })
    }

    @Test fun preservesChangingVoicedBurstsOverAQuietBackground() {
        frames(30) { noise.nextDouble(-200.0, 200.0) }
        repeat(3) {
            frames(6) { voiced(it) + noise.nextDouble(-200.0, 200.0) }
            frames(15) { noise.nextDouble(-200.0, 200.0) }
        }
        detector.finish()
        val clip = saved.single()
        assertEquals(SoundHint.RHYTHM, clip.hint)
        assertEquals(3000L, clip.start)
        assertEquals(1800L, clip.activeMs)
    }
}
