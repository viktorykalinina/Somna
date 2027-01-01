package app.somna.watch

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import android.health.connect.HealthConnectManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import app.somna.R
import app.somna.SomnaActivity
import app.somna.data.Journal
import app.somna.data.SleepStore
import app.somna.ui.*
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Request { CONNECT, SLEEP, STEPS }

@Composable
fun WatchPanel(onReview: ((LocalDate) -> Unit)? = null) {
    val context = LocalContext.current
    val state by WatchSync.state.collectAsState()
    var request by rememberSaveable { mutableStateOf<Request?>(null) }
    val launcher = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) {
        WatchSync.permissionsResult(context, it)
    }
    val available = state.sdk == HealthConnectClient.SDK_AVAILABLE
    val statusLabel = when {
        state.managed -> R.string.watch_work_profile
        !available -> R.string.watch_unavailable
        state.status == WatchStatus.SAVING -> R.string.watch_saving
        state.status == WatchStatus.CHECKING -> R.string.health_loading
        state.status == WatchStatus.DISCONNECTING -> R.string.health_disconnecting
        state.status == WatchStatus.READ_FAILED -> R.string.watch_failed
        state.status == WatchStatus.REVOKED || state.status == WatchStatus.DENIED -> R.string.watch_no_access
        state.connected -> R.string.watch_connected
        else -> R.string.watch_off
    }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Token(Icons.Rounded.Watch)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Section(stringResource(R.string.health_watch))
                Hint(stringResource(statusLabel), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    if (state.connected && state.status == WatchStatus.READY) Green else Muted)
            }
        }
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        when (state.status) {
            WatchStatus.DISCONNECT_FAILED -> Hint(stringResource(R.string.watch_disable_failed), color = Red)
            WatchStatus.REVOKE_FAILED -> Hint(stringResource(R.string.health_revoke), color = Red)
            WatchStatus.SAVE_FAILED -> Hint(stringResource(R.string.watch_save_failed), color = Red)
            WatchStatus.DISCONNECTED -> Hint(stringResource(R.string.health_disconnected))
            else -> Unit
        }
        if (!available) {
            UnavailableWatch(state)
        } else if (!state.busy) {
            when {
                state.status == WatchStatus.DENIED || state.status == WatchStatus.REVOKED -> {
                    Hint(stringResource(if (state.enabled) R.string.health_revoked else R.string.health_denied))
                    Hint(stringResource(R.string.watch_restore_instructions))
                    Action(stringResource(R.string.watch_restore_access), Icons.Rounded.Watch) {
                        context.openPermissions()
                    }
                    TextButton({ request = Request.CONNECT }) { Text(stringResource(R.string.watch_ask_again)) }
                }
                state.enabled -> {
                    if (sleepPermission in state.granted) Hint(stringResource(R.string.watch_background))
                    WatchResults(state, onReview)
                    Action(stringResource(R.string.health_refresh), Icons.Rounded.Refresh) { WatchSync.refresh(context) }
                    when {
                        state.granted.isEmpty() -> Unit
                        sleepPermission !in state.granted -> TextButton({ request = Request.SLEEP }) {
                            Text(stringResource(R.string.watch_allow_sleep))
                        }
                        stepsPermission !in state.granted -> TextButton({ request = Request.STEPS }) {
                            Text(stringResource(R.string.watch_allow_steps))
                        }
                    }
                    TextButton({ context.openPermissions() }) { Text(stringResource(R.string.health_permissions)) }
                }
                else -> {
                    Hint(stringResource(R.string.watch_setup_source))
                    Hint(stringResource(R.string.watch_setup_reader))
                    Action(stringResource(R.string.health_connect), Icons.Rounded.Watch) { request = Request.CONNECT }
                    if (state.status == WatchStatus.SAVE_FAILED || state.status == WatchStatus.REVOKE_FAILED ||
                        state.status == WatchStatus.DISCONNECT_FAILED) {
                        TextButton({ context.openPermissions() }) { Text(stringResource(R.string.health_permissions)) }
                    } else TextButton({ context.openHealthPage(Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS)) }) {
                        Text(stringResource(R.string.watch_open_provider))
                    }
                }
            }
        }
        BackgroundWatchControl(state)
        if (!state.busy && (state.enabled || state.status == WatchStatus.SAVE_FAILED ||
                state.status == WatchStatus.REVOKE_FAILED || state.status == WatchStatus.DISCONNECT_FAILED)) {
            TextButton({ WatchSync.disconnect(context) }) { Text(stringResource(R.string.health_disconnect), color = Red) }
        }
        TextButton({ context.startActivity(Intent(context, HealthPrivacyActivity::class.java)) }) {
            Text(stringResource(R.string.health_data_use))
        }
    }
    request?.let { choice ->
        PermissionDialog(choice, dismiss = { request = null }) { permissions ->
            request = null
            try {
                launcher.launch(permissions)
            } catch (_: ActivityNotFoundException) {
                WatchSync.permissionsResult(context, emptySet())
                context.tell(context.getString(R.string.health_open_permissions))
            } catch (_: SecurityException) {
                WatchSync.permissionsResult(context, emptySet())
                context.tell(context.getString(R.string.health_restricted))
            }
        }
    }
}

@Composable
private fun BackgroundWatchControl(state: WatchState) {
    val context = LocalContext.current
    val consent by BackgroundWatch.enabled.collectAsState()
    val supported by produceState<Boolean?>(null, state.connected) {
        value = if (state.connected) withContext(Dispatchers.IO) {
            BackgroundWatch.supported(context.applicationContext)
        } else null
    }
    val scope = rememberCoroutineScope()
    var confirm by rememberSaveable { mutableStateOf(false) }
    var pending by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }

    fun save(enabled: Boolean) {
        saving = true
        error = null
        scope.launch {
            try {
                if (!BackgroundWatch.setEnabled(context.applicationContext, enabled)) {
                    error = R.string.health_background_failed
                }
            } finally {
                saving = false
            }
        }
    }

    // Keep this launcher mounted during WatchSync refreshes. Its result must never
    // grant access to sleep or steps, or reconnect a disconnected watch.
    val permission = HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND
    val launcher = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) {
        if (pending) {
            pending = false
            if (permission in it && WatchSync.state.value.enabled) save(true)
            else error = R.string.health_background_denied
        }
    }
    val canAsk = state.connected && supported == true && !consent && !state.busy
    if (consent || canAsk) {
        val editable = !saving && !pending
        Row(
            Modifier.fillMaxWidth().toggleable(consent, enabled = editable, role = Role.Switch) {
                if (it) confirm = true else save(false)
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.health_background_label), Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            Switch(consent, onCheckedChange = null, enabled = editable)
        }
        Hint(stringResource(R.string.health_background_use))
        if (consent) Hint(stringResource(R.string.health_background_stop))
    }
    if (state.connected && supported == false) Hint(stringResource(R.string.health_background_unavailable))
    error?.let { Hint(stringResource(it), color = Red) }
    if (confirm && canAsk) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.health_background_label)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.health_privacy_read))
                    Text(stringResource(R.string.health_background_use))
                    Text(stringResource(R.string.health_background_stop))
                }
            },
            confirmButton = {
                TextButton({
                    confirm = false
                    error = null
                    pending = true
                    try {
                        launcher.launch(setOf(permission))
                    } catch (_: ActivityNotFoundException) {
                        pending = false
                        error = R.string.health_open_permissions
                    } catch (_: SecurityException) {
                        pending = false
                        error = R.string.health_restricted
                    }
                }) { Text(stringResource(R.string.health_continue)) }
            },
            dismissButton = { TextButton({ confirm = false }) { Text(stringResource(R.string.health_cancel)) } },
        )
    }
}

@Composable
private fun UnavailableWatch(state: WatchState) {
    val context = LocalContext.current
    when {
        state.managed -> Hint(stringResource(R.string.watch_use_personal_profile))
        state.sdk == HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> {
            val builtIn = Build.VERSION.SDK_INT >= 34
            Hint(stringResource(if (builtIn) R.string.health_system_update else R.string.health_provider_needed))
            Action(stringResource(if (builtIn) R.string.health_security_settings else R.string.health_install), Icons.Rounded.Watch) {
                if (builtIn) context.openHealthPage(Intent(Settings.ACTION_SECURITY_SETTINGS))
                else context.openHealthPage(Intent(Intent.ACTION_VIEW, "https://play.google.com/store/apps/details?id=com.google.android.apps.healthdata".toUri()))
            }
        }
        else -> Hint(stringResource(R.string.health_unavailable))
    }
    if (!state.managed) TextButton({ WatchSync.refresh(context) }) {
        Text(stringResource(R.string.watch_check_again))
    }
}

@Composable
private fun WatchResults(state: WatchState, onReview: ((LocalDate) -> Unit)?) {
    val context = LocalContext.current
    val zone = ZoneId.systemDefault()
    val sleep = sleepPermission in state.granted
    val steps = stepsPermission in state.granted
    if (state.status == WatchStatus.READ_FAILED) {
        Hint(stringResource(R.string.health_retry), color = Red)
        return
    }
    if (sleep) {
        if (state.status == WatchStatus.SLEEP_FAILED) Hint(stringResource(R.string.watch_sleep_failed), color = Red)
        else if (state.sessions.isEmpty()) {
            Hint(stringResource(R.string.watch_no_sleep_records))
            TextButton({ context.openHealthData() }) { Text(stringResource(R.string.watch_view_provider_data)) }
        } else {
            val diary by SleepStore.state.collectAsState()
            val pending = remember(state.sessions, diary, zone) {
                diary?.let { newestSuggestion(state.sessions, Journal(it, zone), LocalDate.now(zone)) }
            }
            Text(stringResource(R.string.watch_sleep_count, state.sessions.size), fontWeight = FontWeight.SemiBold)
            if (pending != null) {
                Hint(stringResource(R.string.watch_review_path, pending.fmt()))
                if (onReview != null) {
                    OutlinedButton({ onReview(pending) }, Modifier.fillMaxWidth(), shape = ButtonShape) {
                        Icon(Icons.Rounded.Bedtime, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.watch_review_date, pending.fmt()))
                    }
                }
            } else if (diary != null) Hint(stringResource(R.string.watch_reviewed))
        }
    } else Hint(stringResource(R.string.watch_sleep_permission_hint))
    when {
        !steps -> Hint(stringResource(R.string.watch_steps_optional))
        state.status == WatchStatus.STEPS_FAILED -> Hint(stringResource(R.string.watch_steps_failed), color = Red)
        state.steps.isEmpty() -> Hint(stringResource(R.string.watch_no_steps))
        else -> Hint(stringResource(R.string.watch_steps_count, state.steps.size))
    }
    state.checkedAt?.let {
        Hint(stringResource(R.string.watch_last_checked, it.timeLabel(LocalDate.now(zone), zone)), color = Violet)
    }
}

@Composable
private fun PermissionDialog(choice: Request, dismiss: () -> Unit, launch: (Set<String>) -> Unit) {
    var includeSteps by rememberSaveable(choice) { mutableStateOf(choice == Request.STEPS) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(if (choice == Request.STEPS) R.string.watch_allow_steps else R.string.watch_allow_sleep)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (choice != Request.STEPS) Text(stringResource(R.string.watch_sleep_purpose))
                if (choice == Request.CONNECT) Row(
                    Modifier.fillMaxWidth().toggleable(includeSteps, role = Role.Checkbox) { includeSteps = it },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(includeSteps, null, Modifier.size(48.dp))
                    Text(stringResource(R.string.watch_opt_steps), Modifier.weight(1f))
                }
                if (choice != Request.SLEEP) Text(stringResource(R.string.watch_steps_purpose))
                Text(stringResource(R.string.health_temporary))
                if (choice != Request.STEPS) Text(stringResource(R.string.health_export))
            }
        },
        confirmButton = {
            TextButton({ launch(requestedPermissions(choice != Request.STEPS, includeSteps)) }) {
                Text(stringResource(R.string.health_continue))
            }
        },
        dismissButton = { TextButton(dismiss) { Text(stringResource(R.string.health_cancel)) } },
    )
}

private fun Context.openPermissions() {
    if (Build.VERSION.SDK_INT >= 34) {
        val access = Intent(HealthConnectManager.ACTION_MANAGE_HEALTH_PERMISSIONS)
            .putExtra(Intent.EXTRA_PACKAGE_NAME, packageName)
        if (tryOpen(access)) return
    }
    openHealthPage(Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS))
}

private fun Context.openHealthData() {
    val intent = try {
        HealthConnectClient.getHealthConnectManageDataIntent(this)
    } catch (_: RuntimeException) {
        null
    }
    if (intent != null && tryOpen(intent)) return
    openHealthPage(Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS))
}

private fun Context.tryOpen(intent: Intent): Boolean = try {
    startActivity(intent)
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}

private fun Context.openHealthPage(intent: Intent) {
    if (!tryOpen(intent)) tell(getString(R.string.health_open_settings))
}

class HealthPrivacyActivity : SomnaActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            SomnaTheme {
                Column(
                    Modifier.fillMaxSize().background(Paper).safeDrawingPadding()
                        .verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Title(stringResource(R.string.health_privacy_title))
                    Panel {
                        Section(stringResource(R.string.health_privacy_purpose))
                        Text(stringResource(R.string.health_use))
                        Text(stringResource(R.string.health_privacy_source))
                        Text(stringResource(R.string.health_privacy_read))
                        Text(stringResource(R.string.health_background_use))
                        Text(stringResource(R.string.health_background_stop))
                    }
                    Panel {
                        Section(stringResource(R.string.health_privacy_storage))
                        Text(stringResource(R.string.health_privacy_raw))
                        Text(stringResource(R.string.health_export))
                        Text(stringResource(R.string.health_privacy_identifier))
                    }
                    Panel {
                        Section(stringResource(R.string.health_privacy_delete))
                        Text(stringResource(R.string.health_privacy_disconnect))
                        Text(stringResource(R.string.health_privacy_archive))
                        Text(stringResource(R.string.health_privacy_clear))
                    }
                    Action(stringResource(R.string.health_close), Icons.Rounded.Watch) { finish() }
                }
            }
        }
    }
}
