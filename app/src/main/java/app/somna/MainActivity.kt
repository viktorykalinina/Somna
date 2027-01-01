package app.somna

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import app.somna.sharing.InviteLink
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatDelegate
import androidx.lifecycle.lifecycleScope
import app.somna.data.SleepStore
import app.somna.document.DocumentSync
import app.somna.network.SyncNetwork
import app.somna.progressfile.ProgressFiles
import app.somna.security.preparePreferences
import app.somna.sharing.SharingSync
import app.somna.sync.GoogleSync
import app.somna.tracking.ScreenTracker
import app.somna.tracking.TrackingStatus
import app.somna.ui.Somna
import app.somna.widget.SleepWidgets
import app.somna.watch.WatchSync
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal suspend fun privateStorageReady(context: Context): Boolean =
    (context.applicationContext as SomnaApplication).prepare()

class SomnaApplication : Application() {
    private val startup = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var ready = false

    override fun onCreate() {
        super.onCreate()
        scope.launch { prepare() }
    }

    // No background transfer may start before all saved recipients and revocations are read.
    internal suspend fun prepare(): Boolean = withContext(Dispatchers.IO) {
        startup.withLock {
            if (ready) return@withLock true
            try {
                preparePreferences(this@SomnaApplication)
                val mode = Appearance.theme(this@SomnaApplication).mode
                withContext(Dispatchers.Main.immediate) { AppCompatDelegate.setDefaultNightMode(mode) }
                startServices()
                ready = true
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        SleepWidgets.refresh(this)
    }

    private fun startServices() {
        app.somna.data.TravelClock.observe(this)
        WatchSync.init(this)
        app.somna.reminder.Reminders.init(this)
        GoogleSync.init(this)
        DocumentSync.init(this)
        ScreenTracker.schedule(this)
        app.somna.sound.SoundCleanup.schedule(this)
        SharingSync.init(this)
        ProgressFiles.init(this)
        SyncNetwork.observe(this) {
            GoogleSync.refresh(this)
            DocumentSync.refresh(this)
            SharingSync.refresh(this)
            ProgressFiles.refresh(this)
        }
    }
}

// Keep the invitation in memory across rotation. Never act on a deep link without consent.
class PendingInvite : ViewModel() {
    val id = MutableStateFlow<String?>(null)
}

class MainActivity : SomnaActivity() {
    private val invitation by viewModels<PendingInvite>()
    private val status = MutableStateFlow<TrackingStatus?>(null)
    private val widgetTarget = MutableStateFlow<Int?>(null)
    private val failed = MutableStateFlow(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) readDestination(intent)
        SleepWidgets.refresh(this)
        setContent { Somna(status, failed, ::refresh, widgetTarget, invitation.id) { invitation.id.value = null } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readDestination(intent)
    }

    private fun readDestination(intent: Intent) {
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        when (intent.action) {
            SleepWidgets.HISTORY -> widgetTarget.value = 0
            SleepWidgets.STATS -> widgetTarget.value = 1
            app.somna.reminder.Reminders.REVIEW, app.somna.reminder.Reminders.CHECK_IN -> {
                app.somna.reminder.Reminders.cancel(this)
                widgetTarget.value = if (intent.action == app.somna.reminder.Reminders.REVIEW) 3 else 4
            }
        }
        if (intent.action != Intent.ACTION_VIEW) return
        val link = intent.dataString ?: return
        if (!link.startsWith("somna://invite/")) return
        InviteLink.parse(link)?.let { invitation.id.value = it }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onPause() {
        app.somna.reminder.Reminders.paused()
        WatchSync.pause()
        super.onPause()
    }

    private fun refresh() {
        lifecycleScope.launch {
            failed.value = false
            try {
                check(privateStorageReady(applicationContext))
                SleepStore.open(applicationContext)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed.value = true
                return@launch
            }
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                app.somna.sound.NightSounds.restore(this@MainActivity)
                WatchSync.refresh(applicationContext)
                app.somna.reminder.Reminders.opened(applicationContext)
            }
            status.value = ScreenTracker.refresh(applicationContext)
            GoogleSync.refresh(applicationContext)
            DocumentSync.refresh(applicationContext)
            SharingSync.refresh(applicationContext)
            ProgressFiles.refresh(applicationContext)
        }
    }
}
