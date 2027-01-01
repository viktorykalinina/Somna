package app.somna.sound

import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Handler
import android.os.SystemClock

/** Scoped to a microphone session, including any alert already playing at
 * startup. All callbacks and the initial snapshot run on the service thread. */
internal class PlaybackMonitor(private val manager: AudioManager) : AudioManager.AudioPlaybackCallback() {
    val mask = AlertMask()

    fun start(handler: Handler) {
        // Some vendors restrict playback information. The acoustic filter is
        // independent and keeps working even when callbacks are unavailable.
        runCatching {
            manager.registerAudioPlaybackCallback(this, handler)
            update(manager.activePlaybackConfigurations)
        }
    }

    fun close() {
        runCatching { manager.unregisterAudioPlaybackCallback(this) }
    }

    override fun onPlaybackConfigChanged(configs: List<AudioPlaybackConfiguration>) = update(configs)

    private fun update(configs: List<AudioPlaybackConfiguration>) {
        mask.update(configs.any { isPhoneAlert(it.audioAttributes.usage) }, SystemClock.elapsedRealtime())
    }
}
