package app.somna.sound

import java.util.concurrent.CompletableFuture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor

/** Keep the microphone loop responsive during codec and encrypted disk I/O.
 * The recorder is the only producer. At most one emitted clip is in flight.
 */
internal class ClipWriter(private val save: (Snippet) -> Unit) {
    private var pending: CompletableFuture<Void>? = null
    @Volatile var failed = false
        private set

    fun submit(clip: Snippet) {
        checkpoint { try { save(clip) } finally { clip.pcm.fill(0) } }
        if (failed) clip.pcm.fill(0)
    }

    // Serialize the transition into the permanent index with the audio writes.
    fun checkpoint(action: () -> Unit) {
        drain()
        if (failed) return
        pending = CompletableFuture.runAsync({
            try { action() } catch (_: Exception) { failed = true }
        }, Dispatchers.IO.asExecutor())
    }

    fun drain() {
        pending?.join()
        pending = null
    }
}
