package app.somna.progressfile

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import androidx.work.CoroutineWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.somna.R
import app.somna.document.DocumentSync
import app.somna.document.DocumentGrants
import app.somna.document.READ
import app.somna.document.ACCESS as WRITE
import app.somna.document.sameDocument
import app.somna.security.privatePreferences
import app.somna.document.FileWork
import app.somna.document.InvalidDocument
import app.somna.document.TooLarge
import app.somna.document.withFileAccess
import app.somna.i18n.UiText
import app.somna.network.NetworkUnavailable
import app.somna.network.SyncNetwork
import app.somna.sharing.Person
import app.somna.sharing.SharingSync
import app.somna.sharing.dailyTotals
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val publishWork = FileWork("somna.progressfile.publish")
private val localRead = FileWork("somna.progressfile.local")
private val cloudRead = FileWork("somna.progressfile.cloud")
private const val LOCAL = "local"
private fun readWork(local: Boolean) = if (local) localRead else cloudRead
private fun Source.local() = SyncNetwork.local(uri.toUri())
private const val PREFS = "somna.progressfile"
private const val KEY = "links"

// First commit a single empty set of local links. A failed write must leave
// the previous mode intact, including every URI permission it still needs.
internal fun Links.detachForInvites(save: (Links) -> Unit, release: (String, Int) -> Unit) {
    save(Links(self))
    output?.let { release(it, WRITE) }
    inputs.forEach { release(it.uri, READ) }
}

data class ProgressFileState(
    val outgoing: Boolean = false,
    val sources: Map<String, String> = emptyMap(),
    val people: List<Person> = emptyList(),
    val message: UiText? = null,
    val waiting: UiText? = null,
    val busy: Boolean = false
) {
    val connected get() = outgoing || sources.isNotEmpty()

    internal fun replacePeople(ids: Set<String>, fresh: List<Person>) =
        copy(people = people.filterNot { it.id in ids } + fresh)
}

object ProgressFiles {
    private val status = MutableStateFlow(ProgressFileState())
    val state = status.asStateFlow()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    @Volatile private var links: Links? = null

    internal val ready get() = links != null
    fun uses(uri: Uri) = links?.matches(uri)?.let { it > 0 } == true

    private fun Links.matches(uri: Uri): Int {
        val own = if (output != null && sameDocument(output.toUri(), uri)) 1 else 0
        return own + inputs.count { sameDocument(it.uri.toUri(), uri) }
    }

    private fun verifyRole(context: Context, uri: Uri, mode: Int) {
        if (DocumentSync.uses(uri) || links?.matches(uri) != 1) throw SecurityException()
        DocumentGrants.verify(context.contentResolver, uri, mode)
    }

    private fun prefs(context: Context) = privatePreferences(context, PREFS)

    @Synchronized
    fun init(context: Context) {
        if (links != null) return
        val raw = prefs(context).getString(KEY, null)
        val saved = try {
            if (raw == null) Links(UUID.randomUUID().toString()) else Json.decodeFromString<Links>(raw)
        } catch (_: IllegalArgumentException) {
            status.value = ProgressFileState(message = UiText(R.string.exchange_file_settings_error))
            return
        }
        install(saved)
        val app = context.applicationContext
        scope.launch {
            DocumentGrants.changes.withLock {
                val current = links ?: return@withLock
                val grants = buildMap {
                    current.inputs.forEach { put(it.uri.toUri(), READ) }
                    current.output?.let { put(it.toUri(), WRITE) }
                    DocumentSync.currentUri?.let { put(it, WRITE) }
                }
                try {
                    DocumentGrants.reconcile(app.contentResolver, grants)
                } catch (_: RuntimeException) {
                    message(UiText(R.string.document_check_permissions))
                }
            }
        }
        scope.launch { SyncNetwork.state.collect { networkState(app) } }
        refresh(context)
    }

    private fun install(next: Links) {
        links = next
        val names = next.inputs.associate { it.id to it.name }
        status.update { state -> state.copy(
            outgoing = next.output != null,
            sources = names,
            people = state.people.filter { it.id in names }
        ) }
    }

    private fun save(context: Context, next: Links) {
        check(prefs(context).edit().putString(KEY, Json.encodeToString(next)).commit())
        install(next)
    }

    private fun forget(context: Context, next: Links, uri: Uri, mode: Int) {
        try {
            save(context, next)
        } finally {
            // Even a failed settings write cannot leave publication running or
            // cached results visible. A stale link won't pass the grant check.
            if (links !== next) install(next)
            DocumentGrants.release(context.contentResolver, uri, mode)
        }
    }

    private fun ContentResolver.read(uri: Uri): Report? {
        val stream = openInputStream(uri) ?: throw IOException()
        return stream.use { it.readReport() }
    }

    private fun message(text: UiText) {
        status.update { it.copy(message = text) }
    }

    private fun modify(action: suspend (Links) -> Unit) {
        scope.launch {
            lock.withLock {
                val current = links ?: return@withLock
                status.update { it.copy(busy = true) }
                try {
                    DocumentGrants.changes.withLock { action(current) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    message(UiText(R.string.exchange_file_connect_error))
                } finally {
                    status.update { it.copy(busy = false) }
                }
            }
        }
    }

    // A null name is reserved for ACTION_CREATE_DOCUMENT. Incoming files get
    // READ only, even when a provider offers broader permissions.
    internal fun connect(context: Context, uri: Uri, flags: Int, name: String?) = modify { current ->
        // Ignore a stale file picker callback after switching to Google invitations.
        if (!SharingSync.acceptsManualFiles()) return@modify
        val resolver = context.contentResolver
        val mode = if (name == null) WRITE else READ
        if (uses(uri) || DocumentSync.uses(uri) || !DocumentGrants.canSelect(context, uri, flags, mode)) {
            return@modify message(UiText(R.string.exchange_separate_file))
        }
        val local = SyncNetwork.local(uri)
        try {
            val report = withFileAccess(context, local) { check ->
                check()
                resolver.read(uri)
            }
            val next = if (name == null) {
                if (current.output != null || report != null) return@modify message(UiText(R.string.exchange_empty_required))
                current.copy(output = uri.toString())
            } else {
                if (report == null) return@modify message(UiText(R.string.exchange_empty_file))
                if (report.author == current.self) return@modify message(UiText(R.string.exchange_own_file))
                if (current.inputs.any { it.author == report.author || it.name.equals(name, true) }) {
                    return@modify message(UiText(R.string.exchange_duplicate))
                }
                current.add(uri.toString(), report.author, name)
            }
            DocumentGrants.persist(resolver, uri, mode) {
                if (name == null) writeTotals(context, uri, current.self, creating = true)
                save(context, next)
            }
            message(if (name == null) UiText(R.string.exchange_totals_written) else UiText(R.string.exchange_read_only_added))
            refresh(context)
        } catch (_: NetworkUnavailable) {
            message(UiText(R.string.exchange_select_again, SyncNetwork.waiting(context)))
        } catch (_: IllegalArgumentException) {
            message(UiText(if (name == null) R.string.exchange_empty_required else R.string.document_totals_required))
        }
    }

    internal suspend fun disconnectForInvites(context: Context): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            val current = links ?: return@withLock false
            status.update { it.copy(busy = true) }
            try {
                DocumentGrants.changes.withLock {
                    current.detachForInvites(
                        save = { save(context, it) },
                        release = { value, mode ->
                            val uri = value.toUri()
                            if (!DocumentSync.uses(uri)) DocumentGrants.release(context.contentResolver, uri, mode)
                        }
                    )
                }
                publishWork.cancel(context)
                localRead.cancel(context)
                cloudRead.cancel(context)
                status.update { it.copy(waiting = null, message = null) }
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            } finally {
                status.update { it.copy(busy = false) }
            }
        }
    }

    internal fun remove(context: Context, id: String?) = modify { current ->
        if (id == null) {
            val output = current.output ?: return@modify
            forget(context, current.copy(output = null), output.toUri(), WRITE)
            publishWork.cancel(context)
            message(UiText(R.string.exchange_file_updates_stopped))
        } else {
            val source = current.inputs.find { it.id == id } ?: return@modify
            forget(context, current.copy(inputs = current.inputs - source), source.uri.toUri(), READ)
            if (links?.inputs?.none { it.local() == source.local() } == true) readWork(source.local()).cancel(context)
            message(UiText(R.string.exchange_file_removed))
        }
        networkState(context)
    }

    private fun networkState(context: Context) {
        val current = links ?: return
        val remote = current.inputs.filterNot { it.local() }.mapTo(mutableSetOf()) { it.id }
        val onlineOnly = remote.isNotEmpty() || current.output?.let { !SyncNetwork.local(it.toUri()) } == true
        val wait = if (onlineOnly && !SyncNetwork.allowed(context)) SyncNetwork.waiting(context) else null
        status.update {
            if (wait == null) it.copy(waiting = null)
            else it.replacePeople(remote, emptyList()).copy(waiting = wait)
        }
    }

    fun refresh(context: Context) {
        val current = links ?: return
        networkState(context)
        for (local in current.inputs.map { it.local() }.distinct()) {
            readWork(local).enqueue(context, local, OneTimeWorkRequestBuilder<ReadFilesWorker>()
                .setInputData(workDataOf(LOCAL to local)))
        }
        enqueueOutput(context)
    }

    fun changed(context: Context) {
        networkState(context)
        enqueueOutput(context)
    }

    private fun enqueueOutput(context: Context) {
        val output = links?.output ?: return
        publishWork.enqueue(context, SyncNetwork.local(output.toUri()), OneTimeWorkRequestBuilder<PublishWorker>())
    }

    internal suspend fun readInputs(context: Context, local: Boolean): Boolean = lock.withLock {
        val current = links ?: return@withLock true
        val sources = current.inputs.filter { it.local() == local }
        if (sources.isEmpty()) return@withLock true
        val ids = sources.mapTo(mutableSetOf()) { it.id }
        var retry = false
        var people: List<Person> = emptyList()
        status.update { it.copy(busy = true) }
        try {
            people = withFileAccess(context, local) { check ->
                current.copy(inputs = sources).readPeople(temporaryFailure = { retry = true }) {
                    val uri = it.toUri()
                    verifyRole(context, uri, READ)
                    check()
                    context.contentResolver.read(uri)
                }
            }
            !retry
        } catch (_: NetworkUnavailable) {
            false
        } finally {
            // Each job replaces only its own set. A failed cloud read cannot
            // hide local results, and a lost grant must never leave stale data.
            status.update { it.replacePeople(ids, people).copy(busy = false) }
            networkState(context)
        }
    }

    private suspend fun writeTotals(context: Context, uri: Uri, author: String, creating: Boolean) {
        val resolver = context.contentResolver
        withFileAccess(context, SyncNetwork.local(uri)) { checkNetwork ->
            fun verify() {
                if (creating) {
                    if (DocumentSync.uses(uri) || uses(uri)) throw SecurityException()
                    DocumentGrants.verify(resolver, uri, WRITE)
                } else verifyRole(context, uri, WRITE)
                checkNetwork()
            }
            publish(author, dailyTotals(context),
                read = { verify(); resolver.read(uri) },
                write = { bytes ->
                    verify()
                    resolver.openOutputStream(uri, "wt")?.use { it.write(bytes) } ?: throw IOException()
                },
                creating = creating,
            )
        }
    }

    internal suspend fun update(context: Context): Boolean = lock.withLock {
        val current = links ?: return@withLock true
        val uri = current.output?.let(Uri::parse) ?: return@withLock true
        status.update { it.copy(busy = true) }
        try {
            writeTotals(context, uri, current.self, creating = false)
            message(UiText(R.string.exchange_totals_written))
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: NetworkUnavailable) {
            message(UiText(R.string.exchange_totals_local))
            false
        } catch (e: Exception) {
            val permanent = e is SecurityException || e is IllegalArgumentException || e is TooLarge || e is InvalidDocument
            message(if (permanent) UiText(R.string.exchange_write_paused)
                else UiText(R.string.exchange_write_retry))
            permanent
        } finally {
            status.update { it.copy(busy = false) }
            networkState(context)
        }
    }
}

class PublishWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if (!app.somna.privateStorageReady(applicationContext)) return@withContext Result.retry()
        publishWork.started(id)
        if (ProgressFiles.update(applicationContext)) Result.success()
        else Result.retry()
    }
}

class ReadFilesWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if (!app.somna.privateStorageReady(applicationContext)) return@withContext Result.retry()
        val local = inputData.getBoolean(LOCAL, false)
        readWork(local).started(id)
        if (ProgressFiles.readInputs(applicationContext, local)) Result.success()
        else Result.retry()
    }
}
