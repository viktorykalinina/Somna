package app.somna.sound

import app.somna.security.ProtectedRecord
import java.io.File
import java.io.IOException
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// Never open or prune a different archive with an incompatible index.
internal const val SOUND_DIR = "sound-basic"

// A single writer for the index and audio. Publish the new encrypted blob
// first, then atomically replace the encrypted index. Clean orphans only
// after authenticating the index. No plaintext audio ever goes to disk.
internal class SoundArchive(
    private val directory: File,
    private val record: (String) -> ProtectedRecord,
    private val now: () -> Long
) {
    constructor(directory: File, record: (String) -> ProtectedRecord) :
        this(directory, record, System::currentTimeMillis)

    val state = MutableStateFlow<SoundCatalog?>(null)

    // Only reuse a verified index between consecutive successful appends in one session.
    private var appending: Pair<Long, SoundCatalog>? = null

    // Only the encrypted audio is staged on disk. Until the pause qualifies,
    // its metadata lives here and a process restart makes these files orphans.
    private val pending = mutableListOf<SoundClip>()

    private fun publish(source: SoundCatalog, write: Boolean = true, scan: Boolean = true): SoundCatalog {
        val catalog = source.recent(now())
        if (write || catalog != source) {
            record("index").write(Json.encodeToString(catalog).toByteArray())
        }
        state.value = catalog
        if (scan || catalog.clips.size != source.clips.size) {
            val keep = catalog.clips.mapTo(hashSetOf("index")) { it.id }
            pending.mapTo(keep) { it.id }
            val files = directory.listFiles() ?: error("Local sound folder unavailable")
            deleteFiles(files.filter { it.name.substringBefore(".sealed") !in keep })
        }
        return catalog
    }

    // Retry orphan cleanup on every read, even if the index no longer needs writing.
    // One blocked file must not keep the rest of the expired audio on disk.
    private fun deleteFiles(files: List<File>) {
        var incomplete = false
        for (file in files) {
            try {
                if (!file.delete() && file.exists()) incomplete = true
            } catch (_: SecurityException) {
                incomplete = true
            }
        }
        if (incomplete) throw IOException("Sound cleanup incomplete")
    }

    @Synchronized fun read(): SoundCatalog {
        appending = null
        check(directory.isDirectory || directory.mkdirs())
        val catalog = record("index").open(
            decode = { Json.decodeFromString<SoundCatalog>(it.decodeToString()) },
            legacy = { null }, clearLegacy = {}, empty = { SoundCatalog() }
        )
        for (clip in catalog.clips) {
            require(UUID.fromString(clip.id).toString() == clip.id)
            require(clip.durationMs in 1..15_000 && clip.activeMs in 1..clip.durationMs)
        }
        // Before 1.9.3 the encrypted index had only instants. Pin their local
        // presentation once using the rules at the original recording times.
        val anchored = catalog.withOffsets(ZoneId.systemDefault())
        return publish(anchored, write = anchored !== catalog)
    }

    private fun clipFiles(id: String) =
        listOf("", ".bak", ".new").map { File(directory, "$id.sealed$it") }

    private fun store(session: Long, snippet: Snippet): SoundClip {
        val id = UUID.randomUUID().toString()
        val clip = SoundClip(id, snippet.start, snippet.durationMs, snippet.activeMs,
            startOffset = snippet.startOffset, endOffset = snippet.startOffset,
            session = session, hint = snippet.hint)
        val bytes = ClipAudio.encode(snippet.pcm)
        try {
            record(id).write(bytes)
        } catch (e: Exception) {
            runCatching { deleteFiles(clipFiles(id)) }.exceptionOrNull()?.let(e::addSuppressed)
            throw e
        } finally { bytes.fill(0) }
        return clip
    }

    @Synchronized fun add(session: Long, snippet: Snippet): SoundCatalog {
        val catalog = appending?.takeIf { it.first == session }?.second ?: read()
        appending = null
        val clip = store(session, snippet)
        return publish(catalog.copy(clips = listOf(clip) + catalog.clips), scan = false)
            .also { appending = session to it }
    }

    @Synchronized fun stage(session: Long, snippet: Snippet) {
        check(pending.isEmpty() || pending.first().session == session)
        if (state.value == null) read()
        pending += store(session, snippet)
    }

    @Synchronized fun resolvePending(session: Long, keep: Boolean) {
        if (pending.firstOrNull()?.session != session) return
        if (!keep) {
            val files = pending.flatMap { clipFiles(it.id) }
            pending.clear()
            deleteFiles(files)
            return
        }

        try {
            val catalog = read()
            val clips = pending.toList()
            pending.clear()
            appending = session to publish(catalog.copy(clips = clips + catalog.clips), scan = false)
        } catch (e: Exception) {
            // Replacement may have succeeded before verification failed. Only
            // a fresh, authenticated index can tell us which files to discard.
            pending.clear()
            runCatching { read() }.exceptionOrNull()?.let(e::addSuppressed)
            throw e
        }
    }

    private val SoundClip.sampleCount get() = (durationMs * SAMPLE_RATE / 1000).toInt()

    // Run after read() has authenticated the index and pruned expired clips.
    // A stable UUID cursor survives restarts, changed labels and deleted clips.
    // Stop on concurrent edits and release the archive lock between files.
    fun compactLegacy(after: String, limit: Int = 32, idle: () -> Boolean): String? {
        val snapshot = checkNotNull(state.value)
        var cursor = after
        var remaining = limit
        for (clip in snapshot.clips.filter { it.id > after }.sortedBy { it.id }) {
            synchronized(this) {
                if (remaining == 0 || !idle() || state.value !== snapshot) return cursor
                cursor = clip.id
                if (clip.keepForever || !clip.pastRetention(now())) {
                    try {
                        if (pack(clip)) remaining--
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Keep going even if decryption or atomic replacement fails.
                        // An unreadable file still counts toward the I/O budget.
                        remaining--
                    }
                }
            }
        }
        return null
    }

    private fun pack(clip: SoundClip): Boolean {
        val size = clip.sampleCount * 2
        val file = File(directory, "${clip.id}.sealed")
        // A compact file including its seal is shorter than the old PCM.
        // The authenticated payload, never this cheap hint, decides the format.
        if (file.length() < size && !File(file.path + ".bak").exists()) return false
        val audio = record(clip.id)
        val packed = audio.open(
            decode = { bytes ->
                try {
                    if (bytes.size == size) ClipAudio.packLegacy(bytes) else null
                } finally { bytes.fill(0) }
            }, legacy = { null }, clearLegacy = {}, empty = { null }
        )
        if (packed != null) {
            try { audio.write(packed) } finally { packed.fill(0) }
        }
        return true
    }

    private fun pcm(clip: SoundClip): ShortArray = record(clip.id).open(
        decode = { bytes ->
            try {
                ClipAudio.decode(bytes, clip.sampleCount)
            } finally { bytes.fill(0) }
        }, legacy = { null }, clearLegacy = {}, empty = { error("Audio unavailable") }
    )

    @Synchronized fun samples(id: String) = pcm(read().clips.single { it.id == id })

    @Synchronized fun review(id: String, kind: SoundKind) = publish(read().review(id, kind))

    @Synchronized fun keep(id: String, keepForever: Boolean) = publish(read().keep(id, keepForever))

    @Synchronized fun end(session: Long, time: Long = now(), zone: ZoneId = ZoneId.systemDefault()) =
        publish(read().ended(session, time, zone))

    @Synchronized fun delete(id: String): SoundCatalog {
        val catalog = read()
        return publish(catalog.copy(clips = catalog.clips.filterNot { it.id == id }))
    }

    // Also works after an unreadable index, only following explicit confirmation.
    @Synchronized fun clear() {
        appending = null
        pending.clear()
        val files = if (directory.exists()) checkNotNull(directory.listFiles()) else emptyArray()
        val (index, audio) = files.partition { it.name.startsWith("index.") }
        // Remove the index first so interrupted wipes leave only retryable orphans.
        deleteFiles(index)
        state.value = SoundCatalog()
        deleteFiles(audio)
    }
}
