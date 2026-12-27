package app.somna.sound

import android.Manifest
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
private const val LIMIT = 12 * 60 * 60 * 1000L
internal data class Capture(val start: Long = 0L, val message: Int? = null)

internal object NightSounds {
    private var archive: SoundArchive? = null
    val capture = MutableStateFlow(Capture())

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

    fun start(context: Context) {
        if (!allowed(context)) {
            capture.value = Capture(message = R.string.sound_permissions)
            return
        }
        try {
            context.startForegroundService(Intent(context, SoundService::class.java).setAction(START))
        } catch (_: Exception) { capture.value = Capture(message = R.string.sound_unavailable) }
    }

    fun stop(context: Context) {
        context.stopService(Intent(context, SoundService::class.java))
    }
}

// Only START from the visible consent flow starts the mic. Never restart on
// process death, task removal, notification tap or a null redelivered intent.
class SoundService : Service() {
    @Volatile private var stopping = false
    private var running = false

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != START) {
            stopping = true
            if (!running) stopSelf()
            return START_NOT_STICKY
        }
        if (running || NightSounds.capture.value.start != 0L) return START_NOT_STICKY
        try {
            foreground()
            check(NightSounds.allowed(this))
            val start = System.currentTimeMillis()
            NightSounds.capture.value = Capture(start)
            running = true
            thread(name = "Somna sound") {
                val message = runCatching { record(start) }.getOrDefault(R.string.sound_unavailable)
                Handler(Looper.getMainLooper()).post {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    NightSounds.capture.value = Capture(message = message)
                }
            }
        } catch (_: Exception) {
            NightSounds.capture.value = Capture(message = R.string.sound_unavailable)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun foreground() {
        val localized = ContextCompat.getContextForLanguage(this)
        val manager = checkNotNull(getSystemService(NotificationManager::class.java))
        manager.createNotificationChannel(NotificationChannel(CHANNEL,
            localized.getString(R.string.sound_title), NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 0, Intent(this, SoundService::class.java).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_record)
            .setContentTitle(localized.getString(R.string.sound_listening))
            .setContentText(localized.getString(R.string.sound_notification))
            .setContentIntent(open).setDeleteIntent(stop)
            .setOngoing(true).setSilent(true).setUsesChronometer(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(R.drawable.ic_record, localized.getString(R.string.sound_stop), stop).build()
        ServiceCompat.startForeground(this, 1841, notification,
            if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
    }

    override fun onDestroy() {
        stopping = true
        super.onDestroy()
    }

    private fun record(session: Long): Int? {
        val archive = NightSounds.archive(this)
        if (runCatching { archive.read() }.isFailure) return R.string.sound_storage
        if (stopping) return null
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
            if (stopping) return null
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            val started = SystemClock.elapsedRealtime()
            var filled = 0
            var lastFrame = started
            var checked = started
            while (!stopping && !storageError) {
                val now = SystemClock.elapsedRealtime()
                if (now - started >= LIMIT) {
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
