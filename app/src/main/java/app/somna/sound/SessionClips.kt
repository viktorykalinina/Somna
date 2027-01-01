package app.somna.sound

import java.time.ZoneId
import java.util.concurrent.atomic.AtomicLong

internal const val MIN_AUTO_PAUSE_MS = 15 * 60_000L

/** Measure a single recording pause on the monotonic clock. Closing the audio
 * stream, compressing a clip and writing the encrypted index do not extend it. */
internal class CaptureRun(private val started: Long, val automatic: Boolean) {
    private val stopAt = AtomicLong(Long.MAX_VALUE)
    val stopped get() = stopAt.get() != Long.MAX_VALUE

    fun stop(elapsed: Long) {
        stopAt.compareAndSet(Long.MAX_VALUE, elapsed)
    }

    fun qualifies(elapsed: Long) =
        !automatic || minOf(elapsed, stopAt.get()) - started >= MIN_AUTO_PAUSE_MS
}

/** Only the ordered writer accesses published until drain completes. A quiet
 * stretch also advances the pause, even if no new snippet is emitted. */
internal class SessionClips(
    private val archive: SoundArchive, private val session: Long, private val run: CaptureRun,
) {
    private var published = !run.automatic
    private var queued = published
    private val writer = ClipWriter {
        if (published) archive.add(session, it) else archive.stage(session, it)
    }
    val failed get() = writer.failed
    fun submit(clip: Snippet) = writer.submit(clip)
    fun drain() = writer.drain()

    fun advance(elapsed: Long) {
        if (queued || !run.qualifies(elapsed)) return
        queued = true
        writer.checkpoint {
            archive.resolvePending(session, keep = true)
            published = true
        }
    }

    fun finish(elapsed: Long, wallEnd: Long, zone: ZoneId) {
        run.stop(elapsed)
        advance(elapsed)
        drain()
        // A failed writer may still have successfully staged earlier clips.
        if (!published) archive.resolvePending(session, keep = run.qualifies(elapsed))
        if (run.qualifies(elapsed)) archive.end(session, wallEnd, zone)
    }
}
