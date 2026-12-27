package app.somna.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.somna.R
import app.somna.document.DocumentSync
import app.somna.document.rememberDocumentConnect
import app.somna.sharing.SharingSync
import app.somna.sync.GoogleSync
import app.somna.sync.accountInitial
import app.somna.sync.rememberGoogleConnect
import java.time.LocalDate
import java.time.ZoneId

internal class AccountActions(val open: () -> Unit, val google: () -> Unit, val document: (Boolean) -> Unit)
internal val LocalAccount = compositionLocalOf<AccountActions> { error("Missing account host") }

// Both activity result launchers outlive individual tabs, lazy items and dialogs.
@Composable
internal fun AccountHost(content: @Composable () -> Unit) {
    var show by rememberSaveable { mutableStateOf(false) }
    val actions = AccountActions({ show = true }, rememberGoogleConnect(), rememberDocumentConnect())
    CompositionLocalProvider(LocalAccount provides actions) {
        content()
        if (show) Dialog(onDismissRequest = { show = false }) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                AccountPanel { show = false }
            }
        }
    }
}

@Composable
internal fun AccountBadge() {
    val google by GoogleSync.state.collectAsState()
    val sharing by SharingSync.state.collectAsState()
    val initial = accountInitial(google.account, sharing.account)
    val local = stringResource(R.string.account_none)
    val label = stringResource(R.string.account_label, google.account ?: sharing.account ?: local)
    val open = LocalAccount.current.open
    Box(Modifier.padding(start = 6.dp).heightIn(min = 48.dp).widthIn(min = 48.dp)
        .clip(CircleShape).background(if (initial == null) Mist else Violet)
        .clickable(role = Role.Button, onClick = open).semantics { contentDescription = label }
        .padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
        Text(initial ?: local, fontSize = if (initial != null) 20.sp else 12.sp,
            lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, color = if (initial != null) OnViolet else Violet)
    }
}

@Composable
internal fun AccountPanel(close: (() -> Unit)? = null) {
    val context = LocalContext.current
    val google by GoogleSync.state.collectAsState()
    val sharing by SharingSync.state.collectAsState()
    val document by DocumentSync.state.collectAsState()
    val actions = LocalAccount.current
    val ready = !document.busy && !google.busy
    var files by rememberSaveable { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<String?>(null) }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Token(Icons.Rounded.CloudSync)
            Spacer(Modifier.width(10.dp))
            Section(stringResource(R.string.sync), Modifier.weight(1f))
            if (close != null) IconButton(close) { Icon(Icons.Rounded.Close, stringResource(R.string.exchange_close)) }
        }
        (google.account ?: sharing.account)?.let { Text(it, fontWeight = FontWeight.SemiBold) }
        if (!ready) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (google.connected) {
            Hint(google.message.resolve(context))
            google.lastSync?.let { Hint(stringResource(R.string.last_sync, it.timeLabel(LocalDate.now(), ZoneId.systemDefault()))) }
            Action(stringResource(if (google.needsAuthorization) R.string.restore_access else R.string.sync_now),
                Icons.Rounded.Sync, ready && (!google.needsAuthorization || !sharing.busy)) {
                if (google.needsAuthorization) actions.google() else GoogleSync.syncNow(context)
            }
            Hint(stringResource(R.string.sync_note))
            TextButton({ confirm = google.account }, enabled = ready) {
                Text(stringResource(if (sharing.connected) R.string.account_stop_diary else R.string.disconnect_account))
            }
        } else {
            Hint(stringResource(if (sharing.connected) R.string.account_sharing_only else R.string.google_note))
            Action(stringResource(if (sharing.connected) R.string.account_enable else R.string.google_sign_in),
                Icons.Rounded.AccountCircle, ready && !sharing.busy, actions.google)
            if (google.message.id != R.string.exchange_local) Hint(google.message.resolve(context))
            if (document.connected) {
                HorizontalDivider(color = Soft)
                Text(stringResource(R.string.diary_file), fontWeight = FontWeight.SemiBold)
                Hint(document.message.resolve(context))
                Action(stringResource(if (document.legacyPaused) R.string.account_resume_file else R.string.sync_now),
                    Icons.Rounded.Sync, ready) { DocumentSync.syncNow(context) }
                TextButton({ DocumentSync.disconnect(context) }, enabled = ready) { Text(stringResource(R.string.disconnect_file)) }
            } else {
                if (close != null) {
                    OutlinedButton(close, Modifier.fillMaxWidth(), enabled = ready, shape = ButtonShape) {
                        Text(stringResource(R.string.account_continue_local))
                    }
                } else Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.CheckCircle, null, tint = Green, modifier = Modifier.size(19.dp))
                    Spacer(Modifier.width(7.dp))
                    Hint(stringResource(R.string.account_local))
                }
                TextButton({ files = !files }, enabled = ready) {
                    Text(stringResource(R.string.account_file_options))
                    Icon(if (files) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null)
                }
                if (files) {
                    Hint(stringResource(R.string.drive_note))
                    OutlinedButton({ actions.document(true) }, Modifier.fillMaxWidth(), enabled = ready, shape = ButtonShape) {
                        Text(stringResource(R.string.create_drive_file))
                    }
                    TextButton({ actions.document(false) }, enabled = ready) { Text(stringResource(R.string.open_existing)) }
                }
                if (document.message.id != R.string.exchange_file_disconnected) Hint(document.message.resolve(context))
            }
        }
    }
    confirm?.let { account ->
        AlertDialog(onDismissRequest = { confirm = null },
            title = { Text(stringResource(R.string.disconnect_account)) },
            text = { Text(stringResource(if (sharing.connected) R.string.account_keep_sharing else R.string.account_keep_local)) },
            confirmButton = {
                TextButton({
                    if (account == GoogleSync.state.value.account) GoogleSync.disconnect(context)
                    confirm = null
                }, enabled = ready) { Text(stringResource(R.string.exchange_disconnect)) }
            }, dismissButton = { TextButton({ confirm = null }) { Text(stringResource(R.string.exchange_cancel)) } })
    }
}
