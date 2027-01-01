package app.somna.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import app.somna.R
import app.somna.habits.WellbeingCheckIn
import app.somna.data.*
import app.somna.tracking.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.flow.StateFlow

val Shape = RoundedCornerShape(22.dp)
val ButtonShape = RoundedCornerShape(16.dp)
val Pad = PaddingValues(horizontal = 20.dp, vertical = 14.dp)

@Composable
fun Long.lengthText(): String {
    val minutes = this / MINUTE
    return when {
        this in 1 until MINUTE -> stringResource(R.string.duration_seconds)
        minutes % 60 == 0L -> stringResource(R.string.duration_hours, minutes / 60)
        minutes < 60 -> stringResource(R.string.duration_minutes, minutes)
        else -> stringResource(R.string.duration_both, minutes / 60, minutes % 60)
    }
}

private val displayLocale: Locale
    @Composable get() = Locale.forLanguageTag(stringResource(R.string.format_language))

val Week: List<String>
    @Composable get() {
        val locale = displayLocale
        return remember(locale) {
            DayOfWeek.entries.map { day ->
                day.getDisplayName(java.time.format.TextStyle.SHORT, locale)
                    .trimEnd('.').replaceFirstChar { it.titlecase(locale) }
            }
        }
    }

@Composable
fun LocalDate.fmt(pattern: String = "d MMMM"): String {
    val locale = displayLocale
    return format(remember(pattern, locale) { app.somna.i18n.displayDateFormatter(pattern, locale) })
}

fun Long.clock(zone: ZoneId) = local(zone).format(DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT))

@Composable
fun Long.timeLabel(day: LocalDate, zone: ZoneId): String {
    val date = day(zone)
    return (if (date == day) "" else date.fmt("d MMM") + " ") + clock(zone)
}
@Composable
internal fun periodLabel(start: Long, end: Long, day: LocalDate?, zone: ZoneId, endZone: ZoneId = zone): String {
    val different = start.local(zone).offset != end.local(endZone).offset
    val from = (if (day == null) start.clock(zone) else start.timeLabel(day, zone)) +
        if (different) " " + start.local(zone).offset.utcLabel() else ""
    val until = (if (day == null) end.clock(endZone) else end.timeLabel(day, endZone)) +
        if (different) " " + end.local(endZone).offset.utcLabel() else ""
    return if (from == until && end - start in 1 until MINUTE) {
        from + " · " + (end - start).lengthText()
    } else stringResource(R.string.journal_range, from, until)
}

fun Context.tell(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

@Composable
fun Title(label: String, side: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        BoxWithConstraints(Modifier.weight(1f)) {
            val size = when {
                maxWidth < 156.dp -> 20.sp
                maxWidth < 187.dp -> 24.sp
                else -> 29.sp
            }
            Text(label, fontSize = size, lineHeight = size * 1.18f,
                fontWeight = FontWeight.Bold, letterSpacing = (-0.7).sp)
        }
        side()
        AccountBadge()
    }
}

@Composable
fun Section(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, fontWeight = FontWeight.Bold, fontSize = 19.sp, lineHeight = 24.sp)
}

@Composable
fun Hint(text: String, modifier: Modifier = Modifier, color: Color = Muted) {
    Text(text, modifier, color = color, fontSize = 14.sp, lineHeight = 20.sp)
}

@Composable
fun Panel(modifier: Modifier = Modifier, body: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().clip(Shape).background(PanelColor).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp), content = body)
}

@Composable
fun Action(label: String, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = 54.dp), enabled = enabled, shape = ButtonShape) {
        Icon(icon, null, Modifier.size(21.dp))
        Spacer(Modifier.width(9.dp))
        Text(label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun Token(icon: ImageVector, color: Color = Violet, fill: Color = Mist) {
    Box(Modifier.size(42.dp).background(fill, CircleShape), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = color, modifier = Modifier.size(22.dp))
    }
}

@Composable
internal fun LocalDate.historyLabel(today: LocalDate): String {
    val date = fmt(if (year == today.year) "d MMMM" else "d MMMM yyyy")
    return when (this) {
        today -> stringResource(R.string.today_date, date)
        today.minusDays(1) -> stringResource(R.string.yesterday_date, date)
        else -> date
    }
}

@Composable
fun DayPicker(day: LocalDate, today: LocalDate, onPick: (LocalDate) -> Unit) {
    val choose = rememberDatePicker(day, today, pick = onPick)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton({ onPick(day.minusDays(1)) }) { Icon(Icons.Rounded.ChevronLeft, stringResource(R.string.previous_day)) }
        Text(day.historyLabel(today),
            Modifier.weight(1f).clip(ButtonShape).clickable(onClick = choose)
                .padding(vertical = 12.dp), textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold)
        IconButton({ onPick(day.plusDays(1)) }, enabled = day < today) {
            Icon(Icons.Rounded.ChevronRight, stringResource(R.string.next_day))
        }
    }
}

@Composable
fun Switcher(titles: List<String>, index: Int, onChange: (Int) -> Unit) {
    val selectedFill = if (Dark) Violet else PanelColor
    val selectedText = if (Dark) OnViolet else Violet
    Row(Modifier.fillMaxWidth().selectableGroup().clip(ButtonShape).background(Mist).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
        titles.forEachIndexed { i, text ->
            Text(text, Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                .background(if (i == index) selectedFill else Color.Transparent)
                .selectable(i == index, role = Role.RadioButton) { if (i != index) onChange(i) }.padding(vertical = 10.dp),
                fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold,
                color = if (i == index) selectedText else Muted, textAlign = TextAlign.Center)
        }
    }
}

private val LocalDiaryDraft = staticCompositionLocalOf<MutableState<Boolean>> { error("Missing diary host") }

@Composable
internal fun ProtectDiaryDraft() {
    val draft = LocalDiaryDraft.current
    DisposableEffect(draft) {
        draft.value = true
        onDispose { draft.value = false }
    }
}

@Composable
fun Somna(status: StateFlow<TrackingStatus?>, failed: StateFlow<Boolean>, retry: () -> Unit,
          widgetTarget: kotlinx.coroutines.flow.MutableStateFlow<Int?>, invitation: StateFlow<String?>, dismissInvite: () -> Unit) {
    val tracking by status.collectAsState()
    val error by failed.collectAsState()
    val state by SleepStore.state.collectAsState()
    val diary = state
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var choice by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    var zone by remember { mutableStateOf(ZoneId.systemDefault()) }
    val today = now.day(zone)
    val day = historyDate(choice, today)
    fun select(date: LocalDate) { choice = historyChoice(date, today) }
    var checkInDay by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    val diaryDraft = remember { mutableStateOf(false) }
    val app = LocalContext.current.applicationContext
    var revision by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(app, diaryDraft.value) {
        // The system minute event runs only while this screen is visible.
        // Catch up after pausing without waking the device in the background.
        fun refresh(reset: Boolean) {
            if (diaryDraft.value) return
            val time = System.currentTimeMillis()
            if (reset || time < now) revision++
            zone = ZoneId.systemDefault()
            now = time
        }
        refresh(false)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                refresh(intent.action != Intent.ACTION_TIME_TICK)
            }
        }
        val filter = IntentFilter(Intent.ACTION_TIME_TICK).apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
        }
        ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        onPauseOrDispose { app.unregisterReceiver(receiver) }
    }
    val labels = listOf(stringResource(R.string.journal_history), stringResource(R.string.journal_statistics), stringResource(R.string.settings))
    val icons = listOf(Icons.Rounded.Bedtime, Icons.Rounded.BarChart, Icons.Rounded.Settings)
    SomnaTheme {
        if (diary == null) {
            Box(Modifier.fillMaxSize().background(Paper).padding(20.dp), contentAlignment = Alignment.Center) {
                if (error) Panel {
                    Section(stringResource(R.string.open_error))
                    Hint(stringResource(R.string.file_safe))
                    Action(stringResource(R.string.try_again), Icons.Rounded.Refresh, onClick = retry)
                } else CircularProgressIndicator()
            }
            return@SomnaTheme
        }
        // A clock tick should not regroup the entire archive. Only future
        // entries (e.g. a corrected clock) can become visible without a write.
        val pending = remember(diary, revision) {
            (diary.reviews.values.asSequence().mapNotNull { it.parts.lastOrNull()?.end } +
                diary.spans.asSequence().map { it.end }).filter { it > now }.sorted().toList()
        }
        val journal = remember(diary, zone, today, revision, pending.binarySearch(now)) {
            Journal(diary, zone, now)
        }
        val editor = androidx.lifecycle.viewmodel.compose.viewModel<EditState>()
        val editing = editor.session
        val incoming by invitation.collectAsState()
        val request by widgetTarget.collectAsState()
        var widgetKey by rememberSaveable { mutableIntStateOf(0) }
        LaunchedEffect(request) {
            val target = request ?: return@LaunchedEffect
            // A launcher tap must never discard a draft.
            if (editing == null && !diaryDraft.value) {
                now = System.currentTimeMillis()
                choice = null
                tab = if (target in 0..2) target else 0
                widgetKey++
                val currentZone = ZoneId.systemDefault()
                val currentDay = now.day(currentZone)
                if (target == 3) editor.begin(Journal(diary, currentZone, now), currentDay)
                if (target == 4) checkInDay = currentDay
            }
            widgetTarget.compareAndSet(target, null)
        }
        AccountHost {
            if (editing != null) {
                key(editing.day) {
                    Editor(editor, editing, today, zone, now, openToday = {
                        choice = null
                        editor.begin(journal, today)
                    }, finished = { date, check ->
                        select(date)
                        if (check) checkInDay = date
                    })
                }
            } else Scaffold(bottomBar = {
                NavigationBar(containerColor = PanelColor, tonalElevation = 0.dp) {
                    labels.forEachIndexed { i, title ->
                        NavigationBarItem(tab == i, { tab = i }, icon = { Icon(icons[i], null) },
                            label = { Text(title, fontSize = 12.sp, fontWeight = FontWeight.Medium) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = Violet, selectedTextColor = Violet, indicatorColor = Mist,
                                unselectedIconColor = Muted, unselectedTextColor = Muted))
                    }
                }
            }) { padding ->
                Box(Modifier.fillMaxSize().padding(padding)) {
                    key(widgetKey) {
                        when (tab) {
                            0 -> CompositionLocalProvider(LocalDiaryDraft provides diaryDraft) {
                                History(journal, day, today, now, tracking, retry, ::select) {
                                    editor.begin(journal, day)
                                }
                            }
                            1 -> Statistics(journal, today) { select(it); tab = 0 }
                            2 -> Settings(diary, today, tracking, retry) { date ->
                                select(date)
                                tab = 0
                                editor.begin(journal, date)
                            }
                        }
                    }
                }
            }
            if (editing == null && incoming == null && !diaryDraft.value) {
                checkInDay?.let { date ->
                    key(date) { WellbeingCheckIn(date) { checkInDay = null } }
                }
            }
            incoming?.let { id ->
                key(id) { SharingDialog(invitationId = id, close = dismissInvite) }
            }
        }
    }
}
