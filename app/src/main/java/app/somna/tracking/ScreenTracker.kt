package app.somna.tracking

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageEventsQuery
import android.app.usage.UsageStatsManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.os.UserManager
import android.provider.AlarmClock
import android.provider.Settings
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.somna.data.SleepStore
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class TrackingStatus { READY, NO_ACCESS, UNAVAILABLE }

object ScreenTracker {
    private const val WORK_NAME = "somna-screen-events"
    private const val LAST_UPDATE = "last_update"
    private const val OPEN_SINCE = "open_since"
    private const val REPLAY_FROM = "replay_from"
    private const val SEALED_THROUGH = "sealed_through"
    private const val ACTIVE = "active"
    private val refreshLock = Mutex()

    private fun cursor(context: Context) =
        app.somna.security.privatePreferences(context, "screen_tracking")

    fun schedule(context: Context) {
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<ScreenWorker>(15, TimeUnit.MINUTES).build(),
        )
    }

    fun hasAccess(context: Context): Boolean = try {
        context.getSystemService(AppOpsManager::class.java)?.checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName,
        ) == AppOpsManager.MODE_ALLOWED
    } catch (_: SecurityException) {
        false
    }

    fun openSettings(context: Context): Boolean {
        val page = Settings.ACTION_USAGE_ACCESS_SETTINGS
        val app = Uri.fromParts("package", context.packageName, null)
        for (intent in listOf(Intent(page, app), Intent(page))) {
            try {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return true
            } catch (_: ActivityNotFoundException) {
                continue
            } catch (_: SecurityException) {
                continue
            }
        }
        return false
    }

    fun lastUpdate(context: Context): Long? =
        cursor(context).getLong(LAST_UPDATE, -1L).takeIf { it >= 0 }

    fun isInteractive(context: Context): Boolean? =
        context.getSystemService(PowerManager::class.java)?.isInteractive

    fun currentStart(context: Context): Long? {
        val prefs = cursor(context)
        if (!hasAccess(context) || isInteractive(context) != prefs.getBoolean(ACTIVE, false)) return null
        return prefs.getLong(OPEN_SINCE, -1L).takeIf { it in 0..System.currentTimeMillis() }
    }

    suspend fun refresh(context: Context): TrackingStatus = withContext(Dispatchers.IO) {
        refreshLock.withLock {
            val app = context.applicationContext
            try {
                if (!hasAccess(app)) return@withLock TrackingStatus.NO_ACCESS
                if (app.getSystemService(UserManager::class.java)?.isUserUnlocked != true) {
                    return@withLock TrackingStatus.UNAVAILABLE
                }
                val status = importLog(app)
                // On unlock, Android may deliver onResume just before logging SCREEN_INTERACTIVE.
                if (status == TrackingStatus.READY && cursor(app).contains(OPEN_SINCE) &&
                    currentStart(app) == null
                ) {
                    delay(500)
                    importLog(app)
                } else status
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Temporary storage or system-service failure. Keep the cursor for a retry.
                if (hasAccess(app)) TrackingStatus.UNAVAILABLE else TrackingStatus.NO_ACCESS
            }
        }
    }

    private suspend fun importLog(context: Context): TrackingStatus {
        val manager = context.getSystemService(UsageStatsManager::class.java)
            ?: return TrackingStatus.UNAVAILABLE
        val prefs = cursor(context)
        val now = System.currentTimeMillis()
        // Android 9 lacks the two event types that identify gaps around a restart.
        val earliest = if (Build.VERSION.SDK_INT < 29) {
            (now - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        } else 0L
        val previous = lastUpdate(context)
        val openingTime = prefs.getLong(OPEN_SINCE, -1L)
        val since = queryStart(now, previous, prefs.getLong(REPLAY_FROM, openingTime), earliest)
        // Before alarm filtering was introduced, the previous open event was
        // also the boundary of any already committed screen intervals.
        val sealedThrough = prefs.getLong(SEALED_THROUGH, openingTime)
            .takeIf { previous != null && previous <= now && it in 0..previous } ?: 0L
        val log = readLog(manager, since, now, alarmPackages(context), sealedThrough)
            ?: return TrackingStatus.UNAVAILABLE
        val timeline = log.timeline
        if (!hasAccess(context)) return TrackingStatus.NO_ACCESS
        if (timeline.spans.isNotEmpty()) SleepStore.record(context, timeline.spans)
        // Persist only after recording. Retrying after interruption replays identical endpoints.
        val editor = prefs.edit().putLong(LAST_UPDATE, now)
            .putLong(SEALED_THROUGH, timeline.spans.lastOrNull()?.end ?: sealedThrough)
        val opening = timeline.open
        if (opening?.active == null || log.replayFrom == null) {
            editor.remove(OPEN_SINCE).remove(ACTIVE).remove(REPLAY_FROM)
        } else {
            editor.putLong(OPEN_SINCE, opening.time).putBoolean(ACTIVE, opening.active)
                .putLong(REPLAY_FROM, log.replayFrom)
        }
        return if (editor.commit()) TrackingStatus.READY else TrackingStatus.UNAVAILABLE
    }

    @Suppress("DEPRECATION")
    internal fun alarmPackages(context: Context): Set<String> {
        val packages = mutableSetOf<String>()
        val pm = context.packageManager
        for (action in listOf(AlarmClock.ACTION_SET_ALARM, AlarmClock.ACTION_SHOW_ALARMS)) {
            try {
                val handlers = if (Build.VERSION.SDK_INT >= 33) {
                    pm.queryIntentActivities(Intent(action), PackageManager.ResolveInfoFlags.of(0L))
                } else {
                    pm.queryIntentActivities(Intent(action), 0)
                }
                handlers.mapNotNullTo(packages) { it.activityInfo?.packageName }
            } catch (_: SecurityException) {
                // Restricted profiles may only allow recognition of the known clocks.
            }
        }
        return clockPackages(packages, context.packageName)
    }

    // The Android 9 names for ACTIVITY_RESUMED and ACTIVITY_PAUSED have
    // identical values. Use them here to keep the older API supported.
    @Suppress("DEPRECATION")
    private suspend fun readLog(
        manager: UsageStatsManager, start: Long, end: Long, clocks: Set<String>, sealedThrough: Long,
    ): ScreenLog? {
        val observations = mutableListOf<Observation>()
        val event = UsageEvents.Event()
        var from = start
        while (from < end) {
            currentCoroutineContext().ensureActive()
            // Older APIs cannot filter event types. Limit each unfiltered query to six hours.
            val limit = if (Build.VERSION.SDK_INT >= 35) end else minOf(end, from + TimeUnit.HOURS.toMillis(6))
            val events = if (Build.VERSION.SDK_INT >= 35) {
                manager.queryEvents(
                    UsageEventsQuery.Builder(from, limit).setEventTypes(
                        UsageEvents.Event.SCREEN_INTERACTIVE,
                        UsageEvents.Event.SCREEN_NON_INTERACTIVE,
                        UsageEvents.Event.DEVICE_SHUTDOWN,
                        UsageEvents.Event.DEVICE_STARTUP,
                        UsageEvents.Event.ACTIVITY_RESUMED,
                        UsageEvents.Event.ACTIVITY_PAUSED,
                    ).build(),
                )
            } else {
                manager.queryEvents(from, limit)
            } ?: return null
            while (events.hasNextEvent()) {
                if (!events.getNextEvent(event)) return null
                if (event.timeStamp !in from until limit) continue
                val kind = when (event.eventType) {
                    UsageEvents.Event.SCREEN_INTERACTIVE -> UsageKind.ON
                    UsageEvents.Event.SCREEN_NON_INTERACTIVE -> UsageKind.OFF
                    UsageEvents.Event.DEVICE_SHUTDOWN, UsageEvents.Event.DEVICE_STARTUP -> UsageKind.GAP
                    UsageEvents.Event.MOVE_TO_FOREGROUND -> if (event.packageName in clocks)
                        UsageKind.ALARM_RESUMED else UsageKind.OTHER_RESUMED
                    UsageEvents.Event.MOVE_TO_BACKGROUND -> if (event.packageName in clocks)
                        UsageKind.ALARM_PAUSED else continue
                    else -> continue
                }
                observations += Observation(event.timeStamp, kind)
            }
            from = limit
        }
        return alarmTimeline(observations, end, sealedThrough)
    }
}

class ScreenWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = if (!app.somna.privateStorageReady(applicationContext)) Result.retry()
    else {
        val status = ScreenTracker.refresh(applicationContext)
        app.somna.reminder.Reminders.check(applicationContext)
        if (status == TrackingStatus.UNAVAILABLE) Result.retry() else Result.success()
    }
}
