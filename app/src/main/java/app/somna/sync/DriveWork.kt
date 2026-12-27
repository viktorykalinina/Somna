package app.somna.sync

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.OneTimeWorkRequest
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import app.somna.network.SyncNetwork
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Jobs contain no data. Each execution reads the most recent local snapshot. */
internal class DriveWork(
    private val once: String,
    private val periodic: String,
    private val worker: Class<out ListenableWorker>,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun request() = OneTimeWorkRequest.Builder(worker).setConstraints(SyncNetwork.constraints)

    fun schedule(context: Context) {
        val manager = WorkManager.getInstance(context)
        val check = PeriodicWorkRequest.Builder(worker, 1, TimeUnit.HOURS)
            .setInitialDelay(1, TimeUnit.HOURS).setConstraints(SyncNetwork.constraints).build()
        manager.enqueueUniquePeriodicWork(periodic, ExistingPeriodicWorkPolicy.UPDATE, check)

        // Migrate existing CONNECTED jobs in place. A job already running is
        // independently guarded at the HTTP and authorization boundaries.
        scope.launch {
            try {
                manager.getWorkInfosForUniqueWorkFlow(once).first().forEach { info ->
                    if (!info.state.isFinished && info.constraints.requiredNetworkType !=
                        SyncNetwork.constraints.requiredNetworkType) {
                        manager.updateWork(request().setId(info.id).build()).get()
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A concurrent replacement may have removed this ID. Keep the
                // newer request, or recover the missing refresh if none remains.
                manager.enqueueUniqueWork(once, ExistingWorkPolicy.KEEP, request().build())
            }
        }
    }

    // Replace a waiting retry on reconnection to avoid waiting out its backoff.
    fun enqueue(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(once, ExistingWorkPolicy.REPLACE, request().build())
    }

    fun disconnect(context: Context) {
        WorkManager.getInstance(context).apply {
            cancelUniqueWork(once)
            cancelUniqueWork(periodic)
        }
    }
}
