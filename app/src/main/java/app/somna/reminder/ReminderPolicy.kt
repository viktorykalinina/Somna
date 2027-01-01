package app.somna.reminder

import app.somna.data.Group
import app.somna.data.HOUR
import kotlinx.serialization.Serializable

internal data class Decision(val state: ReminderState, val send: Boolean = false)

@Serializable
internal data class ReminderState(
    val enabled: Boolean = true,
    val anchorDay: Long? = null,
    val sentDay: Long? = null,
    val postedAt: Long? = null,
) {
    fun opened(day: Long) = copy(anchorDay = day)

    // Only an actual visit or today's new proposal counts. A widget, reboot,
    // WorkManager run or raw screen interval never reactivates a lapsed user.
    fun active(day: Long) = enabled && anchorDay != null && day - anchorDay in 0L..3L

    fun decide(day: Long, hour: Int, now: Long, recorded: Boolean, automatic: Boolean): Decision {
        if (!active(day) || recorded) return Decision(this)
        val updated = if (automatic) opened(day) else this
        val earliest = if (automatic) 7 else 10
        if (hour !in earliest..20 || (sentDay != null && day <= sentDay) ||
            (postedAt != null && now - postedAt < 10 * HOUR)) return Decision(updated)
        return Decision(updated.copy(sentDay = day, postedAt = now), send = true)
    }
}

internal fun changedSleepIds(original: List<Group>, draft: List<Group>): Set<String> {
    val before = original.associateBy { it.id }
    return draft.filter { group ->
        val parts = before[group.id]?.parts.orEmpty()
        group.parts.any { it.selected && it.duration > 0L && it !in parts }
    }.mapTo(mutableSetOf()) { it.id }
}
