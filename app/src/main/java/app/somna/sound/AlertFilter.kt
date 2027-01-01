package app.somna.sound

import android.media.AudioAttributes

// Only the public playback usage is inspected. No notification access, player
// identity, audio focus requests, or changes to the phone's sound settings.
@Suppress("DEPRECATION")
internal fun isPhoneAlert(usage: Int) = when (usage) {
    AudioAttributes.USAGE_NOTIFICATION,
    AudioAttributes.USAGE_NOTIFICATION_EVENT,
    AudioAttributes.USAGE_NOTIFICATION_RINGTONE,
    AudioAttributes.USAGE_NOTIFICATION_COMMUNICATION_REQUEST,
    AudioAttributes.USAGE_NOTIFICATION_COMMUNICATION_INSTANT,
    AudioAttributes.USAGE_NOTIFICATION_COMMUNICATION_DELAYED,
    AudioAttributes.USAGE_ALARM,
    AudioAttributes.USAGE_ASSISTANCE_SONIFICATION,
    AudioAttributes.USAGE_VOICE_COMMUNICATION,
    AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING -> true
    else -> false
}

internal class AlertMask {
    @Volatile private var until = 0L

    // Main thread only. A second playback change must not cut the echo tail.
    fun update(active: Boolean, elapsed: Long) {
        if (active) until = Long.MAX_VALUE
        else if (until == Long.MAX_VALUE) until = elapsed + 1_500L
    }

    fun suppress(elapsed: Long) = elapsed < until
}

/** Hold half a second only in RAM. Delayed playback callbacks can then remove
 * the onset of an alert, even on the boundary of two 15-second snippets. */
internal class FilteredInput(private val mask: AlertMask, emit: (Snippet) -> Unit) {
    private val detector = SoundDetector(emit)
    private val frames = Array(5) { ShortArray(FRAME_SIZE) }
    private val times = LongArray(frames.size)
    private var index = 0
    private var count = 0

    fun frame(samples: ShortArray, time: Long, elapsed: Long) {
        if (mask.suppress(elapsed)) {
            if (count > 0) finish()
            return
        }
        if (count == frames.size) detector.frame(frames[index], times[index]) else count++
        samples.copyInto(frames[index])
        times[index] = time
        index = (index + 1) % frames.size
    }

    // Never submit the unchecked tail when the screen lights up or capture stops.
    fun finish() {
        frames.forEach { it.fill(0) }
        count = 0
        index = 0
        detector.finish()
    }
}
