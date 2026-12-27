package app.somna.sync

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.somna.R
import app.somna.document.DocumentSync
import app.somna.i18n.UiText
import app.somna.network.NetworkUnavailable
import app.somna.network.SyncNetwork
import app.somna.sharing.SharingSync
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

// Never put an address, a document URI or a token in saved instance state.
internal class AccountRequest : ViewModel() {
    var file: android.net.Uri? = null
    var pending by mutableStateOf<DriveUser?>(null)
    var waitingForGoogle = false

    override fun onCleared() {
        // The Activity may be finished without a result while the system chooser is visible.
        if (waitingForGoogle || pending != null) {
            GoogleSync.connectionMessage(UiText(R.string.exchange_interrupted))
        }
    }
}

@Composable
fun rememberGoogleConnect(): () -> Unit {
    val context = LocalContext.current
    val model = viewModel<AccountRequest>()
    val app = context.applicationContext

    fun request(block: suspend () -> Unit) {
        model.viewModelScope.launch {
            GoogleSync.connectionMessage(UiText(R.string.exchange_drive_checking), busy = true)
            try {
                SyncNetwork.guarded(context, block)
            } catch (cancelled: CancellationException) {
                GoogleSync.connectionMessage(UiText(R.string.exchange_interrupted))
                throw cancelled
            } catch (error: Exception) {
                GoogleSync.connectionMessage(if (error is NetworkUnavailable) SyncNetwork.waiting(context) else errorMessage(error))
            }
        }
    }

    suspend fun identify(result: AuthorizationResult) {
        val token = result.requireToken()
        val user = withContext(Dispatchers.IO) { Drive(token, { SyncNetwork.requireAllowed(app) }).owner() }
        if (!GoogleSync.matchesAccount(user)) throw AccountMismatch()
        model.pending = user
        GoogleSync.connectionMessage(UiText(R.string.exchange_confirm_connection), busy = true)
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        if (!model.waitingForGoogle) return@rememberLauncherForActivityResult
        model.waitingForGoogle = false
        if (it.resultCode == Activity.RESULT_OK) {
            request {
                identify(Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(it.data))
            }
        } else {
            GoogleSync.connectionMessage(UiText(R.string.exchange_connection_cancelled))
        }
    }

    model.pending?.let { user ->
        val cancel = {
            model.pending = null
            GoogleSync.connectionMessage(UiText(R.string.exchange_connection_cancelled))
        }
        AlertDialog(
            onDismissRequest = cancel,
            title = { Text(stringResource(R.string.exchange_merge_title)) },
            text = {
                Text(
                    stringResource(R.string.exchange_merge_details, user.emailAddress) +
                        if (model.file != null) "\n\n" + stringResource(R.string.account_switch_file) else ""
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    model.pending = null
                    val file = model.file
                    model.viewModelScope.launch(Dispatchers.IO) {
                        try {
                            if (!GoogleSync.matchesAccount(user)) throw AccountMismatch()
                            if (file != null && !DocumentSync.disconnectForGoogle(app, file)) {
                                return@launch GoogleSync.connectionMessage(UiText(R.string.account_switch_failed))
                            }
                            GoogleSync.connect(app, user)
                        } catch (e: CancellationException) {
                            GoogleSync.connectionMessage(UiText(R.string.exchange_interrupted))
                            throw e
                        } catch (e: Exception) {
                            GoogleSync.connectionMessage(errorMessage(e))
                        }
                    }
                }) { Text(stringResource(R.string.exchange_connect)) }
            },
            dismissButton = { TextButton(onClick = cancel) { Text(stringResource(R.string.exchange_cancel)) } },
        )
    }

    return connect@{
        if (GoogleSync.state.value.busy || SharingSync.state.value.busy || DocumentSync.state.value.busy) return@connect
        model.file = DocumentSync.currentUri
        request {
            val auth = authorization(GoogleSync.state.value.account ?: SharingSync.state.value.account)
            val result = Identity.getAuthorizationClient(context).authorize(auth).await()
            if (result.hasResolution()) {
                val intent = checkNotNull(result.pendingIntent)
                SyncNetwork.requireAllowed(context)
                model.waitingForGoogle = true
                launcher.launch(IntentSenderRequest.Builder(intent).build())
                GoogleSync.connectionMessage(UiText(R.string.exchange_select_account), busy = true)
            } else {
                identify(result)
            }
        }
    }
}
