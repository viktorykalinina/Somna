package app.somna.sound

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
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
                NightSounds.archive(applicationContext).read()
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Result.retry()
        }
    }

    companion object {
        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "sound-retention", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<SoundCleanup>(1, TimeUnit.HOURS).build()
            )
        }
    }
}
