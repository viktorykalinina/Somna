package app.somna.sound

import android.Manifest
import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.IntentFilter
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicBoolean
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.somna.MainActivity
import app.somna.R
import app.somna.security.protectedRecord
import java.io.File
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableStateFlow

private const val START = "app.somna.sound.START"
private const val STOP = "app.somna.sound.STOP"
private const val CHANNEL = "night_sounds"
private const val AUTO = "app.somna.sound.AUTO"
private const val WAKE = "app.somna.sound.CHECK_WINDOW"
internal data class Capture(val start: Long = 0L, val message: Int? = null, val nextMinute: Int = -1) {
    val waiting get() = nextMinute >= 0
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
        return RecordingPlan(store.getLong("$SOUND_DIR.from", 1380).toInt(),
            store.getLong("$SOUND_DIR.until", 420).toInt())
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
        override fun onReceive(context: Context, intent: Intent) { update() }
    }
    private var alarm: PendingIntent? = null
    private var plan: RecordingPlan? = null
    private var closed = false
    private var started = false
    private var window: SoundWindow? = null
    private var task: AtomicBoolean? = null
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
                when (intent?.action) {
                    AUTO -> {
                        plan = checkNotNull(NightSounds.activePlan.value)
                        ContextCompat.registerReceiver(this, receiver, IntentFilter(WAKE).apply {
                            addAction(Intent.ACTION_TIME_CHANGED)
                            addAction(Intent.ACTION_TIMEZONE_CHANGED)
                        }, ContextCompat.RECEIVER_NOT_EXPORTED)
                        alarm = PendingIntent.getBroadcast(this, 0, Intent(WAKE).setPackage(packageName),
                            PendingIntent.FLAG_IMMUTABLE)
                    }
                    START -> check(NightSounds.activePlan.value == null)
                    else -> { shutdown(); return START_NOT_STICKY }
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
                begin(now, null)
                return
            }
            if (NightSounds.activePlan.value != schedule) {
                shutdown()
                return
            }
            val zone = ZoneId.systemDefault()
            val next = schedule.nextWindow(now, zone, exhausted)
            val restart = if (next == window && retryAfter in (now + 1) until next.end) retryAfter else next.start
            val listening = now in next && now >= restart
            handler.removeCallbacks(timer)
            if (task != null) {
                if (window != next || !listening) task?.set(true)
                return
            }
            if (listening) {
                // The audio thread checks both elapsed time and the wall-clock
                // deadline on each pass, including after a device sleep.
                begin(now, next)
            } else {
                val local = java.time.Instant.ofEpochMilli(restart).atZone(zone)
                val waiting = Capture(nextMinute = local.hour * 60 + local.minute)
                foreground(waiting.nextMinute)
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

    private fun publish(value: Capture) {
        NightSounds.capture.value = value
        current = NightSounds.capture.value
    }

    private fun begin(now: Long, period: SoundWindow?) {
        alarm?.let { getSystemService(AlarmManager::class.java)?.cancel(it) }
        foreground(null)
        val stopped = AtomicBoolean(false)
        task = stopped
        window = period
        publish(Capture(now))
        thread(name = "Somna sound") {
            val message = runCatching { record(now, period, stopped) }.getOrDefault(R.string.sound_unavailable)
            handler.post {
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

    private fun foreground(waitUntil: Int?) {
        val localized = ContextCompat.getContextForLanguage(this)
        val manager = checkNotNull(getSystemService(NotificationManager::class.java))
        manager.createNotificationChannel(NotificationChannel(CHANNEL,
            localized.getString(R.string.sound_title), NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 0, Intent(this, SoundService::class.java).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val waiting = waitUntil != null
        val title = if (waiting) R.string.sound_auto else R.string.sound_listening
        val body = when {
            waitUntil != null -> localized.getString(R.string.sound_waiting, clockLabel(waitUntil))
            plan != null -> localized.getString(R.string.sound_auto_stop)
            else -> localized.getString(R.string.sound_notification)
        }
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_record)
            .setContentTitle(localized.getString(title))
            .setContentText(body)
            .setContentIntent(open).setDeleteIntent(stop)
            .setOngoing(true).setSilent(true).setUsesChronometer(!waiting).setShowWhen(!waiting)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(R.drawable.ic_record, localized.getString(R.string.sound_stop), stop).build()
        ServiceCompat.startForeground(this, 1841, notification,
            if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
    }

    private fun shutdown(message: Int? = null) {
        if (closed) return
        closed = true
        task?.set(true)
        handler.removeCallbacks(timer)
        alarm?.let {
            runCatching { getSystemService(AlarmManager::class.java)?.cancel(it) }
            runCatching { unregisterReceiver(receiver) }
        }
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

    private fun record(session: Long, period: SoundWindow?, stopped: AtomicBoolean): Int? {
        val archive = NightSounds.archive(this)
        if (runCatching { archive.read() }.isFailure) return R.string.sound_storage
        if (stopped.get() || (period != null && System.currentTimeMillis() !in period)) return null
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            return R.string.sound_permissions
        val manager = checkNotNull(getSystemService(AudioManager::class.java))
        val size = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (size <= 0 || manager.isMicrophoneMute) return R.string.sound_unavailable
        val recorder = AudioRecord(MediaRecorder.AudioSource.MIC, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(size, SAMPLE_RATE * 4))
        var storageError = false
        val detector = SoundDetector { clip ->
            try {
                archive.add(session, clip)
            } catch (_: Exception) {
                storageError = true
            } finally { clip.pcm.fill(0) }
        }
        val samples = ShortArray(FRAME_SIZE)
        var message: Int? = null
        try {
            check(recorder.state == AudioRecord.STATE_INITIALIZED)
            if (stopped.get() || (period != null && System.currentTimeMillis() !in period)) return null
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            val started = SystemClock.elapsedRealtime()
            var filled = 0
            var lastFrame = started
            var checked = started
            while (!stopped.get() && !storageError) {
                val now = SystemClock.elapsedRealtime()
                if (period != null && System.currentTimeMillis() !in period) break
                if (now - started >= MAX_SESSION_MS) {
                    message = R.string.sound_time_limit
                    break
                }
                if (now - checked >= 1_000) {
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
                detector.frame(samples, System.currentTimeMillis() - 100)
                filled = 0
                lastFrame = now
            }
        } catch (_: Exception) {
            message = R.string.sound_unavailable
        } finally {
            samples.fill(0)
            runCatching { recorder.stop() }
            recorder.release()
            if (!storageError) detector.finish()
            if (runCatching { archive.end(session) }.isFailure) storageError = true
        }
        return if (storageError) R.string.sound_storage else message
    }
}
