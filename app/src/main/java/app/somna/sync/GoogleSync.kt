package app.somna.sync

import android.accounts.Account
import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.somna.R
import app.somna.data.SleepStore
import app.somna.i18n.UiText
import app.somna.network.NetworkUnavailable
import app.somna.network.SyncNetwork
import app.somna.sharing.SharingSync
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import java.io.IOException
import java.util.UUID
import java.util.zip.ZipException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

data class SyncState(
    val account: String? = null,
    val busy: Boolean = false,
    val message: UiText = UiText(R.string.exchange_local),
    val lastSync: Long? = null,
    val needsAuthorization: Boolean = false,
) {
    val connected: Boolean get() = account != null
}

private const val ONCE = "somna.drive.once"
private const val PERIODIC = "somna.drive.periodic"

internal fun authorization(email: String?): AuthorizationRequest =
    AuthorizationRequest.builder().setOptOutIncludingGrantedScopes(true).setRequestedScopes(listOf(Scope(DIARY_SCOPE))).apply {
        if (email == null) setPrompt(AuthorizationRequest.Prompt.SELECT_ACCOUNT)
        else setAccount(Account(email, "com.google"))
    }.build()

internal fun AuthorizationResult.requireToken(): String {
    if (hasResolution() || !hasDiaryScope(grantedScopes)) throw AccountMismatch()
    return accessToken ?: throw AccountMismatch()
}

internal fun errorMessage(error: Exception): UiText = when (error) {
    is AccountMismatch -> UiText(R.string.exchange_confirm_drive_account)
    is DriveError -> when (error.code) {
        401 -> UiText(R.string.exchange_confirm_drive)
        403 -> if (error.rateLimited) UiText(R.string.exchange_rate_limit)
            else UiText(R.string.exchange_drive_denied)
        429 -> UiText(R.string.exchange_rate_limit)
        else -> UiText(R.string.exchange_drive_code, error.code)
    }
    is ApiException -> when (error.statusCode) {
        CommonStatusCodes.DEVELOPER_ERROR -> UiText(R.string.exchange_oauth_required)
        CommonStatusCodes.NETWORK_ERROR -> UiText(R.string.exchange_google_offline)
        CommonStatusCodes.CANCELED -> UiText(R.string.exchange_connection_cancelled)
        else -> UiText(R.string.exchange_google_access)
    }
    is SnapshotTooLarge -> UiText(R.string.exchange_snapshot_size)
    is IllegalArgumentException, is ZipException -> UiText(R.string.exchange_snapshot_invalid)
    is IOException -> UiText(R.string.exchange_drive_offline)
    else -> UiText(R.string.exchange_incomplete)
}

object GoogleSync {
    private val mutableState = MutableStateFlow(SyncState())
    val state = mutableState.asStateFlow()
    private val lock = Mutex()
    private val work = DriveWork(ONCE, PERIODIC, DriveWorker::class.java)

    private class Session(val user: DriveUser) {
        val knownHashes = mutableSetOf<String>()
    }
    @Volatile private var session: Session? = null
    internal val ownerId: String? get() = session?.user?.permissionId

    private fun prefs(context: Context) = app.somna.security.privatePreferences(context, "somna.drive")

    fun init(context: Context) {
        val prefs = prefs(context)
        val email = prefs.getString("email", null) ?: return
        val id = prefs.getString("owner", null) ?: return
        session = Session(DriveUser(id, email))
        mutableState.value = SyncState(
            account = email,
            message = if (SyncNetwork.allowed(context)) UiText(R.string.exchange_sync_on) else SyncNetwork.waiting(context),
            lastSync = prefs.getLong("last", 0L).takeIf { it > 0 },
        )
        work.schedule(context)
    }

    internal fun matchesAccount(user: DriveUser): Boolean =
        listOfNotNull(ownerId, SharingSync.state.value.ownerId).all { it == user.permissionId }

    @Synchronized
    internal fun connect(context: Context, user: DriveUser) {
        if (app.somna.document.DocumentSync.state.value.let { it.busy || it.connected }) {
            connectionMessage(UiText(R.string.exchange_account_conflict))
            return
        }
        if (!matchesAccount(user)) {
            connectionMessage(UiText(R.string.exchange_account_conflict))
            return
        }
        val prefs = prefs(context)
        val saved = prefs.edit().apply {
            if (!prefs.contains("install")) putString("install", UUID.randomUUID().toString())
            putString("owner", user.permissionId)
            putString("email", user.emailAddress)
            remove("last")
        }.commit()
        if (!saved) {
            connectionMessage(UiText(R.string.protected_save_failed))
            return
        }
        session = Session(user)
        mutableState.value = SyncState(account = user.emailAddress)
        work.schedule(context)
        syncNow(context)
    }

    internal fun connectionMessage(text: UiText, busy: Boolean = false) {
        mutableState.update { it.copy(busy = busy, message = text) }
    }

    @Synchronized
    fun disconnect(context: Context) {
        val previous = session ?: return
        val saved = prefs(context).edit().remove("owner").remove("email").remove("last").commit()
        // Retain the owner constraint if the durable edit failed. Replacing the
        // session stops in-flight work. No retry should publish after disconnect.
        session = if (saved) null else Session(previous.user)
        mutableState.value = if (saved) SyncState(message = UiText(R.string.exchange_sync_off))
        else state.value.copy(busy = false, needsAuthorization = true, message = UiText(R.string.sharing_disconnect_failed))
        work.disconnect(context)
    }

    fun refresh(context: Context) = enqueue(context)
    fun changed(context: Context) = enqueue(context)
    fun syncNow(context: Context) = enqueue(context)

    @Synchronized
    private fun enqueue(context: Context) {
        if (session == null || state.value.needsAuthorization) return
        val message = if (SyncNetwork.allowed(context)) UiText(R.string.exchange_sync_waiting) else SyncNetwork.waiting(context)
        mutableState.update { it.copy(message = message) }
        work.enqueue(context)
    }

    // The same mutex covers periodic and on-demand jobs. A new local change
    // supersedes pending work. Already sent bytes are reconciled on the next pass.
    internal suspend fun run(context: Context): Boolean = lock.withLock {
        val active = session ?: return@withLock true
        val user = active.user
        if (state.value.needsAuthorization) return@withLock true
        fun verifyAccount() {
            if (active !== session) throw CancellationException()
        }
        fun checkAccess() {
            verifyAccount()
            SyncNetwork.requireAllowed(context)
        }
        val client = Identity.getAuthorizationClient(context)
        var token: String? = null
        try {
            synchronized(this) {
                verifyAccount()
                connectionMessage(UiText(R.string.exchange_syncing), busy = true)
            }
            val done = SyncNetwork.guarded(context) {
                val access = client.authorize(authorization(user.emailAddress)).await().requireToken()
                token = access
                val install = checkNotNull(prefs(context).getString("install", null))
                replicate(
                    drive = Drive(access, ::checkAccess),
                    ownerId = user.permissionId,
                    filename = "somna-v1-$install.json.gz",
                    knownHashes = active.knownHashes,
                    export = { verifyAccount(); SleepStore.export(context) },
                    merge = { verifyAccount(); SleepStore.merge(context, it) },
                )
            }
            currentCoroutineContext().ensureActive()
            synchronized(this) {
                verifyAccount()
                if (done) {
                    val now = System.currentTimeMillis()
                    check(prefs(context).edit().putLong("last", now).commit())
                    mutableState.value = SyncState(user.emailAddress, message = UiText(R.string.exchange_synced), lastSync = now)
                } else {
                    connectionMessage(UiText(R.string.exchange_more_changes))
                }
            }
            done
        } catch (cancelled: CancellationException) {
            synchronized(this) {
                if (session === active) connectionMessage(SyncNetwork.waiting(context))
            }
            throw cancelled
        } catch (error: Exception) {
            if (error is DriveError && error.code == 401 && token != null && SyncNetwork.allowed(context)) {
                client.clearToken(ClearTokenRequest.builder().setToken(checkNotNull(token)).build())
            }
            val ask = error is AccountMismatch || (error is DriveError && error.code == 401) ||
                (error is ApiException && error.statusCode == CommonStatusCodes.SIGN_IN_REQUIRED)
            val permanent = ask || error is SnapshotTooLarge || error is IllegalArgumentException || error is ZipException
            synchronized(this) {
                verifyAccount()
                mutableState.update { it.copy(
                    message = if (error is NetworkUnavailable) SyncNetwork.waiting(context) else errorMessage(error),
                    needsAuthorization = ask,
                ) }
            }
            permanent
        } finally {
            synchronized(this) {
                if (session === active) mutableState.update { it.copy(busy = false) }
            }
        }
    }
}

class DriveWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if (!app.somna.privateStorageReady(applicationContext)) return@withContext Result.retry()
        if (GoogleSync.run(applicationContext)) Result.success() else Result.retry()
    }
}
