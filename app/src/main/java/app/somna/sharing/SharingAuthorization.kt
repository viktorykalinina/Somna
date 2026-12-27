package app.somna.sharing

import android.accounts.Account
import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.somna.R
import app.somna.i18n.UiText
import app.somna.network.NetworkUnavailable
import app.somna.network.SyncNetwork
import app.somna.progressfile.ProgressFiles
import app.somna.sync.AccountMismatch
import app.somna.sync.Drive
import app.somna.sync.GoogleSync
import app.somna.sync.errorMessage
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationRequest.ResourceParameter
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

private const val FILE_SCOPE = "https://www.googleapis.com/auth/drive.file"

internal fun pickedIds(value: String?): Set<String> {
    val ids = value.orEmpty().split(',').map { it.trim() }
    return if (ids.all { InviteLink.parse(it) == it }) ids.toSet() else emptySet()
}

internal fun matchesInvitation(expected: String?, selected: Set<String>): Boolean =
    selected.isNotEmpty() && (expected == null || selected == setOf(expected))

internal fun verifySharingOwner(returned: String, vararg expected: String?) {
    if (returned.isBlank() || expected.any { it != null && it != returned }) throw AccountMismatch()
}

// Picker authorizes Drive access, not the reader role in Somna. Do not store
// the first account or schedule work until an invited file matches this user.
internal suspend fun verifyFirstInvitation(
    exchange: ProgressExchange,
    selected: Set<String>,
    onVerified: (Set<String>) -> Unit,
): Boolean {
    val incoming = try {
        exchange.selectedFiles(selected)
    } catch (_: IllegalArgumentException) {
        return false
    }
    if (incoming.isEmpty()) return false
    onVerified(incoming.mapTo(mutableSetOf()) { it.id })
    return true
}

internal fun shareRequest(email: String?, picker: Boolean = false, fileId: String? = null): AuthorizationRequest =
    AuthorizationRequest.builder()
        .setOptOutIncludingGrantedScopes(true)
        .setRequestedScopes(listOf(Scope(FILE_SCOPE)))
        .apply {
            if (email != null) setAccount(Account(email, "com.google"))
            if (picker) {
                setPrompt(AuthorizationRequest.Prompt.CONSENT)
                addResourceParameter(ResourceParameter.PICKER_OAUTH_TRIGGER, "true")
                if (fileId == null) addResourceParameter(ResourceParameter.PICKER_ALLOW_MULTIPLE, "true")
                else addResourceParameter(ResourceParameter.PICKER_FILE_IDS, fileId)
                addResourceParameter(ResourceParameter.PICKER_MIMETYPES, "application/json")
            } else if (email == null) {
                setPrompt(AuthorizationRequest.Prompt.SELECT_ACCOUNT)
            }
        }.build()

internal fun AuthorizationResult.sharingToken(): String {
    if (hasResolution() || FILE_SCOPE !in grantedScopes) throw AccountMismatch()
    return accessToken?.takeIf { it.isNotBlank() } ?: throw AccountMismatch()
}

@Composable
fun rememberSharingConnect(onConnected: (String) -> Unit = {}): () -> Unit {
    val launch = rememberSharingAuthorization(picker = false, onConnected = onConnected)
    return { launch(null) }
}

@Composable
fun rememberSharingPicker(): (String?) -> Unit = rememberSharingAuthorization(picker = true) {}

@Composable
private fun rememberSharingAuthorization(picker: Boolean, onConnected: (String) -> Unit): (String?) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var expectedOwner by remember { mutableStateOf<String?>(null) }
    var requestedFile by remember { mutableStateOf<String?>(null) }
    // A recreated activity must never turn a scoped invitation into an unrestricted pick.
    var targeted by rememberSaveable { mutableStateOf(false) }

    fun request(block: suspend () -> Unit) {
        scope.launch {
            SharingSync.message(UiText(R.string.exchange_google_checking), busy = true)
            try {
                SyncNetwork.guarded(context, block)
            } catch (error: CancellationException) {
                SharingSync.message(UiText(R.string.exchange_interrupted))
                throw error
            } catch (error: Exception) {
                SharingSync.message(if (error is NetworkUnavailable) SyncNetwork.waiting(context) else errorMessage(error))
            }
        }
    }

    suspend fun authorize(result: AuthorizationResult) {
        if (SharingSync.state.value.disconnectPending) return
        val token = result.sharingToken()
        val user = withContext(Dispatchers.IO) { Drive(token, { SyncNetwork.requireAllowed(context) }).owner() }
        verifySharingOwner(user.permissionId, expectedOwner, GoogleSync.ownerId, SharingSync.state.value.ownerId)
        if (ProgressFiles.state.value.connected || ProgressFiles.state.value.busy) {
            SharingSync.message(UiText(R.string.sharing_switch_from_files))
            return
        }
        if (picker) {
            val selected = pickedIds(result.tokenResponseParams?.getString("picked_file_ids"))
            when {
                selected.isEmpty() -> SharingSync.message(UiText(R.string.exchange_none_selected))
                (targeted && requestedFile == null) || !matchesInvitation(requestedFile, selected) ->
                    SharingSync.message(UiText(R.string.sharing_wrong_invite))
                SharingSync.state.value.connected ->
                    SharingSync.receive(context, user.permissionId, selected, token)
                else -> {
                    val drive = ProgressDrive(token, { SyncNetwork.requireAllowed(context) })
                    val valid = verifyFirstInvitation(ProgressExchange(drive, user), selected) { ids ->
                        SyncNetwork.requireAllowed(context)
                        verifySharingOwner(user.permissionId, expectedOwner, GoogleSync.ownerId, SharingSync.state.value.ownerId)
                        if (SharingSync.state.value.connected || SharingSync.connect(context, user, refresh = false)) {
                            SharingSync.receive(context, user.permissionId, ids, token)
                        }
                    }
                    if (!valid) SharingSync.message(UiText(R.string.sharing_wrong_invite))
                }
            }
        } else if (SharingSync.connect(context, user)) {
            onConnected(user.permissionId)
        }
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        if (it.resultCode == Activity.RESULT_OK) {
            request { authorize(Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(it.data)) }
        } else {
            SharingSync.message(UiText(R.string.exchange_cancelled))
        }
    }
    return start@{ fileId ->
        val sharing = SharingSync.state.value
        val personal = GoogleSync.state.value
        if (sharing.disconnectPending || sharing.busy || personal.busy ||
            ProgressFiles.state.value.connected || ProgressFiles.state.value.busy) return@start
        expectedOwner = sharing.ownerId ?: GoogleSync.ownerId
        requestedFile = fileId
        targeted = fileId != null
        val email = sharing.account ?: personal.account
        request {
            if (fileId != null && InviteLink.parse(fileId) != fileId) {
                SharingSync.message(UiText(R.string.sharing_wrong_invite))
                return@request
            }
            if (expectedOwner != null && email.isNullOrBlank()) throw AccountMismatch()
            val auth = Identity.getAuthorizationClient(context).authorize(shareRequest(email, picker, fileId)).await()
            if (auth.hasResolution()) {
                SyncNetwork.requireAllowed(context)
                launcher.launch(IntentSenderRequest.Builder(checkNotNull(auth.pendingIntent)).build())
                // The external activity can be recreated or replaced by another
                // incoming invitation, so it must not hold the global busy flag.
                SharingSync.message(UiText(R.string.exchange_confirm_google))
            } else {
                authorize(auth)
            }
        }
    }
}
