package app.somna.progressfile

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.NoteAdd
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.somna.R
import app.somna.document.READ
import app.somna.document.ACCESS as WRITE
import app.somna.ui.*

private const val FILE_NAME = "Somna-days.json"

@Composable
fun ProgressFilePanel() {
    val context = LocalContext.current
    val app = context.applicationContext
    val state by ProgressFiles.state.collectAsState()
    var create by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    var remove by rememberSaveable { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val label = pending
        pending = null
        val data = result.data
        val uri = data?.data
        if (result.resultCode == Activity.RESULT_OK && label != null && data != null && uri != null) {
            ProgressFiles.connect(app, uri, data.flags, label.ifEmpty { null })
        }
    }
    val enabled = !state.busy && pending == null
    Panel {
        Section(stringResource(R.string.exchange_file_sharing))
        Hint(stringResource(R.string.exchange_file_sharing_hint))
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (state.outgoing) {
            Text(stringResource(R.string.exchange_my_totals), fontWeight = FontWeight.SemiBold)
            Hint(stringResource(R.string.exchange_viewer_role))
            TextButton({ remove = "" }, enabled = enabled) { Text(stringResource(R.string.exchange_stop_updates), color = Red) }
        } else {
            Action(stringResource(R.string.exchange_create_totals), Icons.AutoMirrored.Rounded.NoteAdd, enabled) { create = true }
        }
        (state.waiting ?: state.message)?.let { Hint(it.resolve(context)) }
        HorizontalDivider(color = Soft)
        Text(stringResource(R.string.exchange_others_totals), fontWeight = FontWeight.SemiBold)
        Hint(stringResource(R.string.exchange_add_totals_hint))
        state.sources.forEach { (id, label) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(label, fontWeight = FontWeight.Medium)
                    if (state.waiting == null && !state.busy && state.people.none { it.id == id }) {
                        Hint(stringResource(R.string.exchange_file_hidden), color = Red)
                    }
                }
                TextButton({ remove = id }, enabled = enabled) { Text(stringResource(R.string.exchange_remove)) }
            }
        }
        OutlinedButton({ name = ""; create = false }, Modifier.fillMaxWidth(), enabled = enabled, shape = ButtonShape) {
            Text(stringResource(R.string.exchange_add_file))
        }
        if (state.connected) TextButton({ ProgressFiles.refresh(app) }, enabled = enabled) {
            Text(stringResource(R.string.exchange_refresh_files))
        }
    }
    create?.let { writing ->
        val label = name.trim()
        val self = stringResource(R.string.exchange_self)
        val valid = writing || (validName(label) && !label.equals(self, true) &&
            state.sources.values.none { it.equals(label, true) })
        AlertDialog(
            onDismissRequest = { create = null },
            title = { Text(stringResource(if (writing) R.string.exchange_create_totals_title else R.string.exchange_add_person_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (writing) {
                        Hint(stringResource(R.string.exchange_choose_private_folder, FILE_NAME))
                        Hint(stringResource(R.string.exchange_viewer_details))
                        Hint(stringResource(R.string.exchange_drive_identity))
                    } else {
                        OutlinedTextField(name, { if (it.length <= 48) name = it }, singleLine = true,
                            label = { Text(stringResource(R.string.exchange_comparison_name)) }, shape = ButtonShape)
                        if (label.isNotEmpty() && !valid) Hint(stringResource(R.string.exchange_different_name), color = Red)
                        Hint(stringResource(R.string.exchange_choose_totals))
                    }
                }
            },
            confirmButton = {
                TextButton({
                    create = null
                    pending = if (writing) "" else label
                    val intent = Intent(if (writing) Intent.ACTION_CREATE_DOCUMENT else Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or (if (writing) WRITE else READ))
                        .setType(if (writing) "application/json" else "*/*")
                    if (writing) intent.putExtra(Intent.EXTRA_TITLE, FILE_NAME)
                    try {
                        launcher.launch(intent)
                    } catch (_: ActivityNotFoundException) {
                        pending = null
                        context.tell(context.getString(R.string.exchange_picker_missing))
                    } catch (_: SecurityException) {
                        pending = null
                        context.tell(context.getString(R.string.exchange_picker_denied))
                    }
                }, enabled = enabled && valid) { Text(stringResource(if (writing) R.string.exchange_choose_folder else R.string.exchange_choose_file)) }
            },
            dismissButton = { TextButton({ create = null }) { Text(stringResource(R.string.exchange_cancel)) } }
        )
    }
    remove?.let { id ->
        AlertDialog(
            onDismissRequest = { remove = null },
            title = { Text(stringResource(if (id.isEmpty()) R.string.exchange_stop_title else R.string.exchange_remove_title)) },
            text = {
                Text(if (id.isEmpty()) stringResource(R.string.exchange_stop_details)
                else stringResource(R.string.exchange_remove_details, state.sources[id].orEmpty()))
            },
            confirmButton = { TextButton({
                ProgressFiles.remove(app, id.ifEmpty { null })
                remove = null
            }, enabled = enabled) { Text(stringResource(if (id.isEmpty()) R.string.exchange_stop else R.string.exchange_remove)) } },
            dismissButton = { TextButton({ remove = null }) { Text(stringResource(R.string.exchange_cancel)) } }
        )
    }
}
