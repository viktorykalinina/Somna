package app.somna.sound

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class ClipAudioTest {
    private fun raw(pcm: ShortArray) = ByteArray(pcm.size * 2).also {
        ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(pcm)
    }

    @Test fun oldAudioCanStartWithTheNewHeader() {
        val old = ByteArray(SAMPLE_RATE * 2)
        ByteBuffer.wrap(old).putInt(0x53414301).put(2).putInt(SAMPLE_RATE)
        assertArrayEquals(old, raw(ClipAudio.decode(old, SAMPLE_RATE)))
    }

    @Test fun phoneWithoutOpusKeepsExactPcmIncludingExtremesAndSilentGaps() {
        for (length in listOf(2 * FRAME_SIZE, SAMPLE_RATE, SAMPLE_RATE * 15)) {
            val input = ShortArray(length) { i -> when (i % 4000) {
                0 -> Short.MIN_VALUE
                1 -> Short.MAX_VALUE
                in 2..2100 -> ((i % 131) * 60 - 3000).toShort()
                else -> 0
            } }
            val original = input.copyOf()
            val bytes = ClipAudio.encode(input)
            assertTrue(bytes.size < length)
            assertArrayEquals(original, input)
            assertArrayEquals(original, ClipAudio.decode(bytes, length))
        }
    }

    @Test fun incompressibleAndTinyInputsHaveNoOverhead() {
        val random = Random(29)
        for (size in listOf(16, SAMPLE_RATE * 15)) {
            val pcm = ShortArray(size) { random.nextInt().toShort() }
            assertNull(ClipAudio.packLegacy(raw(pcm)))
            val stored = ClipAudio.encode(pcm)
            assertArrayEquals(raw(pcm), stored)
            assertArrayEquals(pcm, ClipAudio.decode(stored, size))
        }
    }

    @Test fun rejectMalformedOrOversizedDataAndEnforceExactLength() {
        val pcm = ShortArray(SAMPLE_RATE)
        val packed = checkNotNull(ClipAudio.packLegacy(raw(pcm)))
        fun reject(bytes: ByteArray, count: Int = pcm.size) {
            assertThrows(Exception::class.java) { ClipAudio.decode(bytes, count) }
        }
        reject(packed, 0)
        reject(packed, Int.MAX_VALUE)
        reject(packed, SAMPLE_RATE - 1)
        reject(packed.copyOf(8))
        reject(packed.copyOf(packed.size - 1))
        reject(packed + 0.toByte())
        reject(packed.clone().apply { this[0] = 0 })
        reject(packed.clone().apply { this[4] = 99 })
        reject(packed.clone().apply { ByteBuffer.wrap(this).putInt(5, 1000) }, 1000)
        reject(ByteArray(SAMPLE_RATE * 2 + 1))
        assertThrows(IllegalArgumentException::class.java) { ClipAudio.encode(ShortArray(0)) }
        assertThrows(IllegalArgumentException::class.java) { ClipAudio.packLegacy(ByteArray(799)) }
    }
}
