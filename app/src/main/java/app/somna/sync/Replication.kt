package app.somna.sync

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import okio.ByteString.Companion.toByteString

// Drive can hide an individual file owner's email from a reader. Decode the
// rest of the page, then reject this identity in SharedFile.author / Drive.owner.
@Serializable
internal data class DriveUser(val permissionId: String, val emailAddress: String = "")

@Serializable
internal data class DriveFile(val id: String, val name: String, val sha256Checksum: String? = null)

internal interface ReplicaStore {
    suspend fun owner(): DriveUser
    suspend fun files(): List<DriveFile>
    suspend fun download(file: DriveFile): String
    suspend fun upload(id: String?, name: String, content: ByteArray)
}

internal class AccountMismatch : Exception()
internal class SnapshotTooLarge : Exception()

// One writer per file: offline phones never overwrite each other's snapshots.
// A lost upload response may produce duplicates. Merge all of them before writing.
internal suspend fun replicate(
    drive: ReplicaStore,
    ownerId: String,
    filename: String,
    knownHashes: MutableSet<String> = mutableSetOf(),
    export: suspend () -> String,
    merge: suspend (String) -> String,
): Boolean {
    if (drive.owner().permissionId != ownerId) throw AccountMismatch()
    val files = drive.files().sortedBy { it.id }
    val own = files.firstOrNull { it.name == filename }
    val initial = export()
    val packed = compress(initial)
    val initialHash = packed.toByteString().sha256().hex()
    val seen = mutableSetOf(initialHash)
    for (file in files) {
        val checksum = file.sha256Checksum
        if (checksum != null && (!seen.add(checksum) || checksum in knownHashes)) continue
        val snapshot = drive.download(file)
        currentCoroutineContext().ensureActive()
        merge(snapshot)
    }
    val latest = export()
    val body = if (latest == initial) packed else compress(latest)
    val hash = if (body === packed) initialHash else body.toByteString().sha256().hex()
    if (own?.sha256Checksum != hash) {
        currentCoroutineContext().ensureActive()
        drive.upload(own?.id, filename, body)
    }
    // The journal is monotonic during this session. Keep only hashes from
    // this pass, so a screen event does not re-download the previous backup.
    knownHashes.clear()
    knownHashes += seen
    knownHashes += hash
    // A local edit made during a network call must trigger another pass.
    return latest == export()
}

private const val MAX_BYTES = 32 * 1024 * 1024

internal fun compress(data: String): ByteArray {
    val bytes = data.toByteArray()
    if (bytes.size > MAX_BYTES) throw SnapshotTooLarge()
    return ByteArrayOutputStream().use { output ->
        GZIPOutputStream(output).use { it.write(bytes) }
        output.toByteArray()
    }
}

internal fun decompress(data: InputStream): String =
    GZIPInputStream(data).use { input ->
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count == -1) break
            if (output.size() + count > MAX_BYTES) throw SnapshotTooLarge()
            output.write(buffer, 0, count)
        }
        output.toString("UTF-8")
    }
