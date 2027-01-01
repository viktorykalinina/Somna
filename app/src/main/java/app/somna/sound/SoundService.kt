package app.somna.sound

import android.Manifest
import android.app.AlarmManager
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.IntentFilter
import java.time.ZoneId
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.view.Display
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.somna.MainActivity
import app.somna.R
import app.somna.security.protectedRecord
import app.somna.watch.BackgroundWatch
import app.somna.watch.FRESH_REST
import app.somna.watch.WatchSync
import java.io.File
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

private const val START = "app.somna.sound.START"
private const val STOP = "app.somna.sound.STOP"
private const val CHANNEL = "night_sounds"
private const val AUTO = "app.somna.sound.AUTO"
private const val WAKE = "app.somna.sound.CHECK_WINDOW"
private const val DISMISSED = "app.somna.sound.NOTIFICATION_DISMISSED"
internal data class Capture(
    val start: Long = 0L, val message: Int? = null, val nextMinute: Int = -1,
    val awaitingRest: Boolean = false, val pausedForPhone: Boolean = false,
    val manualWaiting: Boolean = false
) {
    val waiting get() = nextMinute >= 0 || awaitingRest || pausedForPhone || manualWaiting
}

internal object NightSounds {
    private var archive: SoundArchive? = null
    val capture = MutableStateFlow(Capture())
    val activePlan = MutableStateFlow<RecordingPlan?>(null)
    private var blocked = false
    // The empty marker can be removed even when a full disk prevents a new
    // encrypted settings write. Never restore from the preference alone.
    private fun permit(context: Context) = RecordingPermit(File(context.noBackupFilesDir, "$SOUND_DIR.permit"))
    private fun settings(context: Context) = app.somna.security.privatePreferences(context, "somna.sounds")

    fun lastPlan(context: Context): RecordingPlan {
        val store = settings(context)
        val hasPlan = store.contains("$SOUND_DIR.auto") || store.contains("$SOUND_DIR.from") ||
            store.contains("$SOUND_DIR.until")
        val rest = if (store.contains("$SOUND_DIR.rest")) store.getBoolean("$SOUND_DIR.rest", false) else null
        return RecordingPlan(store.getLong("$SOUND_DIR.from", 1380).toInt(),
            store.getLong("$SOUND_DIR.until", 420).toInt(), restoreRestMode(rest, hasPlan))
    }

    // Consent belongs to this edition and this device. Only an open activity
    // can start the foreground service. Neither a worker nor an alarm creates it.
    fun restore(context: Context) {
        if (blocked || capture.value.start != 0L || capture.value.waiting) return
        try {
            if (permit(context).allowed(settings(context).getBoolean("$SOUND_DIR.auto", false))) {
                val plan = lastPlan(context)
                check(plan.valid)
                activePlan.value = plan
                start(context, automatic = true)
            }
        } catch (_: Exception) {
            capture.value = Capture(message = R.string.sound_storage)
        }
    }

    fun enable(context: Context, plan: RecordingPlan) {
        if (!plan.valid || !allowed(context)) {
            capture.value = Capture(message = R.string.sound_permissions)
            return
        }
        val saved = runCatching {
            permit(context).grant {
                settings(context).edit().putBoolean("$SOUND_DIR.auto", true)
                    .putBoolean("$SOUND_DIR.rest", plan.onRest)
                    .putLong("$SOUND_DIR.from", plan.from.toLong())
                    .putLong("$SOUND_DIR.until", plan.until.toLong()).commit()
            }
        }.getOrDefault(false)
        if (!saved) {
            capture.value = Capture(message = R.string.sound_storage)
            return
        }
        blocked = false
        activePlan.value = plan
        start(context, automatic = true)
    }

    // The confirmation belongs to the currently waiting schedule. Never
    // recreate a stopped service or accept a dialog from a previous session.
    fun switchToAllDay(context: Context, previous: RecordingPlan): Boolean {
        if (previous !== activePlan.value || previous.onRest || !capture.value.waiting ||
            blocked || !allowed(context)) return false
        val saved = runCatching {
            val prefs = settings(context)
            permit(context).allowed(prefs.getBoolean("$SOUND_DIR.auto", false)) &&
                prefs.edit().putBoolean("$SOUND_DIR.rest", true).commit()
        }.getOrDefault(false)
        if (saved) activePlan.value = previous.copy(onRest = true)
        return saved
    }

    fun disable(context: Context) {
        blocked = true
        activePlan.value = null
        val saved = runCatching {
            permit(context).revoke {
                settings(context).edit().putBoolean("$SOUND_DIR.auto", false).commit()
            }
        }.getOrDefault(false)
        // Keep the session busy until AudioRecord and the last snippet are closed.
        val previous = capture.value
        if (!saved) capture.value = Capture(start = previous.start, message = R.string.sound_storage)
        else if (previous.start == 0L) capture.value = Capture()
    }

    @Synchronized fun archive(context: Context): SoundArchive {
        val app = context.applicationContext
        return archive ?: SoundArchive(File(app.noBackupFilesDir, SOUND_DIR)) { name ->
            protectedRecord(app, "$SOUND_DIR/$name")
        }.also { archive = it }
    }

    fun allowed(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        return context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
            manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun start(context: Context, automatic: Boolean = false) {
        if (capture.value.start != 0L || capture.value.waiting || automatic != (activePlan.value != null)) return
        if (!allowed(context)) {
            capture.value = Capture(message = R.string.sound_permissions)
            return
        }
        try {
            context.startForegroundService(Intent(context, SoundService::class.java).setAction(if (automatic) AUTO else START))
        } catch (_: Exception) { capture.value = Capture(message = R.string.sound_unavailable) }
    }

    fun stop(context: Context) {
        if (activePlan.value != null) disable(context)
        context.stopService(Intent(context, SoundService::class.java))
    }
}

class SoundService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val timer = Runnable { update() }
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == DISMISSED) refreshNotification() else update()
        }
    }
    private var registered = false
    private val displays by lazy { checkNotNull(getSystemService(DisplayManager::class.java)) }
    private var lastDisplayState = Display.STATE_UNKNOWN
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) = onDisplayChanged(id)
        override fun onDisplayRemoved(id: Int) = onDisplayChanged(id)
        override fun onDisplayChanged(id: Int) {
            if (closed || id != Display.DEFAULT_DISPLAY) return
            val state = displayState()
            if (lastDisplayState == state) return
            lastDisplayState = state
            update()
        }
    }
    private val rest = RestCapture()
    private var watch: Job? = null
    @Volatile private var restDeadline = Long.MAX_VALUE
    private var alarm: PendingIntent? = null
    private var plan: RecordingPlan? = null
    private var closed = false
    private var started = false
    private var window: SoundWindow? = null
    private var task: CaptureRun? = null
    private var retryAfter = 0L
    private var exhausted: SoundWindow? = null
    private var current: Capture? = null

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            if (plan != null || NightSounds.activePlan.value != null) NightSounds.disable(this)
            shutdown()
        } else if (!started && !closed) {
            started = true
            try {
                val filter = IntentFilter(DISMISSED)
                when (intent?.action) {
                    AUTO -> {
                        val selected = checkNotNull(NightSounds.activePlan.value)
                        plan = selected
                        filter.addAction(Intent.ACTION_TIME_CHANGED)
                        filter.addAction(Intent.ACTION_TIMEZONE_CHANGED)
                        if (!selected.onRest) {
                            filter.addAction(WAKE)
                            alarm = PendingIntent.getBroadcast(this, 0, Intent(WAKE).setPackage(packageName),
                                PendingIntent.FLAG_IMMUTABLE)
                        }
                    }
                    START -> check(NightSounds.activePlan.value == null)
                    else -> { shutdown(); return START_NOT_STICKY }
                }
                filter.addAction(Intent.ACTION_SCREEN_OFF)
                filter.addAction(Intent.ACTION_SCREEN_ON)
                filter.addAction(Intent.ACTION_USER_PRESENT)
                ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
                registered = true
                displays.registerDisplayListener(displayListener, handler)
                lastDisplayState = displayState()
                if (plan != null) {
                    watch = CoroutineScope(Dispatchers.Main.immediate).launch {
                        launch {
                            NightSounds.activePlan.drop(1).collect { if (it != null) update() }
                        }
                        WatchSync.restUntil.drop(1).collect { update() }
                    }
                }
                update()
            } catch (_: Exception) {
                shutdown(R.string.sound_unavailable)
            }
        }
        return START_NOT_STICKY
    }

    // This broadcast is delivered only to the live service. A stale alarm
    // cannot restart recording after Stop, task removal, or process death.
    private fun update() {
        if (closed) return
        try {
            if (!NightSounds.allowed(this)) {
                shutdown(R.string.sound_permissions)
                return
            }
            val now = System.currentTimeMillis()
            val schedule = plan
            if (schedule == null) {
                // One explicit request covers only the next dark-screen session.
                // Its completion shuts the service down instead of rearming it.
                val dark = phoneState() == PhoneState.SCREEN_OFF
                if (task != null) {
                    if (!dark) task?.stop(SystemClock.elapsedRealtime())
                } else if (dark) {
                    begin(now, null)
                } else if (current?.manualWaiting != true) {
                    val waiting = Capture(manualWaiting = true)
                    foreground(waiting)
                    publish(waiting)
                }
                return
            }
            val requested = NightSounds.activePlan.value
            if (requested != schedule) {
                if (!schedule.onRest && requested == schedule.copy(onRest = true) && task == null) {
                    alarm?.let { getSystemService(AlarmManager::class.java)?.cancel(it) }
                    alarm = null
                    plan = requested
                    updateRest(now)
                } else shutdown()
                return
            }
            if (schedule.onRest) {
                updateRest(now)
                return
            }
            val zone = ZoneId.systemDefault()
            val next = schedule.nextWindow(now, zone, exhausted)
            val restart = if (next == window && retryAfter in (now + 1) until next.end) retryAfter else next.start
            val listening = next.canRecord(now, restart, phoneState())
            handler.removeCallbacks(timer)
            if (task != null) {
                if (window != next || !listening) task?.stop(SystemClock.elapsedRealtime())
                return
            }
            if (listening) {
                // The audio thread checks both elapsed time and the wall-clock
                // deadline on each pass, including after a device sleep.
                begin(now, next)
            } else if (now in next && now >= restart) {
                // The scheduled start has passed. Wait for screen-off or the end
                // of this window, never rearm an alarm in the past.
                alarm?.let { getSystemService(AlarmManager::class.java)?.cancel(it) }
                val paused = Capture(pausedForPhone = true)
                if (current != paused) {
                    foreground(paused)
                    publish(paused)
                }
                handler.postDelayed(timer, next.end - now)
            } else {
                val local = java.time.Instant.ofEpochMilli(restart).atZone(zone)
                val waiting = Capture(nextMinute = local.hour * 60 + local.minute)
                foreground(waiting)
                publish(waiting)
                handler.postDelayed(timer, restart - now)
                // The handler covers awake devices. An inexact wakeup is a
                // fallback for sleeping devices; it needs no exact-alarm access.
                getSystemService(AlarmManager::class.java)?.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP, restart, checkNotNull(alarm))
            }
        } catch (_: Exception) {
            shutdown(R.string.sound_unavailable)
        }
    }

    private fun displayState() = try {
        displays.getDisplay(Display.DEFAULT_DISPLAY)?.state ?: Display.STATE_UNKNOWN
    } catch (_: RuntimeException) {
        Display.STATE_UNKNOWN
    }

    private fun watchUntil(): Long {
        val watch = WatchSync.state.value
        return if (plan?.onRest == true && BackgroundWatch.enabled.value && watch.enabled && !watch.managed)
            WatchSync.restUntil.value else 0L
    }

    private fun phoneState(): PhoneState = try {
        val interactive = getSystemService(PowerManager::class.java)?.isInteractive
        val locked = if (interactive == true && plan?.onRest == true)
            getSystemService(KeyguardManager::class.java)?.isDeviceLocked else null
        val off = when (displayState()) {
            Display.STATE_UNKNOWN -> null
            Display.STATE_OFF -> true
            else -> false
        }
        PhoneState.resolve(interactive, locked, off)
    } catch (_: RuntimeException) {
        PhoneState.ACTIVE
    }

    // Waiting relies on system events, with no microphone or screen polling.
    private fun updateRest(now: Long) {
        handler.removeCallbacks(timer)
        val elapsed = SystemClock.elapsedRealtime()
        val phone = phoneState()
        val next = rest.evaluate(now, elapsed, phone, watchUntil())
        restDeadline = next.untilElapsed ?: 0L
        if (task != null) {
            if (!next.record) task?.stop(SystemClock.elapsedRealtime())
            return
        }
        if (next.record) {
            begin(now, null)
            return
        }
        val waiting = if (phone == PhoneState.ACTIVE) Capture(pausedForPhone = true)
            else Capture(awaitingRest = true)
        if (current != waiting) {
            foreground(waiting)
            publish(waiting)
        }
        next.retryElapsed?.let { handler.postDelayed(timer, it - elapsed) }
    }

    private fun publish(value: Capture) {
        NightSounds.capture.value = value
        current = NightSounds.capture.value
    }

    private fun begin(now: Long, period: SoundWindow?) {
        val run = CaptureRun(SystemClock.elapsedRealtime(), automatic = plan != null)
        alarm?.let { getSystemService(AlarmManager::class.java)?.cancel(it) }
        val listening = Capture(now)
        foreground(listening)
        val playback = PlaybackMonitor(checkNotNull(getSystemService(AudioManager::class.java)))
        playback.start(handler)
        task = run
        window = period
        publish(listening)
        thread(name = "Somna sound") {
            val message = runCatching { record(now, period, run, playback.mask) }.getOrDefault(R.string.sound_unavailable)
            handler.post {
                playback.close()
                task = null
                if (closed) {
                    val state = NightSounds.capture.value
                    if (state.start == now) {
                        val error = state.message ?: message?.takeIf { it == R.string.sound_storage }
                        NightSounds.capture.value = Capture(message = error)
                    }
                    return@post
                }
                when {
                    plan?.onRest == true -> {
                        if (message == R.string.sound_unavailable && NightSounds.allowed(this)) {
                            rest.interrupted(SystemClock.elapsedRealtime())
                            update()
                        } else if (message != null && message != R.string.sound_time_limit) {
                            shutdown(message)
                        } else update()
                    }
                    period == null -> shutdown(message)
                    message == R.string.sound_time_limit -> {
                        exhausted = period
                        update()
                    }
                    message == R.string.sound_unavailable && NightSounds.allowed(this) -> {
                        // Another app can temporarily silence our stream during a call.
                        retryAfter = System.currentTimeMillis() + 5 * 60_000L
                        if (retryAfter >= period.end) exhausted = period
                        update()
                    }
                    message != null -> shutdown(message)
                    else -> update()
                }
            }
        }
    }

    // Dismissing a card never starts the microphone or creates a new service.
    // Only a running, authorized session may restore its visible Stop control.
    private fun refreshNotification() {
        val value = current ?: return
        if (closed || plan != NightSounds.activePlan.value) return
        try {
            if (NightSounds.allowed(this)) foreground(value) else shutdown(R.string.sound_permissions)
        } catch (_: Exception) {
            shutdown(R.string.sound_unavailable)
        }
    }

    private fun foreground(value: Capture) {
        val localized = ContextCompat.getContextForLanguage(this)
        val manager = checkNotNull(getSystemService(NotificationManager::class.java))
        manager.createNotificationChannel(NotificationChannel(CHANNEL,
            localized.getString(R.string.sound_title), NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 0, Intent(this, SoundService::class.java).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val dismissed = PendingIntent.getBroadcast(this, 0, Intent(DISMISSED).setPackage(packageName),
            PendingIntent.FLAG_IMMUTABLE)
        val waiting = value.waiting
        val title = when {
            value.manualWaiting -> R.string.sound_manual_title
            waiting -> R.string.sound_auto
            else -> R.string.sound_listening
        }
        val body = when {
            value.manualWaiting -> localized.getString(R.string.sound_manual_waiting)
            value.pausedForPhone -> localized.getString(R.string.sound_phone_active)
            value.awaitingRest -> localized.getString(R.string.sound_rest_waiting)
            waiting -> localized.getString(R.string.sound_waiting, clockLabel(value.nextMinute))
            plan != null -> localized.getString(R.string.sound_auto_stop)
            else -> localized.getString(R.string.sound_notification)
        }
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_record)
            .setContentTitle(localized.getString(title))
            .setContentText(body)
            .setContentIntent(open).setDeleteIntent(dismissed)
            .setOnlyAlertOnce(true).setWhen(if (waiting) System.currentTimeMillis() else value.start)
            .setOngoing(true).setSilent(true).setUsesChronometer(!waiting).setShowWhen(!waiting)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(R.drawable.ic_record, localized.getString(R.string.sound_stop), stop).build()
        ServiceCompat.startForeground(this, 1841, notification,
            if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
    }

    private fun shutdown(message: Int? = null) {
        if (closed) return
        closed = true
        task?.stop(SystemClock.elapsedRealtime())
        handler.removeCallbacks(timer)
        watch?.cancel()
        if (registered) {
            runCatching { unregisterReceiver(receiver) }
            runCatching { displays.unregisterDisplayListener(displayListener) }
        }
        alarm?.let { runCatching { getSystemService(AlarmManager::class.java)?.cancel(it) } }
        if (task == null && (NightSounds.capture.value === current || message != null)) {
            NightSounds.capture.value = Capture(message = message)
        } else if (message != null) {
            NightSounds.capture.value = NightSounds.capture.value.copy(message = message)
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        shutdown()
        super.onDestroy()
    }

    private fun record(session: Long, period: SoundWindow?, run: CaptureRun, alerts: AlertMask): Int? {
        // Recheck at open and at every completed frame, independently of main
        // thread broadcasts. A manual run never has a watch exception.
        fun phoneAllowsRecording(): Boolean {
            val phone = phoneState()
            if (phone != PhoneState.LOCKED) return phone == PhoneState.SCREEN_OFF
            return phone.allowsAutoRecording(watchUntil() - System.currentTimeMillis() in 1L..FRESH_REST)
        }
        fun permittedTime() = !run.stopped && SystemClock.elapsedRealtime() < restDeadline &&
            (period == null || System.currentTimeMillis() in period)
        if (!permittedTime() || !phoneAllowsRecording()) return null
        val archive = NightSounds.archive(this)
        if (runCatching { archive.read() }.isFailure) return R.string.sound_storage
        if (!permittedTime()) return null
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            return R.string.sound_permissions
        val manager = checkNotNull(getSystemService(AudioManager::class.java))
        val size = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (size <= 0 || manager.isMicrophoneMute) return R.string.sound_unavailable
        val recorder = AudioRecord(MediaRecorder.AudioSource.MIC, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(size, SAMPLE_RATE * 4))
        val writer = SessionClips(archive, session, run)
        val detector = FilteredInput(alerts, writer::submit)
        val samples = ShortArray(FRAME_SIZE)
        var message: Int? = null
        try {
            check(recorder.state == AudioRecord.STATE_INITIALIZED)
            if (!permittedTime() || !phoneAllowsRecording()) return null
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            val started = SystemClock.elapsedRealtime()
            var filled = 0
            var lastFrame = started
            var checked = started
            while (!writer.failed && permittedTime()) {
                val now = SystemClock.elapsedRealtime()
                writer.advance(now)
                if (now - started >= MAX_SESSION_MS) {
                    message = R.string.sound_time_limit
                    break
                }
                if (now - checked >= 1_000) {
                    // A stalled stream may have no complete frames to check.
                    if (!phoneAllowsRecording()) break
                    check(NightSounds.allowed(this) && !manager.isMicrophoneMute)
                    check(Build.VERSION.SDK_INT < 29 || recorder.activeRecordingConfiguration?.isClientSilenced != true)
                    checked = now
                }
                val n = recorder.read(samples, filled, FRAME_SIZE - filled, AudioRecord.READ_NON_BLOCKING)
                check(n >= 0 && now - lastFrame < 5_000)
                filled += n
                if (filled < FRAME_SIZE) {
                    Thread.sleep(30)
                    continue
                }
                if (!permittedTime() || !phoneAllowsRecording()) break
                detector.frame(samples, System.currentTimeMillis() - 100, SystemClock.elapsedRealtime())
                filled = 0
                lastFrame = now
            }
        } catch (_: Exception) {
            message = R.string.sound_unavailable
        } finally {
            val elapsed = SystemClock.elapsedRealtime()
            run.stop(elapsed)
            val finished = System.currentTimeMillis()
            val wakeZone = ZoneId.systemDefault()
            samples.fill(0)
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
            try {
                detector.finish()
            } finally {
                if (runCatching { writer.finish(elapsed, finished, wakeZone) }.isFailure)
                    message = R.string.sound_storage
            }
        }
        return if (writer.failed) R.string.sound_storage else message
    }
}
