package app.somna.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.somna.R
import app.somna.data.*
import java.time.LocalDate

private val Period.first: LocalDate get() = days.first().day
private val Period.last: LocalDate get() = days.last().day

@Composable
fun Statistics(journal: Journal, today: LocalDate, open: (LocalDate) -> Unit) {
    var section by rememberSaveable { mutableIntStateOf(0) }
    val latest = today.minusDays(1)
    var routineChoice by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    val routineEnd = historyDate(routineChoice, latest)
    var mode by rememberSaveable { mutableIntStateOf(0) }
    var average by rememberSaveable { mutableStateOf(false) }
    var choice by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    val day = historyDate(choice, today)
    var selected by rememberSaveable(journal.diary.weekStart.day) { mutableIntStateOf(-1) }
    val periods = remember(mode, day, journal, today) { journal.chartPeriods(mode, day, today) }
    val summary = periods.chartSummary(selected, today)
    val averageMode = average && mode != 0
    val start = periods.first().first
    val end = periods.last().last
    fun page(forward: Boolean) {
        val sign = if (forward) 1L else -1L
        choice = historyChoice(day.shiftPeriod(mode, sign * periods.size, today), today)
        selected = -1
    }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Title(stringResource(R.string.journal_statistics)) {
                val choose = rememberDatePicker(if (section == 1) routineEnd else day,
                    if (section == 1) latest else today) {
                    if (section == 1) routineChoice = historyChoice(it, latest)
                    else {
                        choice = historyChoice(it, today)
                        selected = -1
                    }
                }
                IconButton(choose,
                    Modifier.background(PanelColor, CircleShape)) { Icon(Icons.Rounded.CalendarMonth, stringResource(R.string.journal_choose_date)) }
            }
            Switcher(listOf(stringResource(R.string.journal_my_sleep), stringResource(R.string.routine_tab),
                stringResource(R.string.journal_comparison)), section) { section = it; selected = -1 }
            if (section != 1) Switcher(listOf(stringResource(R.string.journal_days), stringResource(R.string.journal_weeks),
                stringResource(R.string.journal_months), stringResource(R.string.routine_years)), mode) { mode = it; selected = -1 }
        }
        if (section == 1) {
            RoutinePanel(journal, routineEnd, latest, { routineChoice = historyChoice(it, latest) }, open)
            return@Column
        }
        if (section == 2) {
            Comparison(journal, mode, day, today) { choice = historyChoice(it, today) }
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = Pad, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item {
                Panel {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        IconButton({ page(false) }) { Icon(Icons.Rounded.ChevronLeft, stringResource(R.string.journal_earlier)) }
                        Text(stringResource(R.string.journal_range,
                            start.fmt(if (start.year == end.year) "d MMM" else "d MMM yyyy"), end.fmt("d MMM yyyy")),
                            Modifier.weight(1f), fontSize = 15.sp, textAlign = TextAlign.Center, fontWeight = FontWeight.Bold)
                        IconButton({ page(true) }, enabled = end < today) { Icon(Icons.Rounded.ChevronRight, stringResource(R.string.journal_later)) }
                    }
                    if (mode != 0) Switcher(listOf(stringResource(R.string.journal_total), stringResource(R.string.journal_average)), if (average) 1 else 0) { average = it == 1 }
                    Graph(periods, mode, selected, averageMode, today) { selected = if (it == selected) -1 else it }
                    val palette = SleepColors.chart(Dark)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Legend(Color(palette[SleepRating.RECOMMENDED]), stringResource(R.string.rating_ok))
                            Legend(Color(palette[SleepRating.HIGH]), stringResource(R.string.rating_outside))
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Legend(Color(palette[SleepRating.NEAR_LOW]), stringResource(R.string.rating_near))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                val targetColor = Muted
                                Canvas(Modifier.size(21.dp, 3.dp)) {
                                    drawLine(targetColor, Offset.Zero, Offset(size.width, 0f), 2.dp.toPx(),
                                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(9f, 5f)))
                                }
                                Text(stringResource(R.string.journal_target), Modifier.padding(start = 4.dp), fontSize = 12.sp, color = Muted)
                            }
                        }
                    }
                    SleepGuideInfo(journal.guide, journal.defaultGuide)
                    Hint(if (selected < 0) stringResource(R.string.journal_tap_column) else stringResource(R.string.journal_tap_again))
                }
            }
            item {
                Panel {
                    Text(if (selected < 0) stringResource(R.string.journal_full_period) else if (mode == 0) summary.first.fmt()
                        else stringResource(R.string.journal_range, summary.first.fmt("d MMM"), summary.last.fmt("d MMM")),
                        fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    val dailyRating = summary.days.singleOrNull()?.rating
                    Row(Modifier.fillMaxWidth()) {
                        listOf(stringResource(R.string.journal_average) to summary.average, stringResource(R.string.journal_total) to summary.total).forEach { (label, value) ->
                            Column(Modifier.weight(1f)) {
                                Hint(label)
                                Text(if (summary.count > 0) value.lengthText() else stringResource(R.string.journal_no_data),
                                    fontSize = 19.sp, fontWeight = FontWeight.Bold,
                                    color = dailyRating?.let { Color(SleepColors.text(Dark)[it]) } ?: Violet)
                            }
                        }
                    }
                    HorizontalDivider(color = Soft)
                    val target = summary.chartGoal(averageMode)
                    Hint(stringResource(R.string.journal_days_count, summary.count, summary.days.size) + ". " + when {
                        target == null -> stringResource(R.string.journal_empty_summary)
                        averageMode -> stringResource(R.string.journal_average_goal, target.lengthText())
                        else -> stringResource(R.string.journal_total_goal, target.lengthText())
                    })
                    Hint(stringResource(R.string.journal_exclude_missing))
                }
            }
            item { Section(stringResource(R.string.journal_by_day)) }
            items(summary.days.asReversed(), key = { it.day.toEpochDay() }) { row ->
                Row(Modifier.fillMaxWidth().clip(ButtonShape).background(PanelColor).clickable { open(row.day) }
                    .padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(row.day.fmt("d MMMM, EEE"), fontWeight = FontWeight.SemiBold)
                        if (row.recorded) Hint(stringResource(R.string.journal_goal, row.goal.lengthText()))
                    }
                    Column(Modifier.weight(.9f), horizontalAlignment = Alignment.End) {
                        Text(if (row.recorded) row.total.lengthText() else stringResource(R.string.journal_no_data),
                            color = row.rating?.let { Color(SleepColors.text(Dark)[it]) } ?: Muted,
                            fontWeight = FontWeight.SemiBold)
                        row.rating?.let { Hint(stringResource(it.label)) }
                    }
                    Icon(Icons.Rounded.ChevronRight, null, tint = Muted)
                }
            }
        }
    }
}

@Composable
private fun Legend(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(9.dp).background(color, CircleShape))
        Text(label, Modifier.padding(start = 4.dp), fontSize = 12.sp, color = Muted)
    }
}

@Composable
private fun Graph(periods: List<Period>, mode: Int, selected: Int, average: Boolean, today: LocalDate, choose: (Int) -> Unit) {
    val ceiling = periods.chartCeilingHours(average)
    val gridColor = Soft
    val dividerColor = PanelColor.copy(.55f)
    val targetColor = Muted
    val palette = SleepColors.chart(Dark)
    val belowColor = Color(palette[SleepRating.LOW])
    Row(Modifier.fillMaxWidth()) {
        if (ceiling != null) {
            Column(Modifier.height(194.dp), verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End) {
                for (line in 4 downTo 0) Text(stringResource(R.string.journal_axis_hours, line * ceiling / 4), color = Muted, fontSize = 10.sp, lineHeight = 14.sp)
            }
            Spacer(Modifier.width(6.dp))
        }
        Box(Modifier.weight(1f)) {
            Canvas(Modifier.fillMaxWidth().height(194.dp).padding(vertical = 7.dp)) {
                repeat(5) {
                    val y = size.height * it / 4f
                    drawLine(gridColor, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                }
            }
            Row {
                periods.forEachIndexed { i, period ->
                    val label = when (mode) {
                        0 -> period.first.fmt("dd")
                        1 -> period.first.fmt("dd.MM")
                        3 -> period.first.fmt("yyyy")
                        else -> period.first.fmt("LLL").trimEnd('.')
                    }
                    val target = period.chartGoal(average)
                    val amount = if (average) period.average else period.total
                    val future = period.first > today
                    val date = if (mode == 0) period.first.fmt()
                        else stringResource(R.string.journal_range, period.first.fmt(), period.last.fmt())
                    val description = when {
                        future -> stringResource(R.string.journal_future, date)
                        target == null -> stringResource(R.string.journal_chart_no_data, date)
                        else -> stringResource(
                            if (average) R.string.journal_chart_average else R.string.journal_chart_description,
                            date, amount.lengthText(), target.lengthText()) +
                            period.days.singleOrNull()?.rating?.let { ", " + stringResource(it.label) }.orEmpty()
                    }
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                        .background(if (selected == i) Mist else Color.Transparent)
                        .semantics {
                            contentDescription = description
                            this.selected = selected == i
                        }.clickable(enabled = !future) { choose(i) },
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Canvas(Modifier.fillMaxWidth().height(194.dp).padding(vertical = 7.dp)) {
                            if (target == null || ceiling == null) return@Canvas
                            val scale = ceiling * HOUR.toFloat()
                            val divisor = if (average) period.count else 1
                            val width = size.width * .60f
                            val x = (size.width - width) / 2
                            var y = size.height
                            for (day in period.days) {
                                val color = Color(palette[day.rating ?: continue])
                                val values = if (mode == 0) day.sleeps.map { it.duration } else listOf(day.total)
                                values.filter { it > 0 }.forEach { duration ->
                                    val h = size.height * duration / divisor / scale
                                    y -= h
                                    drawRect(color, Offset(x, y), Size(width, h))
                                    if (h > 4.dp.toPx()) drawLine(dividerColor, Offset(x, y), Offset(x + width, y), .8.dp.toPx())
                                }
                            }
                            if (period.total == 0L && period.count > 0)
                                drawRect(belowColor, Offset(x, size.height - 3.dp.toPx()), Size(width, 3.dp.toPx()))
                            val targetY = size.height * (1 - target / scale)
                            drawLine(targetColor, Offset(0f, targetY), Offset(size.width, targetY), 2.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
                        }
                        val color = when {
                            future -> Muted.copy(alpha = .55f)
                            i == selected || period.first == today -> Violet
                            else -> Muted
                        }
                        if (mode == 0) Text(Week[period.first.dayOfWeek.value - 1], fontSize = 11.sp, color = color)
                        Text(label, fontSize = 11.sp, color = color,
                            fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
            }
            if (ceiling == null) Box(Modifier.fillMaxWidth().height(194.dp), contentAlignment = Alignment.Center) {
                Hint(stringResource(R.string.journal_empty_period), Modifier.background(PanelColor).padding(8.dp))
            }
        }
    }
}
