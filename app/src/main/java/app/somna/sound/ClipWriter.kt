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
        drain()
        if (failed) {
            clip.pcm.fill(0)
            return
        }
        pending = CompletableFuture.runAsync({
            try {
                save(clip)
            } catch (_: Exception) {
                failed = true
            } finally { clip.pcm.fill(0) }
        }, Dispatchers.IO.asExecutor())
    }

    fun drain() {
        pending?.join()
        pending = null
    }
}
