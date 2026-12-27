package app.somna.document

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import app.somna.network.SyncNetwork
import java.util.UUID
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

// The worker reads the latest persisted snapshot, so queued requests can be
// coalesced. Once a worker has started, reserve one successor for newer edits,
// including the window between doWork returning and WorkManager committing it.
internal class FileWork(private val name: String) {
    private var started: UUID? = null
    private var followed: UUID? = null

    @Synchronized
    fun started(id: UUID) {
        started = id
    }

    @Synchronized
    fun policy(): ExistingWorkPolicy {
        if (started == followed) return ExistingWorkPolicy.KEEP
        followed = started
        return ExistingWorkPolicy.APPEND_OR_REPLACE
    }

    @Synchronized
    fun enqueue(context: Context, local: Boolean, request: OneTimeWorkRequest.Builder) {
        if (!local) request.setConstraints(SyncNetwork.constraints)
        WorkManager.getInstance(context).enqueueUniqueWork(name, policy(), request.build())
    }

    @Synchronized
    fun cancel(context: Context) {
        started = null
        followed = null
        WorkManager.getInstance(context).cancelUniqueWork(name)
    }
}

// Recheck immediately before each provider operation, even after a long merge.
// Writing and closing a stream form one non-suspending operation. A network
// change can stop verification but never cancels a stream halfway through.
internal suspend fun <T> withFileAccess(
    context: Context,
    local: Boolean,
    block: suspend (checkAccess: () -> Unit) -> T
): T {
    suspend fun run(): T {
        val coroutine = currentCoroutineContext()
        fun check() {
            coroutine.ensureActive()
            if (!local) SyncNetwork.requireAllowed(context)
        }
        check()
        return block(::check)
    }
    return if (local) run() else SyncNetwork.guarded(context) { run() }
}
