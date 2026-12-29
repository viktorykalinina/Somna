package app.somna.sound

import android.os.Build
import junit.framework.TestCase
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/** Exercises Android's actual MediaCodec including codec delay, trailing samples and EOS. */
class ClipAudioDeviceTest : TestCase() {
    fun testPulsesWithQuietGaps() {
        for (size in listOf(FRAME_SIZE * 2, SAMPLE_RATE, SAMPLE_RATE * 15)) {
            val random = Random(15)
            val original = ShortArray(size) { i ->
                val t = i.toDouble() / SAMPLE_RATE
                val pulse = if (t % 2.2 < 0.8 || i > size - 1400) 1.0 else 0.02
                val value = 4200 * sin(t * 120 * 2 * PI) + 2400 * sin(t * 232 * 2 * PI) +
                    1100 * sin(t * 1675 * 2 * PI) + random.nextInt(-1100, 1100)
                (value * pulse).toInt().toShort()
            }
            val packed = ClipAudio.encode(original)
            val pcm = ClipAudio.decode(packed, size)
            assertEquals(size, pcm.size)
            if (Build.VERSION.SDK_INT >= 29) {
                assertTrue("Unexpected size ${packed.size} for $size samples", packed.size < size / 4)
                for (offset in listOf(0, size - 1200)) {
                    val segment = offset until offset + 1200
                    val energy = segment.sumOf { original[it].toDouble() * original[it] }
                    val similarity = segment.sumOf { original[it].toDouble() * pcm[it] } / energy
                    assertTrue(similarity in 0.35..1.6)
                }
                assertTrue(runCatching { ClipAudio.decode(packed.copyOf(packed.size - 1), size) }.isFailure)
            } else {
                assertTrue(pcm.contentEquals(original))
            }
        }
    }
}
