package app.somna.document

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import androidx.work.CoroutineWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkerParameters
import app.somna.R
import app.somna.data.SleepStore
import app.somna.i18n.UiText
import app.somna.network.NetworkUnavailable
import app.somna.network.SyncNetwork
import app.somna.progressfile.ProgressFiles
import app.somna.security.privatePreferences
import app.somna.sync.GoogleSync
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class DocumentState(
    val connected: Boolean = false,
    val busy: Boolean = false,
    val message: UiText = UiText(R.string.exchange_file_disconnected),
    val legacy: Boolean = false,
    val legacyPaused: Boolean = false,
)

private val documentWork = FileWork("somna.document.sync")
private const val FILE_URI = "uri"
private const val FILE_KEY = "key"
private const val ALLOW_JSON = "explicitJson"
internal enum class Request { CREATE, OPEN, LEGACY, RESUME }
internal data class DocumentPrompt(val uri: Uri, val flags: Int, val request: Request, val rejected: Boolean = false)

internal enum class DocumentMode {
    ENCRYPTED, PAUSED_JSON, CONFIRMED_JSON;

    companion object {
        fun restore(hasKey: Boolean, consent: Boolean) = when {
            hasKey -> ENCRYPTED
            consent -> CONFIRMED_JSON
            else -> PAUSED_JSON
        }
    }
}

object DocumentSync {
    private val status = MutableStateFlow(DocumentState())
    val state = status.asStateFlow()
    private val pending = MutableStateFlow<DocumentPrompt?>(null)
    internal val prompt = pending.asStateFlow()
    private val lock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // Uri identity is also a session token during an explicit switch to Google.
    private class Link(val uri: Uri, mode: DocumentMode) {
        val encrypted = mode == DocumentMode.ENCRYPTED
        val paused = mode == DocumentMode.PAUSED_JSON
        fun state(text: UiText, busy: Boolean = false) = DocumentState(
            connected = true, busy = busy, legacy = !encrypted, legacyPaused = paused,
            message = when {
                paused -> UiText(R.string.document_legacy_paused)
                encrypted -> text
                else -> UiText(R.string.document_legacy_status, text)
            },
        )
    }
    @Volatile private var link: Link? = null

    internal val currentUri get() = link?.uri
    fun uses(uri: Uri): Boolean = currentUri?.let { sameDocument(it, uri) } == true

    private fun prefs(context: Context) = privatePreferences(context, "somna.document")
    private fun googleActive() = GoogleSync.state.value.let { it.connected || it.busy }

    @Synchronized
    fun init(context: Context) {
        if (link != null || status.value.busy) return
        val store = prefs(context)
        val raw = store.getString(FILE_URI, null) ?: return
        val active = Link(raw.toUri(), DocumentMode.restore(store.contains(FILE_KEY), store.getBoolean(ALLOW_JSON, false)))
        link = active
        status.value = active.state(UiText(R.string.exchange_file_connected))
        refresh(context)
    }

    @Synchronized
    internal fun pickerError(message: UiText) {
        if (link == null) status.value = DocumentState(message = message)
    }

    private fun checkSelection(context: Context, uri: Uri, flags: Int): Boolean {
        val error = when {
            googleActive() -> R.string.document_google_active
            !ProgressFiles.ready || ProgressFiles.uses(uri) -> R.string.exchange_need_diary
            !DocumentGrants.canSelect(context, uri, flags, ACCESS) -> R.string.exchange_read_write
            else -> return true
        }
        pickerError(UiText(error))
        return false
    }

    private suspend fun inspect(context: Context, uri: Uri, creating: Boolean): ByteArray =
        withFileAccess(context, SyncNetwork.local(uri)) { checkNetwork ->
            checkNetwork()
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException()
            input.use {
                if (creating) {
                    if (it.read() != -1) throw InvalidDocument()
                    byteArrayOf()
                } else it.readBounded(maxFileBytes)
            }
        }

    private fun selectionError(app: Context, e: Exception) {
        pickerError(when (e) {
            is NetworkUnavailable -> UiText(R.string.exchange_select_again, SyncNetwork.waiting(app))
            is InvalidDocument -> UiText(R.string.document_invalid_selection)
            is TooLarge -> UiText(R.string.exchange_file_size)
            is SecurityException -> UiText(R.string.exchange_file_access_lost)
            is CancellationException -> UiText(R.string.exchange_sync_paused)
            else -> UiText(R.string.exchange_file_connect_error)
        })
        if (e is CancellationException) throw e
    }

    @Synchronized
    internal fun connect(context: Context, uri: Uri, flags: Int, create: Boolean) {
        if (link != null || status.value.busy) return
        val app = context.applicationContext
        status.value = DocumentState(busy = true, message = UiText(R.string.document_checking))
        scope.launch {
            try {
                DocumentGrants.changes.withLock {
                    if (!checkSelection(app, uri, flags)) return@launch
                    val bytes = inspect(app, uri, create)
                    val request = when {
                        create -> Request.CREATE
                        encryptedDocument(bytes) -> Request.OPEN
                        else -> {
                            if (bytes.size > MAX_BYTES) throw TooLarge()
                            checkDiaryFile(bytes.strictText())
                            Request.LEGACY
                        }
                    }
                    pending.value = DocumentPrompt(uri, flags, request)
                }
            } catch (e: Exception) {
                selectionError(app, e)
            }
        }
    }

    @Synchronized
    internal fun cancel(request: DocumentPrompt) {
        if (pending.value !== request) return
        pending.value = null
        status.value = link?.state(UiText(R.string.document_legacy_paused)) ?: DocumentState()
    }

    @Synchronized
    internal fun confirm(context: Context, request: DocumentPrompt, password: CharArray) {
        if (pending.value !== request) {
            password.fill('\u0000')
            return
        }
        pending.value = null
        val app = context.applicationContext
        scope.launch {
            try {
                lock.withLock {
                    if (request.request == Request.RESUME) {
                        resumeLegacy(app, request.uri)
                    } else {
                        DocumentGrants.changes.withLock {
                            if (!checkSelection(app, request.uri, request.flags)) return@launch
                            connectChecked(app, request, password)
                        }
                    }
                }
                refresh(app)
            } catch (_: UnlockFailed) {
                pending.value = request.copy(rejected = true)
            } catch (e: Exception) {
                selectionError(app, e)
            } finally {
                password.fill('\u0000')
            }
        }
    }

    private suspend fun connectChecked(context: Context, request: DocumentPrompt, password: CharArray) {
        val uri = request.uri
        val create = request.request == Request.CREATE
        // Reopen with the temporary picker grant, then authenticate and validate
        // the full diary before taking any permanent grant or merging on-device.
        val bytes = inspect(context, uri, create)
        val cipher = when (request.request) {
            Request.CREATE -> DocumentCipher.create(password)
            Request.OPEN -> DocumentCipher.unlock(password, bytes)
            Request.LEGACY -> {
                if (bytes.size > MAX_BYTES) throw TooLarge()
                checkDiaryFile(bytes.strictText())
                null
            }
            Request.RESUME -> error("Unexpected reconnect")
        }
        password.fill('\u0000')
        DocumentGrants.persist(context.contentResolver, uri, ACCESS) {
            if (create) syncFile(context, uri, creating = true, cipher = cipher) {}
            // Never persist permission to initialize an empty file.
            check(prefs(context).edit().clear()
                .putString(FILE_URI, uri.toString())
                .putString(FILE_KEY, cipher?.forPreferences())
                .putBoolean(ALLOW_JSON, cipher == null).commit())
            synchronized(this) {
                val active = Link(uri.toString().toUri(),
                    if (cipher != null) DocumentMode.ENCRYPTED else DocumentMode.CONFIRMED_JSON)
                link = active
                status.value = active.state(UiText(R.string.exchange_file_connected))
            }
        }
    }

    @Synchronized
    private fun resumeLegacy(context: Context, uri: Uri) {
        val old = link ?: return
        if (old.uri !== uri || !old.paused) return
        if (prefs(context).edit().putBoolean(ALLOW_JSON, true).commit()) {
            val active = Link(old.uri, DocumentMode.CONFIRMED_JSON)
            link = active
            status.value = active.state(UiText(R.string.exchange_file_connected))
        } else status.value = old.state(UiText(R.string.document_legacy_paused))
            .copy(message = UiText(R.string.protected_save_failed))
    }

    @Synchronized
    private fun beginDisconnect(expectedUri: Uri): Link? {
        val old = link ?: return null
        if (old.uri !== expectedUri) return null
        link = null
        pending.value = null
        status.value = DocumentState(busy = true, message = UiText(R.string.exchange_sync_paused))
        return old
    }

    private fun finishDisconnect(app: Context, old: Link): Boolean {
        val removed = try {
            prefs(app).edit().clear().commit()
        } catch (_: RuntimeException) {
            false
        }
        if (!removed) {
            synchronized(this) {
                link = old
                status.value = old.state(UiText(R.string.protected_save_failed))
            }
            return false
        }
        // A canceled worker cannot reuse the old link even if WorkManager is unavailable.
        runCatching { documentWork.cancel(app) }
        val released = try {
            DocumentGrants.release(app.contentResolver, old.uri, ACCESS)
            true
        } catch (_: RuntimeException) {
            false
        }
        status.value = DocumentState(message = UiText(
            if (released) R.string.exchange_file_sync_off else R.string.document_check_permissions
        ))
        return true
    }

    fun disconnect(context: Context) {
        val old = beginDisconnect(currentUri ?: return) ?: return
        val app = context.applicationContext
        scope.launch { finishDisconnect(app, old) }
    }

    suspend fun disconnectForGoogle(context: Context, expectedUri: Uri): Boolean = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val old = beginDisconnect(expectedUri) ?: return@withContext false
        withContext(NonCancellable) { finishDisconnect(context.applicationContext, old) }
    }

    @Synchronized
    fun syncNow(context: Context) {
        val active = link ?: return
        if (status.value.busy) return
        if (!active.paused) return refresh(context)
        status.value = active.state(UiText(R.string.document_legacy_paused), busy = true)
        pending.value = DocumentPrompt(active.uri, ACCESS, Request.RESUME)
    }

    fun changed(context: Context) = refresh(context)

    @Synchronized
    fun refresh(context: Context) {
        val active = link ?: return
        if (active.paused) return
        val local = SyncNetwork.local(active.uri)
        if (!status.value.busy) {
            val message = if (!local && !SyncNetwork.allowed(context)) SyncNetwork.waiting(context)
                else UiText(R.string.exchange_file_sync_waiting)
            status.value = active.state(message)
        }
        documentWork.enqueue(context, local, OneTimeWorkRequestBuilder<DocumentWorker>())
    }

    private suspend fun syncFile(
        context: Context, uri: Uri, creating: Boolean, cipher: DocumentCipher?, checkLink: () -> Unit
    ) {
        val resolver = context.contentResolver
        withFileAccess(context, SyncNetwork.local(uri)) { checkNetwork ->
            fun verify() {
                if (!ProgressFiles.ready || ProgressFiles.uses(uri)) throw SecurityException()
                DocumentGrants.verify(resolver, uri, ACCESS)
                checkLink()
                checkNetwork()
            }
            transferFile(
                creating = creating,
                cipher = cipher,
                read = {
                    verify()
                    resolver.openInputStream(uri)?.use { it.readBounded(maxFileBytes) } ?: throw IOException()
                },
                write = { bytes ->
                    verify()
                    resolver.openOutputStream(uri, "wt")?.use { it.write(bytes) } ?: throw IOException()
                },
                export = { verify(); SleepStore.export(context) },
                merge = { verify(); SleepStore.merge(context, it) },
            )
        }
    }

    internal suspend fun run(context: Context): Boolean = lock.withLock {
        val active = link ?: return@withLock true
        if (active.paused) return@withLock true
        val local = SyncNetwork.local(active.uri)
        val coroutine = currentCoroutineContext()
        fun checkAccess() {
            coroutine.ensureActive()
            if (active !== link) throw CancellationException()
        }
        fun update(text: UiText, busy: Boolean = false) {
            synchronized(this) {
                if (active === link) status.value = active.state(text, busy)
            }
        }

        update(UiText(R.string.exchange_file_syncing), busy = true)
        try {
            val cipher = if (active.encrypted) DocumentCipher.fromPreferences(prefs(context).getString(FILE_KEY, null)) else null
            syncFile(context, active.uri, creating = false, cipher, ::checkAccess)
            synchronized(this) {
                checkAccess()
                update(UiText(R.string.exchange_file_synced))
            }
            true
        } catch (e: CancellationException) {
            update(if (!local && !SyncNetwork.allowed(context)) SyncNetwork.waiting(context)
                else UiText(R.string.exchange_sync_paused))
            throw e
        } catch (e: Exception) {
            update(when (e) {
                is NetworkUnavailable -> SyncNetwork.waiting(context)
                is UnlockFailed -> UiText(R.string.document_unlock_lost)
                is TooLarge -> UiText(R.string.exchange_file_size)
                is InvalidDocument -> UiText(R.string.exchange_diary_invalid)
                is SecurityException -> UiText(R.string.exchange_file_denied)
                is DocumentConflict -> UiText(R.string.exchange_file_conflict)
                else -> UiText(R.string.exchange_file_unavailable)
            })
            e is InvalidDocument || e is UnlockFailed || e is TooLarge || e is SecurityException
        }
    }
}

class DocumentWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if (!app.somna.privateStorageReady(applicationContext)) return@withContext Result.retry()
        documentWork.started(id)
        if (DocumentSync.run(applicationContext)) Result.success()
        else Result.retry()
    }
}
