package app.somna.sound

import android.content.Context
import android.media.*
import android.os.Build
import kotlinx.coroutines.*

internal suspend fun playClip(context: Context, archive: SoundArchive, id: String) {
    val manager = checkNotNull(context.getSystemService(AudioManager::class.java))
    val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .apply { if (Build.VERSION.SDK_INT >= 29) setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_NONE) }
        .build()
    val job = currentCoroutineContext().job
    val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener { if (it < 0) job.cancel() }
        .build()
    check(manager.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
    try {
        withContext(Dispatchers.IO) {
            val pcm = archive.samples(id)
            var track: AudioTrack? = null
            try {
                ensureActive()
                track = AudioTrack.Builder().setAudioAttributes(attributes)
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(SAMPLE_RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(pcm.size * 2)
                    .build()
                check(track.write(pcm, 0, pcm.size) == pcm.size)
                ensureActive()
                track.play()
                delay(pcm.size * 1000L / SAMPLE_RATE + 150)
            } finally {
                pcm.fill(0)
                runCatching { track?.stop() }
                track?.release()
            }
        }
    } finally { manager.abandonAudioFocusRequest(focus) }
}
