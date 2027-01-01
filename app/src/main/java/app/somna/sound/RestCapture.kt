package app.somna.sound

import app.somna.watch.FRESH_REST

// This value only preselects a mode in the consent dialog. Restore also requires
// both the saved opt-in and the device-local permit. Legacy opt-ins cover schedules only.
internal fun restoreRestMode(saved: Boolean?, hasPlan: Boolean): Boolean = saved ?: !hasPlan

internal data class RestDecision(val untilElapsed: Long? = null, val retryElapsed: Long? = null) {
    val record get() = untilElapsed != null
}

/** Main-thread state for one continuous rest episode. All deadlines use the
 * monotonic clock, including the limit across screen and watch handoffs. */
internal class RestCapture {
    private var lastWatchSignal = 0L
    private var watchDeadline = 0L
    private var limit: Long? = null
    private var retryAt = 0L

    fun evaluate(now: Long, elapsed: Long, phone: PhoneState, watchUntil: Long): RestDecision {
        if (watchUntil != lastWatchSignal) {
            lastWatchSignal = watchUntil
            val remaining = watchUntil - now
            watchDeadline = if (remaining in 1L..FRESH_REST) elapsed + remaining else 0L
        }
        if (watchUntil <= now) watchDeadline = 0L
        val screenOff = phone == PhoneState.SCREEN_OFF
        if (!phone.allowsAutoRecording(watchRest = elapsed < watchDeadline)) {
            limit = null
            retryAt = 0L
            return RestDecision()
        }
        val end = limit ?: (elapsed + MAX_SESSION_MS).also { limit = it }
        if (elapsed >= end) {
            // A watch-only episode may end silently once its last signal expires.
            return RestDecision(retryElapsed = watchDeadline.takeUnless { screenOff })
        }
        val deadline = if (screenOff) end else minOf(end, watchDeadline)
        if (elapsed < retryAt) return RestDecision(retryElapsed = minOf(retryAt, deadline))
        return RestDecision(untilElapsed = deadline)
    }

    fun interrupted(elapsed: Long) {
        if (limit != null) retryAt = elapsed + 5 * 60_000L
    }
}
