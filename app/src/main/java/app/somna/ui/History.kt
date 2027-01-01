package app.somna.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.somna.R
import app.somna.data.*
import app.somna.tracking.*
import java.time.LocalDate
import kotlin.random.Random
import kotlinx.coroutines.launch

@Composable
fun History(journal: Journal, day: LocalDate, today: LocalDate, now: Long, status: TrackingStatus?,
            retry: () -> Unit, pick: (LocalDate) -> Unit, edit: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val watch by app.somna.watch.WatchSync.state.collectAsState()
    val fromWatch = watch.sessions.any { record ->
        record.asleep.isNotEmpty() && journal.watchDate(record) == day &&
            "watch-" + record.id !in journal.diary.reviews
    }
    var section by rememberSaveable { mutableIntStateOf(0) }
    val daily = remember(journal, day) { journal.daily(day) }
    val breakdown = remember(journal, daily) { journal.sleepDay(daily) }
    val draft = key(journal, day, watch.sessions, section == 0) {
        produceState<SleepDraft?>(null) {
            if (section == 0) value = withContext(Dispatchers.Default) {
                journal.sleepDraft(day, watch.sessions.sleepWindows())
            }
        }.value
    }
    val candidates = draft?.pendingIds?.size ?: 0
    val auto = draft?.autoIds.orEmpty()
    var mark by remember(day) { mutableStateOf<Set<String>?>(null) }
    fun changeMark(value: Boolean) {
        val pendingIds = mark
        scope.launch {
            runCatching { SleepStore.markNoSleep(context, day, value, watch.sessions.sleepWindows(), pendingIds) }
                .onFailure { context.tell(context.getString(R.string.journal_mark_failed)) }
            mark = null
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = Pad, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Title(stringResource(R.string.journal_history)) {
                IconButton(rememberDatePicker(day, today, pick = pick),
                    Modifier.background(PanelColor, CircleShape)) { Icon(Icons.Rounded.CalendarMonth, stringResource(R.string.journal_choose_date)) }
            }
        }
        item {
            Column(Modifier.fillMaxWidth().clip(Shape).background(PanelColor).padding(8.dp, 2.dp, 8.dp, 12.dp)) {
                DayPicker(day, today, pick)
                HistoryWeeks(journal, day, today, pick)
                if (day != today) TextButton({ pick(today) }, Modifier.align(Alignment.CenterHorizontally)) {
                    Text(stringResource(R.string.journal_today))
                }
            }
        }
        item {
            Switcher(listOf(stringResource(R.string.routine_sleep), stringResource(R.string.routine_diary),
                stringResource(R.string.routine_audio)), section) { section = it }
        }
        if (section == 1) {
            item { app.somna.habits.HabitPanel(day) }
            return@LazyColumn
        }
        if (section == 2) {
            item { app.somna.sound.SoundPanel(day) }
            return@LazyColumn
        }
        item { NightCard(daily, journal.defaultGuide, journal.zone, now) }
        item { Action(stringResource(R.string.journal_edit_sleep), Icons.Rounded.Edit, enabled = draft != null, onClick = edit) }
        if (day == today) item { app.somna.reminder.ReminderPanel(compact = true) }
        if (auto.isNotEmpty()) item {
            Row(Modifier.fillMaxWidth().clip(ButtonShape).background(Mist).clickable(onClick = edit).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Bedtime, null, tint = Violet)
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.auto_sleep_preview, auto.size), Modifier.weight(1f), color = Violet)
                Icon(Icons.Rounded.ChevronRight, null, tint = Violet)
            }
        }
        if (fromWatch) item {
            Row(Modifier.fillMaxWidth().clip(ButtonShape).background(Mist).clickable(onClick = edit).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Watch, null, tint = Violet)
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.journal_review_watch), Modifier.weight(1f), color = Violet)
                Icon(Icons.Rounded.ChevronRight, null, tint = Violet)
            }
        }
        if (status != TrackingStatus.READY && status != null) item { AccessPanel(status, retry) }
        if (breakdown.main.isNotEmpty()) item { ContinuityPanel(breakdown, journal) }
        if (daily.total > 0) item { SleepStagesPanel(journal, day, watch.sessions) }
        if (daily.sleeps.isNotEmpty()) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Section(stringResource(R.string.journal_periods), Modifier.weight(1f))
                    Hint(stringResource(R.string.journal_period_count, daily.sleeps.size))
                }
            }
            if (daily.overlaps) item { Hint(stringResource(R.string.journal_overlap_counted)) }
            items(daily.sleeps) { sleep ->
                val extra = sleep in breakdown.naps
                val daytime = extra && sleep.start.local(journal.onsetZone(sleep)).hour in 8..19
                Row(Modifier.fillMaxWidth().clip(Shape).background(PanelColor).clickable(onClick = edit).padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (daytime) Token(Icons.Rounded.WbSunny,
                        if (Dark) Color(0xFFFFD280) else Color(0xFF885410),
                        if (Dark) Color(0xFF503B24) else Color(0xFFFFF1CF))
                    else Token(Icons.Rounded.Bedtime)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(periodLabel(sleep.start, sleep.end, null, journal.onsetZone(sleep), journal.wakeZone(sleep)),
                            fontWeight = FontWeight.Bold, fontSize = 17.sp)
                        Hint(when {
                            daytime -> stringResource(R.string.journal_nap)
                            extra -> stringResource(R.string.routine_other)
                            sleep != breakdown.main.firstOrNull() -> stringResource(R.string.routine_continue)
                            else -> stringResource(R.string.routine_main)
                        })
                        if (sleep.start.day(journal.onsetZone(sleep)) != day) Hint(stringResource(R.string.journal_started_on,
                            sleep.start.day(journal.onsetZone(sleep)).fmt()))
                    }
                    Text(sleep.duration.lengthText(), color = Violet, fontWeight = FontWeight.SemiBold)
                }
            }
        } else item {
            Panel {
                Section(when {
                    daily.recorded -> stringResource(R.string.journal_no_sleep)
                    candidates > 0 -> stringResource(R.string.journal_choose_sleep)
                    else -> stringResource(R.string.journal_no_entries)
                })
                Hint(when {
                    daily.recorded -> stringResource(R.string.journal_zero_average)
                    auto.isNotEmpty() -> stringResource(R.string.auto_sleep_review)
                    candidates > 0 -> stringResource(R.string.journal_review_pauses, candidates)
                    else -> stringResource(R.string.journal_manual_hint)
                })
                TextButton({ if (daily.recorded) changeMark(false) else mark = draft?.pendingIds }, enabled = draft != null,
                    contentPadding = PaddingValues(0.dp)) {
                    Icon(if (daily.recorded) Icons.AutoMirrored.Rounded.Undo else Icons.Rounded.DoNotDisturbOn, null, Modifier.size(19.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (daily.recorded) stringResource(R.string.journal_unmark) else stringResource(R.string.journal_no_sleep))
                }
            }
        }
        if (daily.sleeps.isNotEmpty() && candidates > 0) item {
            Hint(stringResource(R.string.journal_new_pauses, candidates), Modifier.padding(horizontal = 4.dp))
        }
    }
    if (mark != null) AlertDialog(onDismissRequest = { mark = null },
        title = { Text(stringResource(R.string.journal_confirm_zero)) },
        text = { Text(stringResource(R.string.journal_confirm_zero_details, day.fmt())) },
        confirmButton = { TextButton({ changeMark(true) }) { Text(stringResource(R.string.journal_record_zero)) } },
        dismissButton = { TextButton({ mark = null }) { Text(stringResource(R.string.journal_cancel)) } })
}

@Composable
private fun HistoryWeeks(journal: Journal, day: LocalDate, today: LocalDate, pick: (LocalDate) -> Unit) {
    val weeks = remember(today, journal.diary.weekStart.day) { HistoryWeeks(today, journal.diary.weekStart.day) }
    val page = weeks.page(day)
    // Calendar jumps and external date changes start a fresh viewport. Only
    // the weekday row moves during a drag; the diary changes once on settle.
    key(weeks, page) {
        val pager = rememberPagerState(initialPage = page, pageCount = { weeks.count })
        val selected by rememberUpdatedState(day)
        val select by rememberUpdatedState(pick)
        LaunchedEffect(pager) {
            snapshotFlow { pager.settledPage }.collect { target ->
                if (target != page) select(weeks.move(selected, target))
            }
        }
        HorizontalPager(pager, modifier = Modifier.fillMaxWidth()) { i ->
            WeekStrip(journal, weeks.move(day, i), today, pick, showMarks = true)
        }
    }
}

@Composable
internal fun WeekStrip(journal: Journal, day: LocalDate, today: LocalDate, pick: (LocalDate) -> Unit, showMarks: Boolean) {
    Row(Modifier.fillMaxWidth()) {
        journal.weekDates(day).forEach { date ->
            val selected = date == day
            val entry = if (showMarks && date <= today) journal.daily(date) else null
            val label = date.fmt("d MMMM, EEE")
            val description = when {
                date > today -> stringResource(R.string.journal_future, label)
                entry == null -> label
                !entry.recorded -> stringResource(R.string.journal_chart_no_data, label)
                else -> stringResource(R.string.journal_chart_description, label, entry.total.lengthText(), entry.goal.lengthText()) +
                    entry.rating?.let { ", " + stringResource(it.label) }.orEmpty()
            }
            val color = when {
                selected -> OnViolet
                date > today -> Muted.copy(alpha = .60f)
                date == today -> Violet
                else -> Ink
            }
            Column(Modifier.weight(1f).padding(horizontal = 2.dp).clip(RoundedCornerShape(16.dp))
                .background(if (selected) Violet else Color.Transparent)
                .semantics { contentDescription = description }
                .selectable(selected, enabled = date <= today, role = Role.Button) { pick(date) }
                .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text(Week[date.dayOfWeek.value - 1], fontSize = 12.sp, lineHeight = 16.sp, color = color.copy(alpha = .82f))
                Text(date.dayOfMonth.toString(), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = color)
                if (showMarks) {
                    Spacer(Modifier.height(4.dp))
                    val palette = if (selected && !Dark) SleepColors.night else SleepColors.chart(Dark && !selected)
                    val dot = entry?.rating?.let { Color(palette[it]) } ?: Color.Transparent
                    Box(Modifier.size(6.dp).background(dot, CircleShape))
                }
            }
        }
    }
}

@Composable
fun AccessPanel(status: TrackingStatus, retry: () -> Unit) {
    val context = LocalContext.current
    val denied = status == TrackingStatus.NO_ACCESS
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.PhonelinkSetup, null, tint = Violet)
            Spacer(Modifier.width(10.dp))
            Section(if (denied) stringResource(R.string.journal_screen_activity) else stringResource(R.string.journal_refresh_failed))
        }
        Hint(if (denied) stringResource(R.string.journal_allow_usage)
            else stringResource(R.string.journal_events_unavailable))
        TextButton({
            if (!denied) retry()
            else if (!ScreenTracker.openSettings(context)) context.tell(context.getString(R.string.journal_usage_settings_hint))
        }, contentPadding = PaddingValues(0.dp)) {
            Text(if (denied) stringResource(R.string.journal_usage_settings) else stringResource(R.string.journal_retry))
            Icon(Icons.Rounded.ChevronRight, null)
        }
    }
}

@Composable
private fun NightCard(daily: Daily, fallback: Boolean, zone: java.time.ZoneId, now: Long) {
    val sky = rememberSkyPosition()
    val lunar = rememberMoon(daily.day, zone, sky.location, now)
    val label = lunar.description()
    SkyDialog(sky, lunar)
    val tint = daily.rating?.let { Color(SleepColors.night[it]) } ?: Color.White
    val gold = Color(0xFFFFE4A5)
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp))
        .background(Brush.linearGradient(listOf(Color(0xFF292551), Color(0xFF514585), Color(0xFF8D79CA))))) {
        Canvas(Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            val moon = Offset(.811f * w, .34f * h)
            val radius = minOf(.101f * w, .195f * h)
            val random = Random(7)
            repeat(44) {
                val point = Offset((.44f + .55f * random.nextFloat()) * w, random.nextFloat() * .8f * h)
                drawCircle(Color.White.copy(.35f + random.nextFloat() * .6f), (.4f + random.nextFloat() * .75f).dp.toPx(), point)
            }
            drawMoon(moon, radius, lunar)
            fun star(x: Float, y: Float, s: Float) {
                drawPath(Path().apply {
                    moveTo(x, y-s)
                    quadraticTo(x, y, x+s*.75f, y)
                    quadraticTo(x, y, x, y+s)
                    quadraticTo(x, y, x-s*.75f, y)
                    quadraticTo(x, y, x, y-s)
                }, gold)
            }
            star(w*.635f, h*.33f, 7.dp.toPx())
            star(w*.916f, h*.137f, 7.dp.toPx())
            star(w*.94f, h*.41f, 5.dp.toPx())
            fun hills(color: Color, a: Float, b: Float, c: Float) {
                drawPath(Path().apply {
                    moveTo(.05f*w, h)
                    cubicTo(.38f*w, a*h, .56f*w, b*h, .72f*w, c*h)
                    cubicTo(.78f*w, (c-.15f)*h, .91f*w, (c-.16f)*h, w, (c-.26f)*h)
                    lineTo(w, h)
                    close()
                }, color)
            }
            hills(Color(0xFF8171BB), 1.08f, .52f, .77f)
            hills(Color(0xFF60549E), 1.30f, .63f, .88f)
            hills(Color(0xFF403873), 1.12f, .8f, .965f)
            for (i in 0..15) {
                val x = w * (.74f + i * .018f)
                val base = h * (1.04f - .016f * i)
                val height = h * (.055f + .12f * random.nextFloat()) * (i + 6) / 18f
                drawPath(Path().apply {
                    moveTo(x, base - height)
                    lineTo(x - height * .28f, base)
                    lineTo(x + height * .28f, base)
                    close()
                }, Color(0xFF403873))
            }
        }
        Column(Modifier.padding(22.dp, 18.dp, 22.dp, 10.dp)) {
            Text(stringResource(R.string.journal_total), color = Color.White, fontSize = 15.sp)
            Spacer(Modifier.height(8.dp))
            Text(if (!daily.recorded) stringResource(R.string.journal_no_data) else daily.total.lengthText(),
                fontWeight = FontWeight.Bold, color = tint, fontSize = if (daily.recorded) 34.sp else 28.sp, lineHeight = 40.sp)
            daily.rating?.let {
                Spacer(Modifier.height(6.dp))
                Text(stringResource(it.label), Modifier.background(tint, CircleShape).padding(10.dp, 3.dp),
                    color = Color(0xFF252043), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.journal_goal, daily.goal.lengthText()), fontWeight = FontWeight.Medium, color = Color.White, fontSize = 14.sp)
            Spacer(Modifier.height(9.dp))
            Box(Modifier.fillMaxWidth(.56f).height(6.dp).clip(CircleShape).background(Color.White.copy(.23f))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth((daily.total.toFloat() / daily.goal).coerceIn(0f, 1f))
                    .background(tint, CircleShape))
            }
            Spacer(Modifier.height(5.dp))
            SleepGuideInfo(daily.guide, fallback, Color.White)
        }
        Box(Modifier.matchParentSize()) {
            Box(Modifier.align(Alignment.TopEnd).fillMaxWidth(.36f).fillMaxHeight(.69f)
                .clip(RoundedCornerShape(30.dp))
                .semantics { contentDescription = label }
                .clickable(role = Role.Button) { sky.show() })
        }
    }
}
