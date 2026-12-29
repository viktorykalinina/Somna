package app.somna.sound

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.somna.security.privatePreferences
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Best-effort physical cleanup. The archive enforces the cutoff on every access. */
class SoundCleanup(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork() = withContext(Dispatchers.IO) {
        try {
            if (File(applicationContext.noBackupFilesDir, SOUND_DIR).exists()) {
                val archive = NightSounds.archive(applicationContext)
                val catalog = archive.read()
                if (catalog.clips.isNotEmpty() && NightSounds.capture.value.start == 0L) {
                    val settings = privatePreferences(applicationContext, "somna.sounds")
                    val key = "$SOUND_DIR.pack-v1"
                    val cursor = settings.getString(key, "").orEmpty()
                    if (cursor != COMPLETE) {
                        val next = archive.compactLegacy(cursor) {
                            !isStopped && NightSounds.capture.value.start == 0L
                        }
                        check(settings.edit().putString(key, next ?: COMPLETE).commit())
                    }
                }
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Result.retry()
        }
    }

    companion object {
        private const val COMPLETE = "done"

        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "sound-retention", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<SoundCleanup>(1, TimeUnit.HOURS).build()
            )
        }
    }
}
