package app.somna.sound

import app.somna.security.ProtectedRecord
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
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

    private fun publish(source: SoundCatalog, write: Boolean = true, scan: Boolean = true): SoundCatalog {
        val catalog = source.recent(now())
        if (write || catalog != source) {
            record("index").write(Json.encodeToString(catalog).toByteArray())
        }
        state.value = catalog
        if (scan || catalog.clips.size != source.clips.size) {
            val keep = catalog.clips.mapTo(hashSetOf("index")) { it.id }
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
        return publish(catalog, write = false)
    }

    @Synchronized fun add(session: Long, snippet: Snippet): SoundCatalog {
        val catalog = appending?.takeIf { it.first == session }?.second ?: read()
        appending = null
        val id = UUID.randomUUID().toString()
        val clip = SoundClip(id, snippet.start, snippet.durationMs, snippet.activeMs,
            session = session, hint = snippet.hint)
        val bytes = ByteArray(snippet.pcm.size * 2)
        try {
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(snippet.pcm)
            record(id).write(bytes)
        } finally { bytes.fill(0) }
        return publish(catalog.copy(clips = listOf(clip) + catalog.clips), scan = false)
            .also { appending = session to it }
    }

    private fun pcm(clip: SoundClip): ShortArray = record(clip.id).open(
        decode = { bytes ->
            try {
                val samples = ShortArray((clip.durationMs * SAMPLE_RATE / 1000).toInt())
                require(samples.size * 2 == bytes.size)
                ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples)
                samples
            } finally { bytes.fill(0) }
        }, legacy = { null }, clearLegacy = {}, empty = { error("Audio unavailable") }
    )

    @Synchronized fun samples(id: String) = pcm(read().clips.single { it.id == id })

    @Synchronized fun review(id: String, kind: SoundKind) = publish(read().review(id, kind))

    @Synchronized fun keep(id: String, keepForever: Boolean) = publish(read().keep(id, keepForever))

    @Synchronized fun end(session: Long) = publish(read().ended(session, now()))

    @Synchronized fun delete(id: String): SoundCatalog {
        val catalog = read()
        return publish(catalog.copy(clips = catalog.clips.filterNot { it.id == id }))
    }

    // Also works after an unreadable index, only following explicit confirmation.
    @Synchronized fun clear() {
        appending = null
        val files = if (directory.exists()) checkNotNull(directory.listFiles()) else emptyArray()
        val (index, audio) = files.partition { it.name.startsWith("index.") }
        // Remove the index first so interrupted wipes leave only retryable orphans.
        deleteFiles(index)
        state.value = SoundCatalog()
        deleteFiles(audio)
    }
}
