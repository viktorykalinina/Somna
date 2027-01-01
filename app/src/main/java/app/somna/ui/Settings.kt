package app.somna.ui

import androidx.core.net.toUri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import app.somna.Appearance
import app.somna.R
import app.somna.ThemeMode
import app.somna.data.*
import app.somna.document.*
import app.somna.sync.*
import app.somna.tracking.*
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.launch

@Composable
fun Settings(diary: Diary, today: LocalDate, status: TrackingStatus?, retry: () -> Unit, onReview: (LocalDate) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var dialog by rememberSaveable { mutableStateOf<String?>(null) }
    var history by rememberSaveable { mutableStateOf(false) }
    val google by GoogleSync.state.collectAsState()
    val document by DocumentSync.state.collectAsState()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = Pad, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { Title(stringResource(R.string.settings)) }
        item { LanguagePicker() }
        item { AccountPanel() }
        item { SharingEntry() }
        item { WidgetsPanel(diary, today) }
        item { app.somna.reminder.ReminderPanel() }
        item { app.somna.watch.WatchPanel(onReview) }
        item { AppearancePanel() }
        item {
            Panel {
                SettingRow(Icons.Rounded.Flag, stringResource(R.string.goal), (diary.goal(today) * MINUTE).lengthText()) { dialog = "goal" }
                FilledTonalButton({ dialog = "auto" }, Modifier.fillMaxWidth(), shape = ButtonShape) {
                    Icon(Icons.Rounded.Calculate, null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.calculate_goal))
                }
                HorizontalDivider(color = Soft)
                SettingRow(Icons.Rounded.Timer, stringResource(R.string.sleep_latency), stringResource(R.string.duration_minutes, diary.latency.minutes)) { dialog = "delay" }
                Hint(stringResource(R.string.setting_note))
                TextButton({ history = !history }) {
                    Text(stringResource(R.string.goal_history))
                    Icon(if (history) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null)
                }
                if (history) {
                    diary.goals.toSortedMap().entries.reversed().forEach { (date, goal) ->
                        Row {
                            Hint(stringResource(R.string.effective_date, LocalDate.parse(date).fmt("d MMMM yyyy")), Modifier.weight(1f))
                            Text((goal.minutes * MINUTE).lengthText(), fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Hint(stringResource(R.string.initial_goal, (INITIAL_GOAL * MINUTE).lengthText()))
                }
            }
        }
        item {
            Panel {
                Section(stringResource(R.string.first_day))
                Switcher(listOf(stringResource(R.string.monday), stringResource(R.string.sunday)), if (diary.weekStart.day == 1) 0 else 1) {
                    val day = if (it == 0) 1 else 7
                    scope.launch {
                        runCatching { SleepStore.setWeekStart(context, day) }
                            .onFailure { context.tell(context.getString(R.string.week_error)) }
                    }
                }
            }
        }
        item {
            if (status == TrackingStatus.READY) Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Token(Icons.Rounded.PhoneAndroid)
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Section(stringResource(R.string.screen_activity))
                        Hint(stringResource(R.string.access_allowed), color = Green)
                    }
                }
                val zone = ZoneId.systemDefault()
                ScreenTracker.lastUpdate(context)?.let { Hint(stringResource(R.string.updated_at, it.timeLabel(today, zone))) }
                Hint(stringResource(R.string.screen_notice))
                TextButton({ ScreenTracker.openSettings(context) }) { Text(stringResource(R.string.access_settings)) }
            } else if (status != null) AccessPanel(status, retry)
        }
        item {
            Panel {
                Section(stringResource(R.string.security_title))
                Hint(stringResource(R.string.security_local))
                Hint(stringResource(R.string.security_remote))
                val privacy = if (stringResource(R.string.format_language) == "ru") "privacy/" else "en/privacy/"
                TextButton({
                    try {
                        context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,
                            "https://viktorykalinina.github.io/Somna/$privacy#manage".toUri()))
                    } catch (_: android.content.ActivityNotFoundException) {
                        context.tell(context.getString(R.string.security_no_browser))
                    }
                }) { Text(stringResource(R.string.security_more)) }
            }
        }
    }
    if (dialog == "auto") {
        GoalCalculator(diary, today, google.connected, document.connected) { dialog = null }
    } else dialog?.let { type ->
        val goal = type == "goal"
        val initial = if (goal) diary.goal(today) else diary.latency.minutes
        var hours by rememberSaveable { mutableStateOf((initial / 60).toString()) }
        var minutes by rememberSaveable { mutableStateOf((if (goal) initial % 60 else initial).toString()) }
        val value = if (goal) (hours.toIntOrNull() ?: -1) * 60 + (minutes.toIntOrNull() ?: -1)
            else minutes.toIntOrNull() ?: -1
        val valid = if (goal) minutes.toIntOrNull() in 0..59 && value in 1..MAX_MINUTES else value in 0..MAX_MINUTES
        AlertDialog(onDismissRequest = { dialog = null },
            title = { Text(if (goal) stringResource(R.string.goal) else stringResource(R.string.fall_asleep)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (goal) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            MinutesField(hours, stringResource(R.string.hours), Modifier.weight(1f)) { hours = it }
                            MinutesField(minutes, stringResource(R.string.minutes), Modifier.weight(1f)) { minutes = it }
                        }
                    } else {
                        LatencyField(minutes, stringResource(R.string.minutes)) { minutes = it }
                    }
                    Hint(when {
                        !valid && goal -> stringResource(R.string.goal_range)
                        !valid -> stringResource(R.string.delay_range)
                        goal -> stringResource(R.string.replace_goal, today.fmt())
                        else -> stringResource(R.string.delay_help)
                    }, color = if (valid) Muted else Red)
                }
            }, confirmButton = { TextButton({
                scope.launch {
                    runCatching {
                        if (goal) SleepStore.setGoal(context, value) else SleepStore.setDelay(context, value)
                    }.onSuccess { dialog = null }.onFailure { context.tell(context.getString(R.string.setting_error)) }
                }
            }, enabled = valid) { Text(stringResource(R.string.journal_save)) } },
            dismissButton = { TextButton({ dialog = null }) { Text(stringResource(R.string.journal_cancel)) } })
    }
}

@Composable
private fun SettingRow(icon: ImageVector, label: String, value: String, click: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(ButtonShape).clickable(onClick = click).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Token(icon)
        Spacer(Modifier.width(12.dp))
        Text(label, Modifier.weight(1f).padding(end = 8.dp), fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        Text(value, color = Violet, fontWeight = FontWeight.SemiBold)
        Icon(Icons.Rounded.ChevronRight, null, tint = Muted)
    }
}

@Composable
private fun AppearancePanel() {
    val context = LocalContext.current
    var theme by remember { mutableStateOf(Appearance.theme(context)) }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Contrast, null, tint = Violet, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Section(stringResource(R.string.appearance_theme))
        }
        Switcher(listOf(stringResource(R.string.theme_system), stringResource(R.string.theme_light),
            stringResource(R.string.theme_dark)), theme.ordinal) {
            val choice = ThemeMode.entries[it]
            if (Appearance.setTheme(context, choice)) theme = choice
            else context.tell(context.getString(R.string.protected_save_failed))
        }
    }
}
