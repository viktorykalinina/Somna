package app.somna.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import app.somna.Appearance
import app.somna.MainActivity
import app.somna.R
import app.somna.ThemeMode
import app.somna.data.Journal
import app.somna.data.SleepStore
import app.somna.privateStorageReady
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class TodayWidget : SleepWidget(WidgetKind.TODAY)
class WeekWidget : SleepWidget(WidgetKind.WEEK)

abstract class SleepWidget internal constructor(private val kind: WidgetKind) : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == WidgetPins.PINNED) {
            WidgetPins.acknowledged.value = intent.getStringExtra(WidgetPins.TOKEN) ?: return
            // Reconcile the newly bound instance even on launchers omitting onUpdate.
            SleepWidgets.refresh(context, goAsync())
        } else super.onReceive(context, intent)
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        SleepWidgets.refresh(context, goAsync(), ids.map { it to kind })
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
        SleepWidgets.refresh(context, goAsync(), listOf(id to kind))
    }
}

class WidgetTimeChange : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_LOCALE_CHANGED,
            Intent.ACTION_DATE_CHANGED, Intent.ACTION_MY_PACKAGE_REPLACED -> SleepWidgets.refresh(context, goAsync())
        }
    }
}

internal object SleepWidgets {
    const val HISTORY = "app.somna.widget.TODAY"
    const val STATS = "app.somna.widget.WEEK"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()

    fun provider(context: Context, kind: WidgetKind) = ComponentName(context, when (kind) {
        WidgetKind.TODAY -> TodayWidget::class.java
        WidgetKind.WEEK -> WeekWidget::class.java
    })

    fun refresh(context: Context, pending: BroadcastReceiver.PendingResult? = null,
                requested: List<Pair<Int, WidgetKind>>? = null) {
        val app = context.applicationContext
        scope.launch {
            try {
                // Always read the latest snapshot inside the lock. A delayed
                // periodic refresh cannot overwrite a subsequent local save.
                lock.withLock { update(app, requested) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Widget host unavailable. Android retries on its next update.
            } finally {
                pending?.finish()
            }
        }
    }

    private suspend fun update(app: Context, requested: List<Pair<Int, WidgetKind>>?) {
        val manager = AppWidgetManager.getInstance(app) ?: return
        // Use the IDs supplied by Android immediately. While the launcher is
        // pinning, enumerating all bound instances can miss the new one.
        val widgets = requested ?: WidgetKind.entries.flatMap { kind ->
            manager.getAppWidgetIds(provider(app, kind)).map { id -> id to kind }
        }
        if (widgets.isEmpty()) return
        val art = try {
            check(privateStorageReady(app))
            val zone = ZoneId.systemDefault()
            val summary = Journal(SleepStore.open(app), zone).widgetSummary(LocalDate.now(zone))
            val localized = ContextCompat.getContextForLanguage(app)
            val dark = when (Appearance.theme(app)) {
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
                ThemeMode.SYSTEM -> app.resources.configuration.uiMode and
                    Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
            }
            WidgetArt(localized, summary, dark)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null // Replace stale numbers with a neutral tile until storage is available.
        }
        for ((id, kind) in widgets) {
            try {
                val intent = Intent(app, MainActivity::class.java).apply {
                    action = if (kind.history) HISTORY else STATS
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
                val tap = PendingIntent.getActivity(app, 0, intent, PendingIntent.FLAG_IMMUTABLE)
                val options = manager.getAppWidgetOptions(id)
                @Suppress("DEPRECATION")
                val reported = if (Build.VERSION.SDK_INT >= 31) {
                    options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
                        .orEmpty().map { WidgetSize(it.width, it.height) }
                } else emptyList()
                val sizes = widgetSizes(reported, kind.defaultSize,
                    options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH),
                    options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH),
                    options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT),
                    options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT))
                val screen = app.resources.displayMetrics
                fun tile(index: Int, compact: Boolean = false) = RemoteViews(app.packageName, R.layout.somna_widget).apply {
                    setOnClickPendingIntent(R.id.somna_widget, tap)
                    if (art != null) {
                        val pixels = if (compact) widgetPixels(sizes.items[index].width,
                            sizes.items[index].height, screen.density, budget = 80_000)
                        else sizes.pixels(index, screen.density, screen.widthPixels, screen.heightPixels)
                        setImageViewBitmap(R.id.somna_widget, art.render(kind, sizes.items[index], pixels))
                        setContentDescription(R.id.somna_widget, art.description(kind))
                    }
                }
                val views = when {
                    sizes.items.size == 1 -> tile(0)
                    Build.VERSION.SDK_INT >= 31 && sizes.exact -> RemoteViews(
                        sizes.items.mapIndexed { i, size -> SizeF(size.width, size.height) to tile(i) }.toMap())
                    else -> RemoteViews(tile(1), tile(0))
                }
                try {
                    manager.updateAppWidget(id, views)
                } catch (_: IllegalArgumentException) {
                    // Some hosts enforce a lower bitmap budget than the platform.
                    manager.updateAppWidget(id, tile(0, compact = true))
                }
            } catch (_: RuntimeException) {
                // A removed instance must not block updates to the remaining widgets.
            }
        }
    }
}
