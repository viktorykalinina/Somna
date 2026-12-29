package app.somna.sound

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** One mono Opus stream per clip. Only the authenticated archive sees these bytes.
 * Preserve the encoder's setup data including pre-skip. Pad the end with one
 * 20 ms packet to flush lookahead, then crop to the original sample count.
 */
internal object OpusAudio {
    private const val MIME = MediaFormat.MIMETYPE_AUDIO_OPUS
    private const val FRAME = SAMPLE_RATE / 50
    private const val DECODE_RATE = 48_000
    private const val MAX_PACKET = 1275

    fun pack(samples: ShortArray, header: (ByteArray) -> ByteBuffer): ByteArray {
        val format = MediaFormat.createAudioFormat(MIME, SAMPLE_RATE, 1).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, 16_000)
            setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
            setInteger(MediaFormat.KEY_COMPLEXITY, 5)
        }
        val buffer = ByteArray(samples.size) // fall back if even 2:1 compression fails
        try {
            val output = header(buffer)
            val start = output.position()
            val packets = samples.size / FRAME + 1
            var configured = false
            var written = 0
            process(true, format, packets, { index, input ->
                input.order(ByteOrder.nativeOrder())
                val offset = index * FRAME
                if (offset < samples.size) input.asShortBuffer().put(samples, offset, FRAME)
                else repeat(FRAME) { input.putShort(0) }
                FRAME * 2
            }, { info ->
                check(!configured)
                repeat(3) { i ->
                    // Android can expose either one combined buffer or three
                    // separate ones. Feed them back unchanged on playback.
                    val csd = info.getByteBuffer("csd-$i")?.duplicate()
                    val size = csd?.remaining() ?: 0
                    check(size in (if (i == 0) 19 else 0)..255)
                    output.put(size.toByte())
                    if (csd != null) output.put(csd)
                }
                configured = true
            }, { packet ->
                check(configured && packet.remaining() in 1..MAX_PACKET)
                // Some encoders drain one additional silent packet at EOS.
                if (written < packets) output.putShort(packet.remaining().toShort()).put(packet)
                written++
            })
            check(written in packets..packets + 1)
            output.flip()
            output.position(start)
            val decoded = unpack(output.duplicate(), samples.size)
            try {
                check(decoded.any { it.toInt() != 0 } || samples.all { it.toInt() == 0 })
            } finally { decoded.fill(0) }
            return buffer.copyOf(output.limit())
        } finally { buffer.fill(0) }
    }

    fun unpack(input: ByteBuffer, count: Int): ShortArray {
        require(count % FRAME_SIZE == 0)
        val format = MediaFormat.createAudioFormat(MIME, DECODE_RATE, 1)
        repeat(3) { i ->
            val length = input.get().toInt() and 255
            require(i > 0 || length >= 19)
            if (length > 0) {
                val csd = ByteArray(length)
                input.get(csd)
                format.setByteBuffer("csd-$i", ByteBuffer.wrap(csd))
            }
        }
        val samples = ShortArray(count)
        var written = 0
        var ratio = 0
        try {
            process(false, format, count / FRAME + 1, { _, dst ->
                val length = input.short.toInt()
                require(length in 1..MAX_PACKET && length <= input.remaining())
                dst.put(input.array(), input.arrayOffset() + input.position(), length)
                input.position(input.position() + length)
                length
            }, { info ->
                check(info.getInteger(MediaFormat.KEY_CHANNEL_COUNT) == 1)
                if (info.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                    check(info.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_16BIT)
                }
                ratio = when (info.getInteger(MediaFormat.KEY_SAMPLE_RATE)) {
                    SAMPLE_RATE -> 1
                    DECODE_RATE -> DECODE_RATE / SAMPLE_RATE
                    else -> error("Unexpected Opus output rate")
                }
            }, { data ->
                check(ratio > 0 && data.remaining() % (2 * ratio) == 0)
                val pcm = data.order(ByteOrder.nativeOrder()).asShortBuffer()
                while (pcm.hasRemaining() && written < count) {
                    var total = 0
                    repeat(ratio) { total += pcm.get() }
                    samples[written++] = (total / ratio).toShort()
                }
            })
            check(written == count && !input.hasRemaining())
            return samples
        } catch (e: Exception) {
            samples.fill(0)
            throw e
        }
    }

    private fun process(
        encode: Boolean, format: MediaFormat, packets: Int,
        fill: (Int, ByteBuffer) -> Int, configure: (MediaFormat) -> Unit, consume: (ByteBuffer) -> Unit
    ) {
        val codec = if (encode) MediaCodec.createEncoderByType(MIME) else MediaCodec.createDecoderByType(MIME)
        try {
            codec.configure(format, null, null, if (encode) MediaCodec.CONFIGURE_FLAG_ENCODE else 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var sent = 0
            val deadline = System.nanoTime() + 2_000_000_000L
            while (true) {
                check(System.nanoTime() < deadline)
                val index = if (sent < packets) codec.dequeueInputBuffer(0) else -1
                if (index >= 0) {
                    val size = fill(sent, checkNotNull(codec.getInputBuffer(index)))
                    val flags = if (sent == packets - 1) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0
                    codec.queueInputBuffer(index, 0, size, sent * 20_000L, flags)
                    sent++
                }
                val out = codec.dequeueOutputBuffer(info, if (index >= 0) 0 else 2_000)
                if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) configure(codec.outputFormat)
                if (out < 0) continue
                try {
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        consume(checkNotNull(codec.getOutputBuffer(out)))
                    }
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                } finally { codec.releaseOutputBuffer(out, false) }
            }
        } finally { codec.release() }
    }
}
