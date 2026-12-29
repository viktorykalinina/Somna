package app.somna.sound

import android.os.Build
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Deflater
import java.util.zip.Inflater

/** Inside a single authenticated record. Old PCM has exactly two bytes per sample.
 * Only smaller payloads can have a header, so any first bytes of legacy audio are legal.
 */
internal object ClipAudio {
    private const val MAGIC = 0x53414301 // SAC, version 1
    private const val DELTA = 1
    private const val OPUS = 2
    private const val HEADER = 9
    private const val MIN_SAVING = 64
    private const val MAX_SAMPLES = SAMPLE_RATE * 15

    private fun header(data: ByteArray, format: Int, samples: Int): ByteBuffer =
        ByteBuffer.wrap(data).putInt(MAGIC).put(format.toByte()).putInt(samples)

    fun encode(pcm: ShortArray): ByteArray {
        require(pcm.size in 1..MAX_SAMPLES)
        if (Build.VERSION.SDK_INT >= 29 && pcm.size % FRAME_SIZE == 0) {
            try {
                return OpusAudio.pack(pcm) { header(it, OPUS, pcm.size) }
            } catch (_: Exception) {
                // A missing, busy or incompatible platform codec must not lose a clip.
            }
        }
        val raw = ByteArray(pcm.size * 2)
        ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(pcm)
        return packLegacy(raw)?.also { raw.fill(0) } ?: raw
    }

    fun decode(bytes: ByteArray, sampleCount: Int): ShortArray {
        require(sampleCount in 1..MAX_SAMPLES)
        val source = ByteBuffer.wrap(bytes)
        if (bytes.size == sampleCount * 2) {
            return ShortArray(sampleCount).also {
                source.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it)
            }
        }
        require(bytes.size in HEADER + 1..sampleCount * 2 - MIN_SAVING)
        require(source.int == MAGIC)
        val format = source.get().toInt()
        require(source.int == sampleCount)
        return when (format) {
            DELTA -> unpackDelta(bytes, sampleCount)
            OPUS -> OpusAudio.unpack(source, sampleCount)
            else -> throw IllegalArgumentException("Unknown sound format")
        }
    }

    // Separate high and low bytes of first differences. Quiet sections then
    // compress efficiently even when the low bits contain microphone noise.
    fun packLegacy(bytes: ByteArray): ByteArray? {
        require(bytes.size % 2 == 0 && bytes.size / 2 in 1..MAX_SAMPLES)
        val limit = bytes.size - MIN_SAVING
        if (limit <= HEADER) return null
        val samples = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val count = samples.remaining()
        val delta = ByteArray(bytes.size)
        val packed = ByteArray(limit)
        val deflater = Deflater(Deflater.BEST_SPEED)
        try {
            var last = 0
            for (i in 0 until count) {
                val value = samples.get().toInt()
                val diff = value - last
                delta[i] = diff.toByte()
                delta[count + i] = (diff shr 8).toByte()
                last = value
            }
            header(packed, DELTA, count)
            deflater.setInput(delta)
            deflater.finish()
            val end = HEADER + deflater.deflate(packed, HEADER, packed.size - HEADER)
            if (!deflater.finished()) return null
            val result = packed.copyOf(end)
            val verified = decode(result, count)
            try {
                check(verified.indices.all { verified[it] == samples.get(it) })
            } finally { verified.fill(0) }
            return result
        } finally {
            deflater.end()
            delta.fill(0)
            packed.fill(0)
        }
    }

    private fun unpackDelta(bytes: ByteArray, count: Int): ShortArray {
        val delta = ByteArray(count * 2)
        val inflater = Inflater()
        try {
            inflater.setInput(bytes, HEADER, bytes.size - HEADER)
            require(inflater.inflate(delta) == delta.size && inflater.finished() && inflater.remaining == 0)
            var sample = 0
            return ShortArray(count) { i ->
                sample += (delta[i].toInt() and 255) or (delta[count + i].toInt() shl 8)
                sample.toShort()
            }
        } finally {
            inflater.end()
            delta.fill(0)
        }
    }
}
