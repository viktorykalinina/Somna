package app.somna.tracking

import android.app.usage.UsageEvents
import android.app.usage.UsageEventsQuery
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import app.somna.data.HOUR
import app.somna.data.MINUTE
import app.somna.data.Range
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

// Run only for the watch comparison window. No changes to the journal or to
// ScreenTracker’s import cursor, even when a query fails partway through.
@Suppress("DEPRECATION")
internal suspend fun readPhoneEvidence(context: Context, start: Long, end: Long): List<Range> =
    withContext(Dispatchers.IO) {
        try {
            val now = System.currentTimeMillis()
            val until = minOf(now, end)
            // Android 9 has no boot boundary events. Never join across a restart.
            val earliest = if (Build.VERSION.SDK_INT < 29) now - SystemClock.elapsedRealtime() else 0L
            var from = maxOf(start, earliest, now - 14 * 24 * HOUR)
            if (until < from || until - from < MINUTE || !ScreenTracker.hasAccess(context)) {
                return@withContext emptyList()
            }
            val manager = context.getSystemService(UsageStatsManager::class.java)
                ?: return@withContext emptyList()
            val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            // A fallback HOME activity can live in Settings. Exclude only
            // that component, not the entire Settings app.
            val pm = context.packageManager
            val homes = pm.queryIntentActivities(home, 0).mapNotNull { it.activityInfo }
                .mapTo(mutableSetOf()) { it.packageName to it.name }
            val launcher = pm.resolveActivity(home, 0)?.activityInfo
                ?.takeIf { (it.packageName to it.name) in homes }?.packageName
            val evidence = PhoneEvidence(ScreenTracker.alarmPackages(context), setOfNotNull(launcher), homes)
            val event = UsageEvents.Event()
            var lastTime = from
            while (from < until) {
                ensureActive()
                val limit = if (Build.VERSION.SDK_INT >= 35) until else minOf(from + 6 * HOUR, until)
                val events = if (Build.VERSION.SDK_INT >= 35) {
                    manager.queryEvents(
                        UsageEventsQuery.Builder(from, limit).setEventTypes(
                            UsageEvents.Event.SCREEN_INTERACTIVE,
                            UsageEvents.Event.SCREEN_NON_INTERACTIVE,
                            UsageEvents.Event.KEYGUARD_SHOWN,
                            UsageEvents.Event.KEYGUARD_HIDDEN,
                            UsageEvents.Event.DEVICE_SHUTDOWN,
                            UsageEvents.Event.DEVICE_STARTUP,
                            UsageEvents.Event.ACTIVITY_RESUMED,
                        ).build(),
                    )
                } else manager.queryEvents(from, limit)
                if (events == null) return@withContext emptyList()
                while (events.hasNextEvent()) {
                    ensureActive()
                    if (!events.getNextEvent(event)) return@withContext emptyList()
                    val at = event.timeStamp
                    if (at !in from until limit) continue
                    if (at < lastTime) return@withContext emptyList()
                    lastTime = at
                    when (event.eventType) {
                        UsageEvents.Event.SCREEN_INTERACTIVE -> evidence.screen(true)
                        UsageEvents.Event.SCREEN_NON_INTERACTIVE -> evidence.screen(false)
                        UsageEvents.Event.KEYGUARD_SHOWN -> evidence.keyguard(true)
                        UsageEvents.Event.KEYGUARD_HIDDEN -> evidence.keyguard(false)
                        UsageEvents.Event.DEVICE_SHUTDOWN, UsageEvents.Event.DEVICE_STARTUP -> evidence.restart()
                        // Same value as ACTIVITY_RESUMED on API 29+.
                        UsageEvents.Event.MOVE_TO_FOREGROUND -> evidence.foreground(at, event.packageName, event.className)
                    }
                }
                from = limit
            }
            if (ScreenTracker.hasAccess(context)) evidence.ranges else emptyList()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Watch review remains available without this optional signal.
            emptyList()
        }
    }
