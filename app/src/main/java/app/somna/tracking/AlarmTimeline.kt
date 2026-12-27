package app.somna.tracking

import java.util.EnumSet

// Some clock apps use a separate full-screen activity and may not implement
// the standard Android alarm intents. Match their exact package IDs only.
internal fun clockPackages(handlers: Set<String>, ownPackage: String): Set<String> = buildSet {
    addAll(handlers)
    add("com.android.deskclock")
    add("com.google.android.deskclock")
    add("com.sec.android.app.clockpackage")
    add("com.hihonor.deskclock")
    add("com.huawei.deskclock")
    add("com.coloros.alarmclock")
    add("droom.sleepIfUCan")
    add("com.urbandroid.sleep")
    remove("android")
    remove("com.android.systemui")
    remove(ownPackage)
}

// Classify activities as the system log is read. Neither app IDs nor activity
// names belong in observations, in the encrypted cursor or in a synced diary.
internal enum class UsageKind { ON, OFF, GAP, ALARM_RESUMED, ALARM_PAUSED, OTHER_RESUMED }
internal data class Observation(val time: Long, val kind: UsageKind)

internal data class ScreenLog(val timeline: Timeline, val replayFrom: Long?)

private const val ALARM_SKEW_MS = 2_000L

private class Batch(val time: Long) {
    val kinds: EnumSet<UsageKind> = EnumSet.noneOf(UsageKind::class.java)
    val on get() = UsageKind.ON in kinds
    val off get() = UsageKind.OFF in kinds
    val gap get() = UsageKind.GAP in kinds || (on && off)
    val other get() = UsageKind.OTHER_RESUMED in kinds
    val alarm get() = UsageKind.ALARM_RESUMED in kinds && !other
}

/**
 * An alarm in the foreground counts as continuous inactivity, even while the
 * physical screen toggles. Opening a different app immediately ends the pause.
 * An effective transition may be an app event, so replay from the physical
 * event that proves the screen was on instead of inferring that on restart.
 */
internal fun alarmTimeline(events: List<Observation>, now: Long, sealedThrough: Long = 0L): ScreenLog {
    val batches = ArrayList<Batch>()
    for ((time, kind) in events.sortedBy { it.time }) {
        val batch = batches.lastOrNull()?.takeIf { it.time == time } ?: Batch(time).also { batches += it }
        batch.kinds.add(kind)
    }

    var physical: Boolean? = null
    var physicalSince = 0L
    var alarmSince: Long? = null
    var replayFrom: Long? = null
    val effective = mutableListOf<Transition>()
    for ((index, batch) in batches.withIndex()) {
        val time = batch.time
        if (batch.gap) {
            physical = null
            alarmSince = null
            effective += Transition(time, null)
            replayFrom = null
            continue
        }
        val before = physical
        val leavingAlarm = UsageKind.ALARM_PAUSED in batch.kinds && alarmSince != null &&
            (before == true || batch.on) && !batch.off
        val possibleRing = batch.on && before != true && alarmSince == null
        // Some phones log screen-on just before launching the alarm or pause
        // the alarm just before turning off. Wait for evidence at the live edge
        // instead of publishing an interval we might have to undo on retry.
        val next = batches.getOrNull(index + 1)
        val uncertain = (possibleRing || leavingAlarm) && !batch.other && !batch.alarm
        if (uncertain && next == null && now - time <= ALARM_SKEW_MS) break
        val nearby = next?.takeIf { it.time - time <= ALARM_SKEW_MS && !it.gap && !it.other }
        when {
            batch.off || batch.other -> alarmSince = null
            batch.alarm -> alarmSince = time
            possibleRing && nearby?.alarm == true -> alarmSince = time
            leavingAlarm && (nearby?.off == true || nearby?.alarm == true) -> Unit
            UsageKind.ALARM_PAUSED in batch.kinds -> alarmSince = null
        }
        if (batch.on || batch.off) {
            physical = batch.on
            physicalSince = alarmSince ?: time
        }
        val active = (physical ?: continue) && alarmSince == null
        // Repeated physical notifications can mask missing events. Preserve
        // the conservative reset used by reconstruct() for these duplicates.
        val repeated = (batch.on || batch.off) && physical == before
        if (effective.lastOrNull()?.active != active || repeated) {
            effective += Transition(time, active)
            replayFrom = physicalSince
        }
    }

    val timeline = reconstruct(effective)
    // Replay may cover earlier, already saved states. Never reinterpret those
    // spans after an upgrade, a late event, or a change in alarm handlers.
    val open = timeline.open?.takeIf { it.time >= sealedThrough }
    return ScreenLog(
        Timeline(timeline.spans.filter { it.start >= sealedThrough }, open),
        replayFrom.takeIf { open != null },
    )
}
