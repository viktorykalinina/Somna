package app.somna.sharing

import android.content.Context
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.somna.R
import app.somna.i18n.UiText
import app.somna.network.NetworkUnavailable
import app.somna.network.SyncNetwork
import app.somna.progressfile.ProgressFiles
import app.somna.security.privatePreferences
import app.somna.sync.AccountMismatch
import app.somna.sync.Drive
import app.somna.sync.DriveError
import app.somna.sync.DriveUser
import app.somna.sync.DriveWork
import app.somna.sync.GoogleSync
import app.somna.sync.errorMessage
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

private const val ONCE = "somna.sharing.changed"
private const val PERIODIC = "somna.sharing.refresh"

object SharingSync {
    private class Session(val user: DriveUser, @Volatile var publication: Publication) {
        val uploads = UploadGuard()
        // Keep picker grants usable during Drive indexing without persisting incoming data.
        var awaitingIndex = emptySet<String>()
        @Volatile var revocationVersion = 0L
        @Volatile var saveFailed = false
    }
    private class SaveFailure : Exception()
    private sealed interface Action {
        data object Refresh : Action
        data class Receive(val selected: Set<String>) : Action
        data class Grant(val email: String, val expectedReader: String?, val version: Long) : Action
        data class Revoke(val reader: String) : Action
    }

    private val status = MutableStateFlow(SharingState())
    val state = status.asStateFlow()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val work = DriveWork(ONCE, PERIODIC, SharingWorker::class.java)
    @Volatile private var session: Session? = null

    private fun prefs(context: Context) = privatePreferences(context, "somna.sharing")

    private fun save(context: Context, user: DriveUser, publication: Publication): Boolean = runCatching {
        prefs(context).edit().putString("owner", user.permissionId).putString("email", user.emailAddress)
            .putString("publication", Json.encodeToString(publication))
            .remove("enabled").remove("paused").commit()
    }.getOrDefault(false)

    @Synchronized
    fun init(context: Context) {
        val prefs = prefs(context)
        val id = prefs.getString("owner", null) ?: return
        val email = prefs.getString("email", null) ?: return
        val publication = runCatching {
            prefs.getString("publication", null)?.let { Json.decodeFromString<Publication>(it) } ?: Publication(
                Json.decodeFromString(prefs.getString("enabled", null) ?: "{}"),
                Json.decodeFromString(prefs.getString("paused", null) ?: "{}"),
            )
        }.getOrDefault(Publication())
        session = Session(DriveUser(id, email), publication)
        status.value = SharingState(
            account = email,
            ownerId = id,
            recipients = publication.visible(emptyList()),
            message = if (SyncNetwork.allowed(context)) UiText(R.string.exchange_sharing_on) else SyncNetwork.waiting(context),
        )
        work.schedule(context)
    }

    @Synchronized
    internal fun acceptsManualFiles(): Boolean = session == null && !state.value.disconnectPending

    @Synchronized
    internal fun connect(context: Context, user: DriveUser, refresh: Boolean = true): Boolean {
        if (state.value.disconnectPending) return false
        if (ProgressFiles.state.value.connected || ProgressFiles.state.value.busy) {
            message(UiText(R.string.sharing_switch_from_files))
            return false
        }
        val id = user.permissionId
        if (listOfNotNull(session?.user?.permissionId, GoogleSync.ownerId).any { it != id }) {
            message(UiText(R.string.exchange_same_account))
            return false
        }
        val publication = session?.publication ?: Publication()
        if (!save(context, user, publication)) {
            message(UiText(R.string.exchange_sharing_save_failed))
            return false
        }
        val previous = session
        session = Session(user, publication)
        previous?.uploads?.stop()
        status.value = SharingState(account = user.emailAddress, ownerId = id,
            recipients = publication.visible(emptyList()), message = UiText(R.string.exchange_sharing_on))
        work.schedule(context)
        if (refresh) syncNow(context)
        return true
    }

    @Synchronized
    fun disconnect(context: Context) {
        val previous = session
        session = null
        previous?.uploads?.stop()
        val cleared = runCatching { prefs(context).edit().clear().commit() }.getOrDefault(false)
        status.value = status.value.afterDisconnect(cleared)
        work.disconnect(context)
    }

    internal fun message(text: UiText, busy: Boolean = false) {
        status.update { if (it.disconnectPending) it else it.copy(busy = busy, message = text) }
    }

    @Synchronized
    fun changed(context: Context) {
        if (!session?.publication?.enabled.isNullOrEmpty()) enqueue(context)
    }

    fun refresh(context: Context) = enqueue(context)

    fun syncNow(context: Context) = enqueue(context)

    @Synchronized
    private fun enqueue(context: Context) {
        if (session == null || state.value.needsAuthorization) return
        if (!SyncNetwork.allowed(context)) {
            status.update { it.copy(people = emptyList(), message = SyncNetwork.waiting(context)) }
        }
        work.enqueue(context)
    }

    @Synchronized
    fun grant(context: Context, email: String, expectedReader: String?, expectedOwner: String) {
        val active = session ?: return
        if (active.user.permissionId != expectedOwner) return
        val target = email.trim()
        val expected = expectedReader ?: state.value.recipients.firstOrNull { it.email.equals(target, true) }?.id
        submit(context, Action.Grant(target, expected, active.revocationVersion))
    }

    fun revoke(context: Context, permissionId: String) = submit(context, Action.Revoke(permissionId))

    @Synchronized
    internal fun receive(context: Context, owner: String, selected: Set<String>, pickerToken: String) {
        val active = session ?: throw AccountMismatch()
        if (active.user.permissionId != owner) throw AccountMismatch()
        val app = context.applicationContext
        message(UiText(R.string.exchange_checking), busy = true)
        scope.launch {
            if (!exchange(app, active, Action.Receive(selected), pickerToken)) enqueue(app)
        }
    }

    // Explicit grant/revoke operations never enter a retry queue or a worker's data.
    @Synchronized
    private fun submit(context: Context, action: Action) {
        val active = session ?: return
        val app = context.applicationContext
        if (action is Action.Revoke) {
            val reader = state.value.recipients.firstOrNull { it.id == action.reader } ?: return
            active.revocationVersion++
            // Stop immediately, even if persistence fails. Still attempt the explicit
            // remote revoke when online, so Drive can block all devices.
            active.publication = active.publication.pause(reader.id, reader.email, reader.fileIds)
            active.uploads.stop(reader.id)
            active.saveFailed = !save(app, active.user, active.publication)
            status.update { it.copy(recipients = active.publication.visible(it.recipients),
                message = if (active.saveFailed) UiText(R.string.exchange_sharing_save_failed) else it.message) }
        }
        if (state.value.needsAuthorization) return
        if (!SyncNetwork.allowed(app)) {
            val note = when {
                active.saveFailed -> UiText(R.string.exchange_sharing_save_failed)
                action is Action.Revoke -> UiText(R.string.exchange_revoke_offline, SyncNetwork.waiting(app))
                else -> UiText(R.string.exchange_grant_offline, SyncNetwork.waiting(app))
            }
            status.update { it.copy(people = emptyList(), message = note) }
            return
        }
        status.update { it.copy(people = emptyList(), busy = true, message = UiText(R.string.exchange_checking)) }
        scope.launch { exchange(app, active, action) }
    }

    @Synchronized
    private fun changePublication(
        context: Context, active: Session, restrictive: Boolean = false, change: (Publication) -> Publication,
    ) {
        if (session !== active) throw CancellationException()
        val publication = change(active.publication)
        active.saveFailed = !save(context, active.user, publication)
        if (active.saveFailed) {
            if (restrictive) active.publication = publication
            throw SaveFailure()
        }
        active.publication = publication
    }

    internal suspend fun run(context: Context): Boolean {
        val active = session ?: return true
        return exchange(context, active, Action.Refresh)
    }

    private suspend fun exchange(
        context: Context, active: Session, action: Action, pickerToken: String? = null,
    ): Boolean = lock.withLock {
        if (active !== session || (state.value.needsAuthorization && pickerToken == null)) return@withLock true
        val owner = active.user
        val client = Identity.getAuthorizationClient(context)
        var token: String? = null
        var permissionConfirmed = false
        fun checkSession() {
            if (active !== session) throw CancellationException()
            if (GoogleSync.ownerId?.let { it != owner.permissionId } == true) throw AccountMismatch()
        }

        fun check() {
            checkSession()
            if (action is Action.Grant && !permissionConfirmed && action.version != active.revocationVersion) {
                throw PendingRevocation()
            }
            SyncNetwork.requireAllowed(context)
        }
        try {
            synchronized(this) {
                checkSession()
                message(UiText(R.string.exchange_refreshing_totals), busy = true)
            }
            SyncNetwork.guarded(context) {
                check()
                // Use the fresh grant from Picker directly. Never save it in settings or worker data.
                val access = pickerToken ?: client.authorize(shareRequest(owner.emailAddress)).await().sharingToken()
                token = access
                if (Drive(access, ::check).owner().permissionId != owner.permissionId) throw AccountMismatch()
                val drive = ProgressDrive(access, ::check,
                    newFileName = ContextCompat.getString(context, R.string.exchange_daily_filename),
                    invitationMessage = { link ->
                        ContextCompat.getString(context, R.string.sharing_invitation_message).format(link)
                    })
                val exchange = ProgressExchange(drive, owner, active.uploads)
                when (action) {
                    is Action.Grant -> {
                        if (action.version != active.revocationVersion ||
                            action.expectedReader?.let { it in active.publication.pending } == true ||
                            active.publication.pending.values.any { it.equals(action.email, true) }) {
                            throw PendingRevocation()
                        }
                        val binding = exchange.grant(action.email, action.expectedReader)
                        changePublication(context, active) {
                            if (action.version != active.revocationVersion) throw PendingRevocation()
                            it.allow(binding, action.email)
                        }
                        permissionConfirmed = true
                    }
                    is Action.Revoke -> {
                        val paused = active.publication
                        exchange.revoke(action.reader, paused.pausedFiles[action.reader].orEmpty(), paused.pending[action.reader])
                        changePublication(context, active) { it.confirmed(action.reader) }
                        permissionConfirmed = true
                        synchronized(this) {
                            if (session === active) status.update { current ->
                                current.copy(recipients = current.recipients.filterNot { it.id == action.reader })
                            }
                        }
                    }
                    is Action.Receive, Action.Refresh -> Unit
                }
                val requested = (action as? Action.Receive)?.selected.orEmpty()
                val listed = drive.files()
                val listedIds = listed.mapTo(mutableSetOf()) { it.id }
                val selected = exchange.selectedFiles(requested + (active.awaitingIndex - listedIds))
                active.awaitingIndex = selected.mapTo(mutableSetOf()) { it.id } - listedIds
                val files = (selected + listed).distinctBy { it.id }
                val snapshot = active.publication
                val disabled = if (snapshot.enabled.isEmpty() || action is Action.Revoke || action is Action.Receive) emptySet() else {
                    exchange.publish(snapshot.enabled, dailyTotals(context), snapshot.addresses,
                        onDisabled = { file -> changePublication(context, active, restrictive = true) { it.disable(file) } },
                        stillEnabled = { file, reader -> session === active && active.publication.permits(file, reader) },
                    )
                }
                synchronized(this) {
                    check()
                    val publication = active.publication
                    val readers = exchange.recipients(files, publication.enabled)
                    status.update { it.copy(recipients = publication.visible(readers)) }
                }
                val people = exchange.people(files)
                val loaded = exchange.loadedFiles
                currentCoroutineContext().ensureActive()
                val result = when {
                    active.saveFailed -> UiText(R.string.exchange_sharing_save_failed)
                    disabled.isNotEmpty() -> UiText(R.string.exchange_permissions_changed)
                    action is Action.Grant -> UiText(R.string.exchange_shared)
                    action is Action.Revoke -> UiText(R.string.exchange_revoked)
                    action is Action.Receive && requested.none { it in loaded } -> UiText(R.string.sharing_wrong_invite)
                    action is Action.Receive && loaded.containsAll(requested) ->
                        UiText(R.string.sharing_invite_received)
                    exchange.omitted -> UiText(R.string.exchange_unavailable_totals)
                    else -> UiText(R.string.exchange_totals_updated)
                }
                synchronized(this) {
                    check()
                    status.update {
                        it.copy(people = people, loadedFiles = loaded, busy = false, needsAuthorization = false, message = result,
                            lastSync = System.currentTimeMillis())
                    }
                }
                true
            }
        } catch (e: CancellationException) {
            synchronized(this) {
                if (active === session && !SyncNetwork.allowed(context)) {
                    status.update { it.copy(people = emptyList(), message = SyncNetwork.waiting(context)) }
                }
            }
            throw e
        } catch (e: Exception) {
            val unauthorized = e is DriveError && e.code == 401
            if (unauthorized && token != null && SyncNetwork.allowed(context)) {
                client.clearToken(ClearTokenRequest.builder().setToken(checkNotNull(token)).build())
            }
            val ask = unauthorized || e is AccountMismatch ||
                (e is ApiException && e.statusCode == CommonStatusCodes.SIGN_IN_REQUIRED)
            val detail = when (e) {
                is NetworkUnavailable -> SyncNetwork.waiting(context)
                is PendingRevocation -> UiText(R.string.exchange_revoke_first)
                is InvalidAddress -> UiText(R.string.exchange_other_google_account)
                is ChangedPermissions -> UiText(R.string.exchange_check_permissions)
                is UnreadableProgress -> UiText(R.string.exchange_invalid_totals)
                is IllegalArgumentException -> UiText(R.string.sharing_metadata_error)
                is DriveError -> when {
                    action is Action.Grant && e.code == 400 -> UiText(R.string.sharing_invite_address_error)
                    action is Action.Grant && e.code == 403 && !e.rateLimited -> UiText(R.string.sharing_invite_denied)
                    else -> errorMessage(e)
                }
                else -> errorMessage(e)
            }
            val text = if (active.saveFailed) UiText(R.string.exchange_sharing_save_failed) else when (action) {
                is Action.Revoke -> UiText(
                    if (permissionConfirmed) R.string.exchange_revoke_confirmed else R.string.exchange_revoke_unconfirmed,
                    detail,
                )
                is Action.Grant -> UiText(
                    if (permissionConfirmed) R.string.exchange_grant_confirmed else R.string.exchange_grant_unconfirmed,
                    detail,
                )
                is Action.Receive, Action.Refresh -> detail
            }
            synchronized(this) {
                if (active === session) {
                    status.update { it.copy(people = emptyList(), needsAuthorization = ask, busy = false, message = text) }
                    // Only refresh the data after a confirmed permission change.
                    // A worker never repeats the grant or revoke operation.
                    if (permissionConfirmed && !ask) work.enqueue(context)
                }
            }
            ask || e is IllegalArgumentException || e is UnreadableProgress
        } finally {
            synchronized(this) {
                if (active === session) status.update { it.copy(busy = false) }
            }
        }
    }
}

class SharingWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if (!app.somna.privateStorageReady(applicationContext)) return@withContext Result.retry()
        if (SharingSync.run(applicationContext)) Result.success() else Result.retry()
    }
}
