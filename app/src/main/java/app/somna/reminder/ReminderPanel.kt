package app.somna.reminder

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.somna.R
import app.somna.ui.*
import kotlinx.coroutines.launch

@Composable
internal fun ReminderPanel(compact: Boolean = false) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by Reminders.state.collectAsState()
    var allowed by remember { mutableStateOf(Reminders.allowed(context)) }
    LifecycleResumeEffect(context) {
        allowed = Reminders.allowed(context)
        onPauseOrDispose { }
    }
    if (compact && (allowed || !state.enabled)) return
    fun change(value: Boolean) {
        scope.launch {
            if (!Reminders.enable(context.applicationContext, value))
                context.tell(context.getString(R.string.journal_save_failed))
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        allowed = Reminders.allowed(context)
        change(it && allowed)
    }
    fun turnOn() {
        val manager = context.getSystemService(NotificationManager::class.java)
        when {
            Reminders.allowed(context) -> change(true)
            Build.VERSION.SDK_INT >= 33 && manager?.areNotificationsEnabled() == false && state.enabled ->
                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            else -> {
                val blocked = manager?.getNotificationChannel(Reminders.CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE
                val action = if (blocked) Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS else Settings.ACTION_APP_NOTIFICATION_SETTINGS
                runCatching {
                    context.startActivity(Intent(action).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        .putExtra(Settings.EXTRA_CHANNEL_ID, Reminders.CHANNEL))
                }.onSuccess { change(true) }
            }
        }
    }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Section(stringResource(R.string.reminder_title), Modifier.weight(1f))
            if (!compact) Switch(state.enabled && allowed, { if (it) turnOn() else change(false) })
        }
        Hint(stringResource(R.string.reminder_hint))
        if (compact) {
            Action(stringResource(R.string.reminder_allow), Icons.Rounded.Notifications, onClick = ::turnOn)
            TextButton({ change(false) }, Modifier.align(Alignment.CenterHorizontally)) {
                Text(stringResource(R.string.reminder_later))
            }
        }
    }
}
