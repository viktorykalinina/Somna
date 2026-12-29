package app.somna.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.somna.R
import app.somna.data.SleepStore
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.util.Locale

internal enum class CalendarPanel { DAYS, MONTHS, YEARS }

internal fun YearMonth.calendarDays(weekStart: Int): List<LocalDate> {
    val start = atDay(1).with(TemporalAdjusters.previousOrSame(DayOfWeek.of(weekStart)))
    return List(42) { start.plusDays(it.toLong()) }
}

private val YearMonth.gridStart get() = year - year % 12

internal class CalendarBounds(val first: LocalDate, val last: LocalDate) {
    private val start = YearMonth.from(first)
    private val end = YearMonth.from(last)

    fun contains(month: YearMonth) = month in start..end
    fun clamp(month: YearMonth) = month.coerceIn(start, end)

    fun step(month: YearMonth, panel: CalendarPanel, direction: Long): YearMonth? {
        val target = when (panel) {
            CalendarPanel.DAYS -> month.plusMonths(direction)
            CalendarPanel.MONTHS -> month.plusYears(direction)
            CalendarPanel.YEARS -> month.plusYears(direction * 12)
        }
        return clamp(target).takeIf {
            when (panel) {
                CalendarPanel.DAYS -> month != it
                CalendarPanel.MONTHS -> month.year != it.year
                CalendarPanel.YEARS -> month.gridStart != it.gridStart
            }
        }
    }
}

/** The caller only receives an explicitly confirmed day, never navigation or cancellation. */
@Composable
internal fun rememberDatePicker(
    day: LocalDate, latest: LocalDate, earliest: LocalDate = LocalDate.of(1900, 1, 1),
    pick: (LocalDate) -> Unit
): () -> Unit {
    var open by rememberSaveable { mutableStateOf(false) }
    if (open) {
        val limits = remember(earliest, latest) { CalendarBounds(minOf(earliest, latest), latest) }
        val weekStart = SleepStore.state.value?.weekStart?.day ?: 1
        SomnaCalendar(day, limits, weekStart, { open = false }) {
            open = false
            pick(it)
        }
    }
    return { open = true }
}

@Composable
private fun SomnaCalendar(
    initial: LocalDate, limits: CalendarBounds, firstDay: Int,
    dismiss: () -> Unit, confirm: (LocalDate) -> Unit
) {
    val locale = Locale.forLanguageTag(stringResource(R.string.format_language))
    val today = LocalDate.now()
    var selection by rememberSaveable { mutableStateOf(initial) }
    val date = selection.coerceIn(limits.first, limits.last)
    var cursor by rememberSaveable { mutableStateOf(YearMonth.from(date)) }
    val month = limits.clamp(cursor)
    var panel by rememberSaveable { mutableStateOf(CalendarPanel.DAYS) }
    fun select(day: LocalDate) {
        selection = day
        cursor = YearMonth.from(day)
        panel = CalendarPanel.DAYS
    }
    val previous = limits.step(month, panel, -1)
    val next = limits.step(month, panel, 1)
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.padding(14.dp).widthIn(max = 400.dp).fillMaxWidth(),
            shape = RoundedCornerShape(28.dp), color = PanelColor) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                DateBanner(date, locale, today in limits.first..limits.last) { select(today) }
                Column(Modifier.padding(horizontal = 12.dp).padding(top = 10.dp).pointerInput(month, panel, limits) {
                    var distance = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { distance = 0f },
                        onDragEnd = {
                            if (distance > 44.dp.toPx() && previous != null) cursor = previous
                            if (distance < -44.dp.toPx() && next != null) cursor = next
                        }
                    ) { _, dx -> distance += dx }
                }) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        IconButton({ previous?.let { cursor = it } }, enabled = previous != null) {
                            Icon(Icons.Rounded.ChevronLeft, stringResource(R.string.journal_earlier))
                        }
                        val label = when (panel) {
                            CalendarPanel.DAYS -> month.atDay(1).fmt("LLLL yyyy")
                                .replaceFirstChar { it.titlecase(locale) }
                            CalendarPanel.MONTHS -> month.year.toString()
                            CalendarPanel.YEARS -> stringResource(R.string.journal_range,
                                month.gridStart.toString(), (month.gridStart + 11).toString())
                        }
                        Row(Modifier.weight(1f).clip(ButtonShape).background(Mist).clickable(role = Role.Button) {
                            panel = when (panel) {
                                CalendarPanel.DAYS -> CalendarPanel.MONTHS
                                CalendarPanel.MONTHS -> CalendarPanel.YEARS
                                CalendarPanel.YEARS -> CalendarPanel.DAYS
                            }
                        }.heightIn(min = 44.dp).padding(horizontal = 6.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                            Text(label, Modifier.weight(1f, fill = false), fontSize = 16.sp, fontWeight = FontWeight.Bold,
                                color = Violet, textAlign = TextAlign.Center)
                            Icon(if (panel == CalendarPanel.YEARS) Icons.Rounded.KeyboardArrowUp
                                else Icons.Rounded.KeyboardArrowDown, null, Modifier.size(20.dp), tint = Violet)
                        }
                        IconButton({ next?.let { cursor = it } }, enabled = next != null) {
                            Icon(Icons.Rounded.ChevronRight, stringResource(R.string.journal_later))
                        }
                    }
                    if (panel == CalendarPanel.DAYS) {
                        CalendarDays(month, firstDay, locale, limits, today, date, ::select)
                    } else {
                        CalendarMonthsOrYears(month, panel, locale, limits) {
                            cursor = it
                            panel = if (panel == CalendarPanel.YEARS) CalendarPanel.MONTHS else CalendarPanel.DAYS
                        }
                    }
                }
                HorizontalDivider(Modifier.padding(top = 8.dp, start = 16.dp, end = 16.dp), color = Soft)
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(dismiss, Modifier.weight(1f), contentPadding = PaddingValues(6.dp)) {
                        Text(stringResource(R.string.journal_cancel), textAlign = TextAlign.Center)
                    }
                    Button({ confirm(date) }, Modifier.weight(1.15f).heightIn(min = 48.dp),
                        enabled = panel == CalendarPanel.DAYS && month == YearMonth.from(date),
                        shape = ButtonShape, contentPadding = PaddingValues(8.dp)) {
                        Text(stringResource(R.string.journal_apply), textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}

@Composable
private fun DateBanner(date: LocalDate, locale: Locale, allowToday: Boolean, today: () -> Unit) {
    Box(Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(Color(0xFF302A60), Color(0xFF7766C4))))) {
        Canvas(Modifier.matchParentSize()) {
            fun star(x: Float, y: Float, radius: Float) {
                val at = Offset(x * size.width, y * size.height)
                val ray = radius.dp.toPx()
                val color = Color(0xFFFFE5B3)
                drawCircle(color.copy(alpha = .12f), ray * 1.6f, at)
                drawLine(color, at - Offset(ray, 0f), at + Offset(ray, 0f), 1.5.dp.toPx())
                drawLine(color, at - Offset(0f, ray), at + Offset(0f, ray), 1.5.dp.toPx())
                drawCircle(color, ray * .43f, at)
            }
            star(.93f, .80f, 5f)
            star(.85f, .69f, 2f)
            star(.60f, .21f, 3f)
        }
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 14.dp, top = 10.dp, bottom = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 46.dp)) {
                val weekday = date.dayOfWeek.getDisplayName(TextStyle.FULL, locale)
                Text(weekday.replaceFirstChar { it.titlecase(locale) }, Modifier.weight(1f),
                    fontWeight = FontWeight.Medium, fontSize = 15.sp, color = Color(0xFFE4DFFF))
                if (allowToday) TextButton(today, colors = ButtonDefaults.textButtonColors(
                    contentColor = Color.White, containerColor = Color.White.copy(alpha = .15f))) {
                    Text(stringResource(R.string.journal_today))
                }
            }
            Text(date.fmt("d MMMM yyyy"), Modifier.fillMaxWidth(.86f).semantics { heading() },
                color = Color.White, fontSize = 25.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun CalendarDays(
    month: YearMonth, firstDay: Int, locale: Locale, limits: CalendarBounds,
    today: LocalDate, selected: LocalDate, select: (LocalDate) -> Unit
) {
    val days = remember(month, firstDay) { month.calendarDays(firstDay) }
    val formatter = remember(locale) { DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale) }
    val week = Week
    BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
        val scale = LocalDensity.current.fontScale
        val width = maxWidth.value / 7 / scale
        val daySize = minOf(width * .53f, 16f).sp
        val diameter = (maxWidth / 7 - 2.dp).coerceIn(1.dp, 39.dp)
        Column {
            Row {
                repeat(7) { index ->
                    val day = days[index].dayOfWeek
                    val name = week[day.value - 1]
                    val compact = if (width < 11f * name.length) day.getDisplayName(TextStyle.NARROW, locale) else name
                    Text(compact, Modifier.weight(1f).padding(vertical = 10.dp),
                        color = Muted, fontSize = minOf(width * .4f, 13f).sp, fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center, maxLines = 1)
                }
            }
            repeat(6) { row ->
                Row {
                    repeat(7) { col ->
                        val date = days[row * 7 + col]
                        val enabled = date in limits.first..limits.last
                        val chosen = date == selected
                        val ink = when {
                            chosen -> OnViolet
                            !enabled -> Muted.copy(alpha = .42f)
                            date == today -> Violet
                            date.month != month.month -> Muted.copy(alpha = .7f)
                            else -> Ink
                        }
                        val description = remember(date, formatter) { date.format(formatter) }
                        Box(Modifier.weight(1f).heightIn(min = 44.dp).clip(ButtonShape)
                            .semantics { contentDescription = description }
                            .selectable(chosen, enabled, Role.RadioButton) { select(date) },
                            contentAlignment = Alignment.Center) {
                            val mark = when {
                                chosen -> Modifier.background(Violet, CircleShape)
                                date == today && enabled -> Modifier.border(1.dp, Violet, CircleShape)
                                else -> Modifier
                            }
                            Box(Modifier.size(diameter).then(mark),
                                contentAlignment = Alignment.Center) {
                                Text(date.dayOfMonth.toString(), color = ink, fontSize = daySize, lineHeight = daySize * 1.2f,
                                    fontWeight = if (chosen || date == today) FontWeight.Bold else FontWeight.Medium)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CalendarMonthsOrYears(
    month: YearMonth, panel: CalendarPanel, locale: Locale, limits: CalendarBounds, select: (YearMonth) -> Unit
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp).selectableGroup()) {
        repeat(4) { row ->
            Row {
                repeat(3) { col ->
                    val index = row * 3 + col
                    val yearGrid = panel == CalendarPanel.YEARS
                    val target = if (yearGrid) month.withYear(month.gridStart + index) else month.withMonth(index + 1)
                    val chosen = target == month
                    val enabled = if (yearGrid) target.year in limits.first.year..limits.last.year else limits.contains(target)
                    val label = if (yearGrid) target.year.toString() else
                        target.month.getDisplayName(TextStyle.SHORT_STANDALONE, locale).trimEnd('.')
                            .replaceFirstChar { it.titlecase(locale) }
                    Box(Modifier.weight(1f).padding(4.dp).clip(ButtonShape)
                        .background(if (chosen) Violet else Paper)
                        .selectable(chosen, enabled, Role.RadioButton) { select(limits.clamp(target)) }
                        .heightIn(min = 64.dp).padding(4.dp), contentAlignment = Alignment.Center) {
                        Text(label, color = if (chosen) OnViolet else if (enabled) Ink else Muted.copy(alpha = .45f),
                            textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
