package app.somna.sound

import android.media.AudioAttributes
import org.junit.Assert.*
import org.junit.Test

class AlertFilterTest {
    private val saved = mutableListOf<Snippet>()
    private val mask = AlertMask()
    private val input = FilteredInput(mask) { saved.add(it) }
    private var now = 0L
    private fun frames(count: Int, level: Int) = repeat(count) {
        input.frame(ShortArray(FRAME_SIZE) { (if (it % 100 < 50) level else -level).toShort() }, now, now)
        now += 100
    }

    @Test fun alertsAreNotBackgroundMedia() {
        for (usage in listOf(AudioAttributes.USAGE_NOTIFICATION, AudioAttributes.USAGE_ALARM,
            AudioAttributes.USAGE_NOTIFICATION_RINGTONE, AudioAttributes.USAGE_NOTIFICATION_EVENT,
            AudioAttributes.USAGE_ASSISTANCE_SONIFICATION, AudioAttributes.USAGE_VOICE_COMMUNICATION)) {
            assertTrue(isPhoneAlert(usage))
        }
        assertFalse(isPhoneAlert(AudioAttributes.USAGE_MEDIA))
        assertFalse(isPhoneAlert(AudioAttributes.USAGE_UNKNOWN))
    }

    @Test fun delayedCallbackCutsOutTheOnsetTheAlertAndItsEchoWithoutJoiningTheSides() {
        frames(12, 1700)
        frames(4, 8000)
        mask.update(true, now)
        frames(90, 8000)
        mask.update(false, now)
        frames(10, 8000)
        mask.update(false, now)
        frames(10, 0)
        frames(12, 3200)
        frames(6, 0)
        input.finish()
        assertEquals(2, saved.size)
        assertTrue(saved.first().pcm.all { kotlin.math.abs(it.toInt()) == 1700 })
        assertTrue(saved.last().pcm.all { kotlin.math.abs(it.toInt()) == 3200 })
        assertEquals(12600L, saved.last().start)
    }

    @Test fun alertBetweenFramesAndScreenWakeDoNotFlushUnverifiedAudio() {
        mask.update(false, 0)
        frames(5, 7100)
        mask.update(true, now)
        mask.update(false, now + 25)
        frames(4, 7100)
        frames(30, 0)
        frames(5, 7100)
        input.finish()
        assertTrue(saved.isEmpty())
    }
}
