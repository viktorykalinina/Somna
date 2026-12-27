package app.somna.sharing

import app.somna.R
import app.somna.i18n.UiText
import app.somna.sync.DriveError
import app.somna.sync.DriveUser
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.ByteString.Companion.toByteString

data class Person(val id: String, val email: String, val totals: Map<String, Long>)
data class Recipient(
    val id: String,
    val email: String,
    val updating: Boolean,
    val revocationPending: Boolean = false,
    internal val fileIds: Set<String> = emptySet(),
    internal val invitation: String? = null,
)

// A failed revocation is a local stop, never a queued permission change.
// Keep the recipient visible until the user explicitly retries and verifies it.
@Serializable
internal data class Publication(
    val enabled: Map<String, String> = emptyMap(),
    val pending: Map<String, String> = emptyMap(),
    val addresses: Map<String, String> = emptyMap(),
    val pausedFiles: Map<String, Set<String>> = emptyMap(),
) {
    fun pause(reader: String, email: String, knownFiles: Set<String> = emptySet()) = copy(
        enabled = enabled.filterValues { it != reader },
        pending = pending + (reader to email),
        addresses = addresses - enabled.filterValues { it == reader }.keys,
        pausedFiles = pausedFiles + (reader to
            (pausedFiles[reader].orEmpty() + enabled.filterValues { it == reader }.keys + knownFiles)),
    )

    fun confirmed(reader: String) = copy(
        pending = pending - reader,
        pausedFiles = pausedFiles - reader,
    )

    fun allow(binding: Pair<String, String>, email: String): Publication {
        if (binding.second in pending || pausedFiles.values.any { binding.first in it } ||
            pending.values.any { it.equals(email, true) }) throw PendingRevocation()
        val active = enabled.filterValues { it != binding.second } + binding
        return copy(enabled = active, addresses = addresses.filterKeys { it in active } + (binding.first to email))
    }

    fun disable(file: String) = copy(enabled = enabled - file, addresses = addresses - file)

    fun permits(file: String, reader: String): Boolean {
        if (enabled[file] != reader || reader in pending || pausedFiles.values.any { file in it }) return false
        return pending.values.none { it.equals(addresses[file], true) }
    }

    fun visible(readers: List<Recipient>): List<Recipient> {
        val paused = pending.map { Recipient(it.key, it.value, updating = false, revocationPending = true) }
        // A known recipient can be paused before the first online refresh.
        val local = enabled.mapNotNull { (file, reader) ->
            val email = addresses[file] ?: return@mapNotNull null
            Recipient(reader, email, permits(file, reader), fileIds = setOf(file))
        }
        return (paused + readers + local).distinctBy { it.id }.sortedBy { it.email }
    }
}

internal class PendingRevocation : Exception()

// A session serializes exchanges. Cancel the child running the HTTP request
// without cancelling the worker that serves the other recipients.
internal class UploadGuard {
    private var running: Pair<String, Job>? = null

    @Synchronized
    fun stop(reader: String? = null) {
        running?.takeIf { reader == null || it.first == reader }?.second?.cancel()
    }

    suspend fun send(reader: String, allowed: () -> Boolean, upload: suspend () -> Unit) {
        try {
            coroutineScope {
                val job = checkNotNull(coroutineContext[Job])
                synchronized(this@UploadGuard) {
                    if (!allowed()) return@coroutineScope
                    running = reader to job
                }
                try {
                    upload()
                } finally {
                    synchronized(this@UploadGuard) { running = null }
                }
            }
        } catch (cancelled: CancellationException) {
            currentCoroutineContext().ensureActive()
            if (allowed()) throw cancelled
        }
    }
}

data class SharingState(
    val account: String? = null,
    val ownerId: String? = null,
    val busy: Boolean = false,
    val message: UiText = UiText(R.string.exchange_sharing_off),
    val needsAuthorization: Boolean = false,
    val recipients: List<Recipient> = emptyList(),
    val people: List<Person> = emptyList(),
    val lastSync: Long? = null,
    internal val loadedFiles: Set<String> = emptySet(),
    val disconnectPending: Boolean = false,
) {
    val connected: Boolean get() = ownerId != null

    // Failed durable removal blocks account changes until an explicit retry.
    internal fun afterDisconnect(cleared: Boolean): SharingState =
        if (cleared) SharingState(message = UiText(R.string.exchange_sharing_stopped))
        else SharingState(account = account, ownerId = ownerId, disconnectPending = true,
            message = UiText(R.string.sharing_disconnect_failed))
}

internal const val MAX_PROGRESS = 1024 * 1024
internal const val MARK = "somnaDaily"
internal const val VERSION = "1"

// This is the entire public file format. Neither a Diary nor any user input
// from the editor can be passed to the upload operation.
@Serializable
private data class Published(val version: Int, val days: Map<String, Long>)

internal fun Map<String, Long>.validateTotals() {
    require(size <= 36600 && all { (date, duration) ->
        date.length == 10 && runCatching { LocalDate.parse(date).toString() == date }.getOrDefault(false) &&
            duration in 0L..(48L * 60 * 60 * 1000)
    })
}

internal fun progressBytes(days: Map<String, Long>): ByteArray {
    days.validateTotals()
    return Json.encodeToString(Published(1, days.toSortedMap())).toByteArray().also {
        require(it.size <= MAX_PROGRESS)
    }
}

internal fun readProgress(bytes: ByteArray): Map<String, Long> {
    require(bytes.size <= MAX_PROGRESS)
    val result = Json.decodeFromString<Published>(bytes.decodeToString(throwOnInvalidSequence = true))
    require(result.version == 1)
    result.days.validateTotals()
    return result.days
}

internal fun validEmail(email: String): Boolean = email.length <= 254 && email.matches(
    Regex("""[A-Za-z0-9_+.'%-]{1,64}@[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)+""")
)

@Serializable
internal data class PermissionDetail(val inherited: Boolean)

@Serializable
internal data class Grant(
    val id: String,
    val type: String = "",
    val role: String = "",
    val emailAddress: String? = null,
    val deleted: Boolean = false,
    val permissionDetails: List<PermissionDetail> = emptyList(),
) {
    val recipient: Boolean get() = type == "user" && role != "owner" && !deleted &&
        id.isNotBlank() && emailAddress?.let(::validEmail) == true
    val reader: Boolean get() = recipient && role == "reader" && permissionDetails.none { it.inherited }
}

@Serializable
internal data class SharedFile(
    val id: String,
    val ownedByMe: Boolean = false,
    val owners: List<DriveUser> = emptyList(),
    val appProperties: Map<String, String> = emptyMap(),
    val permissions: List<Grant> = emptyList(),
    val trashed: Boolean = false,
    val sha256Checksum: String? = null,
    val modifiedTime: String = "",
    val mimeType: String? = null,
    val writersCanShare: Boolean? = null,
    val size: String? = null,
    val permissionIds: List<String>? = null,
) {
    fun author(): DriveUser? = owners.singleOrNull()?.takeIf {
        !trashed && mimeType == "application/json" && appProperties[MARK] == VERSION && it.permissionId.isNotBlank() &&
            appProperties["author"] == it.permissionId && validEmail(it.emailAddress)
    }

    // Trashing a Drive file does not revoke access to its contents.
    fun managedBy(owner: String) = ownedByMe && owners.singleOrNull()?.permissionId == owner &&
        appProperties[MARK] == VERSION && appProperties["author"] == owner

    fun hasOwner(owner: String) = permissions.any {
        it.type == "user" && it.id == owner && it.role == "owner" && !it.deleted
    }

    fun ownedBy(owner: String) = ownedByMe && author()?.permissionId == owner && writersCanShare == false

    private fun namedReader(owner: String, reader: String, email: String?) =
        owner != reader && appProperties["reader"] == reader && permissions.size == 2 && hasOwner(owner) &&
        (permissionIds == null || permissionIds.toSet() == setOf(owner, reader)) &&
        permissions.any { it.id == reader && it.reader && (email == null || email.equals(it.emailAddress, true)) }

    // Fail closed if a file acquired a link, a group, a writer or another reader.
    fun safeFor(owner: String, reader: String, email: String? = null) =
        ownedBy(owner) && namedReader(owner, reader, email)

    fun readableBy(author: DriveUser, viewer: DriveUser): Boolean {
        if (ownedByMe || this.author() != author || writersCanShare == true ||
            appProperties["reader"] != viewer.permissionId) return false
        // Drive may hide the full ACL from a reader who cannot share a file.
        if (permissions.isNotEmpty()) return namedReader(author.permissionId, viewer.permissionId, viewer.emailAddress)
        return permissionIds == null || permissionIds.toSet() == setOf(author.permissionId, viewer.permissionId)
    }
}

internal class ChangedPermissions : Exception()
internal class InvalidAddress : Exception()
internal class UnreadableProgress : Exception()

internal interface ProgressStore {
    suspend fun files(): List<SharedFile>
    suspend fun file(id: String): SharedFile
    suspend fun create(owner: String): String
    suspend fun invite(file: String, email: String): Grant
    suspend fun bind(file: String, reader: String)
    suspend fun revoke(file: String, permission: String)
    suspend fun upload(file: String, bytes: ByteArray)
    suspend fun download(file: String): ByteArray
}

internal class ProgressExchange(
    private val drive: ProgressStore,
    private val owner: DriveUser,
    private val uploads: UploadGuard = UploadGuard(),
) {
    private val id get() = owner.permissionId
    var omitted = false
        private set
    private val downloaded = mutableSetOf<String>()
    val loadedFiles: Set<String> get() = downloaded.toSet()

    fun recipients(files: List<SharedFile>, enabled: Map<String, String>): List<Recipient> =
        files.filter { it.managedBy(id) }.flatMap { file ->
            file.permissions.filter { it.recipient && it.id != id }.map {
                val verified = file.safeFor(id, it.id)
                Recipient(it.id, it.emailAddress!!, enabled[file.id] == it.id && verified,
                    fileIds = setOf(file.id), invitation = file.id.takeIf { verified })
            }
        }.groupBy { it.id }.values.map { grants ->
            val current = grants.firstOrNull { it.updating } ?: grants.firstOrNull { it.invitation != null } ?: grants.first()
            current.copy(fileIds = grants.flatMapTo(mutableSetOf()) { it.fileIds })
        }.sortedBy { it.email }

    // A metadata-only response may omit size. Verify the actual blob before
    // inviting anyone instead of accepting an unknown size as zero.
    private suspend fun emptyFile(file: SharedFile): Boolean = when (file.size) {
        "0" -> true
        null -> drive.download(file.id).isEmpty()
        else -> false
    }

    // Explicit consent binds one exact file and one stable Google permission ID.
    // A newly created file remains empty until its audience has been verified.
    suspend fun grant(email: String, expectedReader: String? = null): Pair<String, String> {
        if (!validEmail(email) || email.equals(owner.emailAddress, true)) throw InvalidAddress()
        val existing = drive.files().firstOrNull { file ->
            file.ownedBy(id) && file.permissions.any { it.reader && email.equals(it.emailAddress, true) }
        }
        val matched = existing?.permissions?.singleOrNull { it.reader && email.equals(it.emailAddress, true) }
        if (expectedReader != null && matched?.id != expectedReader) throw ChangedPermissions()
        val file = existing?.id ?: drive.create(id)
        val reader = if (existing == null) {
            val empty = drive.file(file)
            if (empty.id != file || !empty.ownedBy(id) || empty.permissions.size != 1 || !empty.hasOwner(id) ||
                empty.appProperties["reader"] != null || !emptyFile(empty)) throw ChangedPermissions()
            val created = drive.invite(file, email)
            if (!created.reader || !email.equals(created.emailAddress, true) || created.id == id) {
                if (created.id != id && created.role == "reader") drive.revoke(file, created.id)
                throw InvalidAddress()
            }
            drive.bind(file, created.id)
            created.id
        } else {
            val grant = matched ?: throw ChangedPermissions()
            // Recover after an interrupted first grant. No content was sent before binding.
            if (existing.appProperties["reader"] == null) {
                if (existing.permissions.size != 2 || !existing.hasOwner(id) ||
                    !emptyFile(existing)) throw ChangedPermissions()
                drive.bind(file, grant.id)
            }
            grant.id
        }
        val checked = drive.file(file)
        if (checked.id != file || !checked.safeFor(id, reader, email)) throw ChangedPermissions()
        return file to reader
    }

    // The picker grants access by ID. Drive search can lag behind that grant.
    // Read only the metadata first, then apply the same audience checks as on refresh.
    suspend fun selectedFiles(ids: Set<String>): List<SharedFile> = ids.mapNotNull { fileId ->
        try {
            val file = drive.file(fileId)
            val author = file.author()
            file.takeIf { file.id == fileId && author != null && author.permissionId != id &&
                file.readableBy(author, owner) }
        } catch (error: DriveError) {
            if (error.rateLimited || (error.code != 403 && error.code != 404)) throw error
            omitted = true
            null
        }
    }

    suspend fun revoke(reader: String, knownFiles: Set<String> = emptySet(), email: String? = null) {
        if (reader == id || reader.isBlank()) throw ChangedPermissions()
        fun matches(grant: Grant) = grant.id == reader || (email != null && email.equals(grant.emailAddress, true))
        fun relevant(file: SharedFile) = file.managedBy(id) &&
            (file.appProperties["reader"] == reader || file.permissions.any(::matches))
        fun verified(file: SharedFile, expected: String) = file.id == expected && file.managedBy(id) && file.hasOwner(id)
        fun revoked(file: SharedFile) = reader !in file.permissionIds.orEmpty() &&
            file.permissions.none { matches(it) || it.type != "user" }

        suspend fun removeFrom(fileId: String) {
            val file = drive.file(fileId)
            if (!verified(file, fileId)) throw ChangedPermissions()
            val grant = file.permissions.singleOrNull { it.id == reader }
            if (grant != null) {
                if (grant.type != "user" || grant.role == "owner") throw ChangedPermissions()
                drive.revoke(fileId, reader)
            }
            val checked = drive.file(fileId)
            if (!verified(checked, fileId) || !revoked(checked)) throw ChangedPermissions()
        }
        val targets = knownFiles + drive.files().filter(::relevant).map { it.id }
        var unconfirmed = targets.isEmpty()
        for (fileId in targets) {
            try {
                removeFrom(fileId)
            } catch (_: ChangedPermissions) {
                unconfirmed = true
            } catch (error: DriveError) {
                if (error.rateLimited || (error.code != 403 && error.code != 404)) throw error
                unconfirmed = true
            }
        }
        if (unconfirmed) throw ChangedPermissions()
        if (drive.files().any { relevant(it) && (!it.hasOwner(id) || !revoked(it)) }) throw ChangedPermissions()
    }

    suspend fun publish(
        enabled: Map<String, String>,
        totals: Map<String, Long>,
        addresses: Map<String, String> = emptyMap(),
        onDisabled: (String) -> Unit = {},
        stillEnabled: (String, String) -> Boolean = { _, _ -> true },
    ): Set<String> {
        if (enabled.isEmpty()) return emptySet()
        val bytes = progressBytes(totals)
        val digest = bytes.toByteString().sha256().hex()
        val disabled = mutableSetOf<String>()
        for ((file, reader) in enabled) {
            fun safe(current: SharedFile) = current.id == file && current.safeFor(id, reader, addresses[file])
            fun disable() {
                disabled += file
                onDisabled(file)
            }
            try {
                val current = drive.file(file)
                if (!safe(current)) {
                    disable()
                } else if (current.sha256Checksum != digest) {
                    uploads.send(reader, { stillEnabled(file, reader) }) {
                        drive.upload(file, bytes)
                        if (!safe(drive.file(file))) disable()
                    }
                }
            } catch (e: DriveError) {
                if (e.rateLimited || (e.code != 404 && e.code != 403)) throw e
                disable()
            }
        }
        return disabled
    }

    suspend fun people(files: List<SharedFile>): List<Person> {
        downloaded.clear()
        val people = mutableMapOf<String, Person>()
        for (file in files.sortedByDescending { it.modifiedTime }) {
            val author = file.author() ?: continue
            if (author.permissionId == id || author.permissionId in people || !file.readableBy(author, owner)) continue
            val totals = try {
                val bytes = drive.download(file.id)
                val current = drive.file(file.id)
                if (current.id != file.id || !current.readableBy(author, owner) ||
                    current.sha256Checksum?.equals(bytes.toByteString().sha256().hex(), true) == false) {
                    throw UnreadableProgress()
                }
                readProgress(bytes)
            } catch (error: DriveError) {
                if (error.rateLimited || (error.code != 403 && error.code != 404)) throw error
                omitted = true
                continue
            } catch (_: UnreadableProgress) {
                omitted = true
                continue
            } catch (_: IllegalArgumentException) {
                omitted = true
                continue
            } catch (_: java.nio.charset.CharacterCodingException) {
                omitted = true
                continue
            }
            downloaded += file.id
            people[author.permissionId] = Person(author.permissionId, author.emailAddress, totals)
        }
        return people.values.sortedBy { it.email }
    }
}
