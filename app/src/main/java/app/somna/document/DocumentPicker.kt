package app.somna.document

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import app.somna.R
import app.somna.i18n.UiText

@Composable
fun rememberDocumentConnect(): (Boolean) -> Unit {
    val context = LocalContext.current.applicationContext
    val prompt by DocumentSync.prompt.collectAsState()
    prompt?.let { DocumentSecurityDialog(it) }
    var confirmation by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var pending by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val creating = pending
        pending = null
        val data = result.data
        val uri = data?.data
        if (result.resultCode == Activity.RESULT_OK && creating != null && data != null && uri != null) {
            DocumentSync.connect(context, uri, data.flags, creating)
        }
    }
    confirmation?.let { create ->
        AlertDialog(
            onDismissRequest = { confirmation = null },
            title = { Text(stringResource(if (create) R.string.exchange_create_diary_title else R.string.exchange_merge_diary_title)) },
            text = {
                Text(
                    stringResource(R.string.document_private_location) + "\n\n" +
                        stringResource(if (create) R.string.document_secure_create else R.string.document_secure_open),
                    Modifier.verticalScroll(rememberScrollState()),
                )
            },
            dismissButton = { TextButton(onClick = { confirmation = null }) { Text(stringResource(R.string.exchange_cancel)) } },
            confirmButton = {
                TextButton(onClick = {
                    confirmation = null
                    pending = create
                    val action = if (create) Intent.ACTION_CREATE_DOCUMENT else Intent.ACTION_OPEN_DOCUMENT
                    val intent = Intent(action).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        addFlags(ACCESS or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                        type = if (create) "application/octet-stream" else "*/*"
                        if (create) putExtra(Intent.EXTRA_TITLE, "Somna.somna")
                    }
                    try {
                        launcher.launch(intent)
                    } catch (_: ActivityNotFoundException) {
                        pending = null
                        DocumentSync.pickerError(UiText(R.string.exchange_picker_missing))
                    } catch (_: SecurityException) {
                        pending = null
                        DocumentSync.pickerError(UiText(R.string.exchange_picker_denied))
                    }
                }) { Text(stringResource(R.string.exchange_continue)) }
            },
        )
    }
    return { create -> if (pending == null) confirmation = create }
}

@Composable
private fun DocumentSecurityDialog(prompt: DocumentPrompt) {
    val context = LocalContext.current.applicationContext
    val creating = prompt.request == Request.CREATE
    val encrypted = creating || prompt.request == Request.OPEN
    // Passwords must not enter a saved state bundle, URI, log or worker input.
    var password by remember(prompt) { mutableStateOf("") }
    var repeat by remember(prompt) { mutableStateOf("") }
    val valid = when {
        creating -> password.length in MIN_PASSWORD..MAX_PASSWORD && password.isNotBlank() && password == repeat
        encrypted -> password.isNotEmpty()
        else -> true
    }
    AlertDialog(
        properties = DialogProperties(securePolicy = if (encrypted) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit),
        onDismissRequest = { DocumentSync.cancel(prompt) },
        title = {
            Text(stringResource(when (prompt.request) {
                Request.CREATE -> R.string.document_password_create
                Request.OPEN -> R.string.document_password_unlock
                Request.LEGACY, Request.RESUME -> R.string.document_legacy_title
            }))
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (encrypted) {
                    if (creating) Text(stringResource(R.string.document_password_hint, MIN_PASSWORD, MAX_PASSWORD))
                    else Text(stringResource(R.string.document_unlock_hint))
                    if (prompt.rejected) Text(stringResource(R.string.document_wrong_password),
                        color = MaterialTheme.colorScheme.error)
                    SecretField(password, R.string.document_password) { password = it }
                    if (creating) {
                        SecretField(repeat, R.string.document_password_repeat) { repeat = it }
                        if (repeat.isNotEmpty() && password != repeat) {
                            Text(stringResource(R.string.document_password_mismatch), color = MaterialTheme.colorScheme.error)
                        }
                    }
                } else {
                    Text(stringResource(R.string.document_legacy_details))
                    Text(stringResource(R.string.document_legacy_alternative))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val input = password.toCharArray()
                password = ""
                repeat = ""
                DocumentSync.confirm(context, prompt, input)
            }, enabled = valid) {
                Text(stringResource(when (prompt.request) {
                    Request.CREATE -> R.string.document_encrypt
                    Request.OPEN -> R.string.document_unlock
                    Request.LEGACY, Request.RESUME -> R.string.document_legacy_confirm
                }))
            }
        },
        dismissButton = {
            TextButton(onClick = { DocumentSync.cancel(prompt) }) { Text(stringResource(R.string.exchange_cancel)) }
        },
    )
}

@Composable
private fun SecretField(value: String, label: Int, change: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { if (it.length <= MAX_PASSWORD) change(it) },
        label = { Text(stringResource(label)) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        visualTransformation = PasswordVisualTransformation(),
    )
}
