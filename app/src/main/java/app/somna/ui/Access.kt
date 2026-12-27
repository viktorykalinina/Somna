package app.somna.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.os.PersistableBundle
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.somna.R
import app.somna.i18n.UiText
import app.somna.progressfile.ProgressFilePanel
import app.somna.progressfile.ProgressFiles
import app.somna.sharing.*
import app.somna.sync.GoogleSync
import java.time.ZoneId
import kotlinx.coroutines.launch

@Composable
internal fun SharingEntry() {
    var open by rememberSaveable { mutableStateOf(false) }
    val cloud by SharingSync.state.collectAsState()
    val files by ProgressFiles.state.collectAsState()
    val personal by GoogleSync.state.collectAsState()
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Token(Icons.Rounded.Groups)
            Spacer(Modifier.width(10.dp))
            Section(stringResource(R.string.exchange_access_title))
        }
        Hint(when {
            cloud.connected -> stringResource(R.string.exchange_account_people, cloud.account.orEmpty(), cloud.people.size)
            files.connected -> stringResource(R.string.exchange_file_people, files.people.size)
            personal.connected -> stringResource(R.string.sharing_from_account, personal.account.orEmpty())
            else -> stringResource(R.string.exchange_access_summary)
        })
        TextButton({ open = true }) {
            Icon(Icons.Rounded.Email, null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.exchange_manage_access))
        }
    }
    if (open) SharingDialog { open = false }
}

private data class Invitation(val ownerId: String, val existing: Recipient? = null)

@Composable
internal fun SharingDialog(invitationId: String? = null, close: () -> Unit) {
    val context = LocalContext.current
    val cloud by SharingSync.state.collectAsState()
    val files by ProgressFiles.state.collectAsState()
    val personal by GoogleSync.state.collectAsState()
    val scope = rememberCoroutineScope()
    var manual by rememberSaveable { mutableStateOf(false) }
    var switching by remember { mutableStateOf(false) }
    var confirmSwitch by remember { mutableStateOf(false) }
    var inviteAfterConsent by rememberSaveable { mutableStateOf(false) }
    var paste by remember(invitationId) { mutableStateOf(false) }
    var grant by remember { mutableStateOf<Invitation?>(null) }
    val connect = rememberSharingConnect { ownerId ->
        if (inviteAfterConsent) grant = Invitation(ownerId)
        inviteAfterConsent = false
    }
    val pick = rememberSharingPicker()
    val canAuthorize = !cloud.busy && !files.busy && !files.connected && !personal.busy && !switching
    fun authorize(invite: Boolean) {
        inviteAfterConsent = invite
        connect()
    }
    var revoke by remember(cloud.ownerId) { mutableStateOf<Recipient?>(null) }
    var disconnect by remember(cloud.ownerId) { mutableStateOf(false) }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Paper).safeDrawingPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(16.dp, 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Section(stringResource(R.string.exchange_access_title), Modifier.weight(1f))
                IconButton(close) { Icon(Icons.Rounded.Close, stringResource(R.string.exchange_close)) }
            }
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(Pad),
                verticalArrangement = Arrangement.spacedBy(14.dp)) sharing@{
                if (cloud.disconnectPending) {
                    Panel {
                        Hint(cloud.message.resolve(context), color = Red)
                        Action(stringResource(R.string.sharing_retry_disconnect), Icons.Rounded.Refresh) {
                            SharingSync.disconnect(context)
                        }
                    }
                    return@sharing
                }
                if (invitationId != null && !files.connected && !cloud.needsAuthorization) {
                    Panel {
                        Section(stringResource(R.string.sharing_invite_title))
                        (cloud.account ?: personal.account)?.let { Text(it, fontWeight = FontWeight.SemiBold) }
                        Hint(stringResource(R.string.sharing_accept_details))
                        if (invitationId in cloud.loadedFiles && cloud.people.isNotEmpty()) {
                            Hint(stringResource(R.string.sharing_invite_received))
                        } else {
                            Action(stringResource(R.string.sharing_accept), Icons.Rounded.PersonAdd, canAuthorize) {
                                pick(invitationId)
                            }
                        }
                    }
                }
                Panel {
                    Section(stringResource(R.string.exchange_drive))
                    (cloud.account ?: personal.account)?.let { Text(it, fontWeight = FontWeight.SemiBold) }
                    if (cloud.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (!cloud.connected) {
                        Hint(stringResource(if (personal.connected) R.string.sharing_same_account else R.string.exchange_access_setup))
                        if (files.connected) {
                            Hint(stringResource(R.string.sharing_switch_from_files))
                            Action(stringResource(R.string.sharing_switch), Icons.Rounded.Email,
                                !switching && !cloud.busy && !files.busy) { confirmSwitch = true }
                        } else {
                            Action(stringResource(R.string.exchange_share_totals), Icons.Rounded.Email, canAuthorize) {
                                authorize(invite = true)
                            }
                            OutlinedButton({ authorize(invite = false) }, Modifier.fillMaxWidth(),
                                enabled = canAuthorize, shape = ButtonShape) {
                                Text(stringResource(R.string.exchange_connect_google))
                            }
                            if (personal.busy) Hint(stringResource(R.string.sharing_wait_for_google))
                        }
                    } else if (cloud.needsAuthorization) {
                        Action(stringResource(R.string.exchange_reconnect), Icons.Rounded.LockOpen, canAuthorize) {
                            authorize(invite = false)
                        }
                    } else {
                        Action(stringResource(R.string.exchange_share_totals), Icons.Rounded.Email, !cloud.busy) {
                            cloud.ownerId?.let { grant = Invitation(it) }
                        }
                    }
                    if (!files.connected && !cloud.needsAuthorization) {
                        TextButton({ paste = true }, enabled = canAuthorize) {
                            Text(stringResource(R.string.sharing_paste))
                        }
                    }
                    if (cloud.connected || cloud.message.id != R.string.exchange_sharing_off) {
                        Hint(cloud.message.resolve(context))
                    }
                    if (cloud.connected) {
                        cloud.lastSync?.let {
                            val time = it.timeLabel(java.time.LocalDate.now(), ZoneId.systemDefault())
                            Hint(stringResource(R.string.exchange_last_update, time))
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            TextButton({ SharingSync.syncNow(context) }, enabled = !cloud.busy && !cloud.needsAuthorization) {
                                Text(stringResource(R.string.exchange_refresh))
                            }
                            TextButton({ disconnect = true }, enabled = !cloud.busy) { Text(stringResource(R.string.exchange_disconnect)) }
                        }
                    }
                }
                if (cloud.connected) {
                    Panel {
                        Section(stringResource(R.string.exchange_recipients))
                        Hint(stringResource(R.string.exchange_one_way))
                        if (cloud.recipients.isEmpty()) Hint(stringResource(R.string.exchange_no_recipients))
                        cloud.recipients.forEach { reader ->
                            HorizontalDivider(color = Soft)
                            Text(reader.email, fontWeight = FontWeight.Medium)
                            if (reader.revocationPending) Hint(stringResource(R.string.exchange_revoke_pending), color = Red)
                            else if (!reader.updating) Hint(stringResource(R.string.exchange_updates_paused))
                            reader.invitation?.takeIf { InviteLink.parse(it) == it }?.let { file ->
                                TextButton({
                                    val clip = ClipData.newPlainText("Somna", InviteLink.url(file))
                                    clip.description.extras = PersistableBundle().apply {
                                        putBoolean("android.content.extra.IS_SENSITIVE", true)
                                    }
                                    val copied = runCatching {
                                        checkNotNull(context.getSystemService(ClipboardManager::class.java)).setPrimaryClip(clip)
                                    }.isSuccess
                                    context.tell(context.getString(if (copied) R.string.sharing_copied else R.string.sharing_copy_failed))
                                }, enabled = !cloud.busy && !cloud.needsAuthorization) {
                                    Text(stringResource(R.string.sharing_copy))
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (!reader.updating && !reader.revocationPending) TextButton({
                                    cloud.ownerId?.let { grant = Invitation(it, reader) }
                                },
                                    enabled = !cloud.busy && !cloud.needsAuthorization) { Text(stringResource(R.string.exchange_resume_updates)) }
                                TextButton({ revoke = reader }, enabled = !cloud.busy && !cloud.needsAuthorization) {
                                    Text(stringResource(R.string.exchange_revoke_access), color = Red)
                                }
                            }
                        }
                    }
                    Panel {
                        Section(stringResource(R.string.exchange_incoming))
                        cloud.people.forEach { Text(it.email) }
                        Hint(stringResource(R.string.exchange_choose_shared))
                        OutlinedButton({ pick(null) }, Modifier.fillMaxWidth(), enabled = canAuthorize && !cloud.needsAuthorization,
                            shape = ButtonShape) { Text(stringResource(R.string.exchange_add_drive)) }
                    }
                } else {
                    if (!files.connected) {
                        TextButton({ manual = !manual }, enabled = !cloud.busy && !files.busy) {
                            Icon(if (manual) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null)
                            Text(stringResource(R.string.sharing_manual_option))
                        }
                    }
                    if (files.connected || (manual && !cloud.busy)) ProgressFilePanel()
                }
            }
        }
    }
    if (confirmSwitch) {
        AlertDialog(onDismissRequest = { confirmSwitch = false },
            title = { Text(stringResource(R.string.sharing_switch_title)) },
            text = { Text(stringResource(R.string.sharing_switch_details)) },
            confirmButton = { TextButton({
                confirmSwitch = false
                switching = true
                scope.launch {
                    try {
                        if (ProgressFiles.disconnectForInvites(context.applicationContext)) {
                            manual = false
                            SharingSync.message(UiText(R.string.sharing_switch_done))
                        } else context.tell(context.getString(R.string.sharing_switch_error))
                    } finally {
                        switching = false
                    }
                }
            }, enabled = !files.busy && !cloud.busy) { Text(stringResource(R.string.sharing_switch_confirm)) } },
            dismissButton = { TextButton({ confirmSwitch = false }) { Text(stringResource(R.string.exchange_cancel)) } })
    }
    if (paste) {
        var input by remember { mutableStateOf("") }
        val id = InviteLink.parse(input)
        AlertDialog(onDismissRequest = { paste = false }, title = { Text(stringResource(R.string.sharing_invite_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    (cloud.account ?: personal.account)?.let { Text(it, fontWeight = FontWeight.SemiBold) }
                    Hint(stringResource(R.string.sharing_accept_details))
                    OutlinedTextField(input, { if (it.length <= 2048) input = it },
                        label = { Text(stringResource(R.string.sharing_invite_link)) },
                        shape = ButtonShape, maxLines = 4, isError = input.isNotBlank() && id == null)
                    if (input.isNotBlank() && id == null) Hint(stringResource(R.string.sharing_bad_link), color = Red)
                }
            }, confirmButton = { TextButton({
                if (id != null) {
                    paste = false
                    pick(id)
                }
            }, enabled = id != null && canAuthorize) { Text(stringResource(R.string.sharing_accept)) } },
            dismissButton = { TextButton({ paste = false }) { Text(stringResource(R.string.exchange_cancel)) } })
    }
    grant?.takeIf { it.ownerId == cloud.ownerId && !cloud.needsAuthorization }?.let { invitation ->
        val initial = invitation.existing?.email.orEmpty()
        var email by remember(invitation) { mutableStateOf(initial) }
        val valid = validEmail(email.trim()) && !email.trim().equals(cloud.account, true)
        AlertDialog(onDismissRequest = { grant = null }, title = { Text(stringResource(R.string.exchange_grant_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Hint(stringResource(R.string.sharing_sender, cloud.account.orEmpty()))
                    OutlinedTextField(email, { if (it.length <= 254) email = it }, readOnly = initial.isNotEmpty(),
                        label = { Text(stringResource(R.string.exchange_recipient_email)) }, singleLine = true, shape = ButtonShape,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                    if (email.isNotBlank() && !valid) Hint(stringResource(R.string.exchange_other_account), color = Red)
                    Hint(stringResource(if (invitation.existing == null) R.string.sharing_email_notice else R.string.sharing_resume_notice))
                    Hint(stringResource(R.string.exchange_grant_details))
                    Hint(stringResource(R.string.exchange_grant_privacy))
                }
            },
            confirmButton = { TextButton({
                SharingSync.grant(context, email.trim(), invitation.existing?.id, invitation.ownerId)
                grant = null
            },
                enabled = valid && !cloud.busy) {
                Text(stringResource(if (invitation.existing == null) R.string.exchange_grant else R.string.exchange_resume_updates))
            } },
            dismissButton = { TextButton({ grant = null }) { Text(stringResource(R.string.exchange_cancel)) } })
    }
    revoke?.let { reader ->
        AlertDialog(onDismissRequest = { revoke = null }, title = { Text(stringResource(R.string.exchange_revoke_title)) },
            text = { Text(stringResource(R.string.exchange_revoke_details, reader.email)) },
            confirmButton = { TextButton({ SharingSync.revoke(context, reader.id); revoke = null }) { Text(stringResource(R.string.exchange_revoke)) } },
            dismissButton = { TextButton({ revoke = null }) { Text(stringResource(R.string.exchange_cancel)) } })
    }
    if (disconnect) AlertDialog(onDismissRequest = { disconnect = false }, title = { Text(stringResource(R.string.exchange_disconnect_title)) },
        text = { Text(stringResource(R.string.exchange_disconnect_details)) },
        confirmButton = { TextButton({ SharingSync.disconnect(context); disconnect = false }) { Text(stringResource(R.string.exchange_disconnect)) } },
        dismissButton = { TextButton({ disconnect = false }) { Text(stringResource(R.string.exchange_back)) } })
}
