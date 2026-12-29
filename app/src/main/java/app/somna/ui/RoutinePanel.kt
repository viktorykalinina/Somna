package app.somna.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.somna.R
import app.somna.data.*
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

@Composable
private fun RoutineHelp() {
    var show by remember { mutableStateOf(false) }
    val title = stringResource(R.string.routine_info)
    IconButton({ show = true }, Modifier.size(40.dp)) { Icon(Icons.Rounded.Info, title, tint = Violet) }
    if (show) AlertDialog(onDismissRequest = { show = false },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                for (id in listOf(R.string.routine_help_sri, R.string.routine_help_days, R.string.routine_help_bands,
                    R.string.routine_help_main, R.string.routine_help_quality)) Text(stringResource(id))
            }
        }, confirmButton = { TextButton({ show = false }) { Text(stringResource(R.string.journal_close)) } })
}

@Composable
private fun PairValues(left: Int, a: String, right: Int, b: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((label, value) in listOf(left to a, right to b)) {
            Column(Modifier.weight(1f)) {
                Hint(stringResource(label))
                Text(value, color = Violet, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
internal fun ContinuityPanel(row: SleepDay, journal: Journal) {
    val zone = journal.localZone(row.daily.day)
    val first = row.main.firstOrNull() ?: return
    val last = row.main.last()
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Section(stringResource(R.string.routine_continuity), Modifier.weight(1f))
            RoutineHelp()
        }
        PairValues(R.string.routine_onset, first.start.clock(journal.onsetZone(first)), R.string.routine_wake, last.end.clock(journal.wakeZone(last)))
        PairValues(R.string.routine_main, row.mainTotal.lengthText(), R.string.routine_other, row.napTotal.lengthText())
        HorizontalDivider(color = Soft)
        Row {
            Text(stringResource(R.string.routine_wakes, row.awakenings.size), Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            Text(row.awake.lengthText(), fontWeight = FontWeight.Bold)
        }
        for (gap in row.awakenings.take(3)) {
            Row {
                Hint(periodLabel(gap.start, gap.end, null, zone), Modifier.weight(1f))
                Hint(gap.duration.lengthText())
            }
        }
        if (row.awakenings.size > 3) {
            var more by remember(row) { mutableStateOf(false) }
            TextButton({ more = !more }) {
                Text(stringResource(if (more) R.string.journal_close else R.string.stages_details))
            }
            if (more) for (gap in row.awakenings.drop(3)) {
                Hint(periodLabel(gap.start, gap.end, null, zone) + " · " + gap.duration.lengthText())
            }
        }
        row.continuity?.let { continuity ->
            Hint(stringResource(R.string.routine_long_wakes, row.longWakes))
            when (continuity) {
                Continuity.STEADY -> Hint(stringResource(R.string.routine_steady), color = Green)
                Continuity.MIXED -> Hint(stringResource(R.string.routine_mixed))
                Continuity.FRAGMENTED -> Hint(stringResource(R.string.routine_fragmented), color = Red)
            }
        }
    }
}

@Composable
internal fun RoutinePanel(journal: Journal, end: LocalDate, latest: LocalDate, pick: (LocalDate) -> Unit,
                          open: (LocalDate) -> Unit) {
    val r = remember(journal, end) { journal.sleepRoutine(end) }
    val start = r.rows.first().daily.day
    val text = when (r.band) {
        RoutineBand.HIGH -> R.string.routine_high
        RoutineBand.MIDDLE -> R.string.routine_medium
        RoutineBand.LOW -> R.string.routine_low
        null -> if (r.pairs == 6) R.string.routine_child else R.string.routine_partial
    }
    val tint = when (r.band) {
        RoutineBand.HIGH -> Green
        RoutineBand.MIDDLE -> Color(SleepColors.text(Dark)[SleepRating.NEAR_LOW])
        RoutineBand.LOW -> Red
        null -> Violet
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = Pad, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ pick(end.minusWeeks(1)) }) { Icon(Icons.Rounded.ChevronLeft, stringResource(R.string.journal_earlier)) }
                    Text(stringResource(R.string.journal_range, start.fmt(if (start.year == end.year) "d MMM" else "d MMM yyyy"),
                        end.fmt("d MMM yyyy")), Modifier.weight(1f), textAlign = TextAlign.Center,
                        fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    IconButton({ pick(minOf(latest, end.plusWeeks(1))) }, enabled = end < latest) {
                        Icon(Icons.Rounded.ChevronRight, stringResource(R.string.journal_later))
                    }
                }
                HorizontalDivider(color = Soft)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Section(stringResource(R.string.routine_title), Modifier.weight(1f))
                    RoutineHelp()
                }
                if (r.score == null) Hint(stringResource(R.string.routine_missing))
                else {
                    val locale = Locale.forLanguageTag(stringResource(R.string.format_language))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(String.format(locale, "%.1f", r.score), fontSize = 35.sp, lineHeight = 41.sp,
                                fontWeight = FontWeight.Bold, color = tint)
                            Hint("SRI")
                        }
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(text), color = tint, fontWeight = FontWeight.Bold)
                            Hint(stringResource(R.string.routine_pairs, r.pairs))
                        }
                    }
                    if (r.band != null) Hint(stringResource(R.string.routine_reference))
                }
                if (r.clockChange) Hint(stringResource(R.string.routine_dst))
                if (r.noSleep > 0) Hint(stringResource(R.string.routine_warning))
                if (r.recorded > 0) Hint(stringResource(R.string.routine_range, r.inRange, r.recorded), color = Violet)
            }
        }
        item { RoutineChart(r, journal, open) }
        item {
            Panel {
                Section(stringResource(R.string.routine_debt))
                if (r.recorded > 0) {
                    Text(r.shortfall.lengthText(), color = Violet, fontWeight = FontWeight.Bold, fontSize = 26.sp)
                    Hint(stringResource(R.string.journal_days_count, r.recorded, 7))
                    Hint(stringResource(R.string.routine_goal))
                } else Hint(stringResource(R.string.journal_no_data))
            }
        }
        item {
            Panel {
                Section(stringResource(R.string.routine_schedule))
                PairValues(R.string.routine_onset, r.onsetShift?.lengthText() ?: stringResource(R.string.routine_no_pair),
                    R.string.routine_wake, r.wakeShift?.lengthText() ?: stringResource(R.string.routine_no_pair))
                Hint(stringResource(R.string.routine_shifts))
            }
        }
    }
}

@Composable
private fun RoutineChart(r: SleepRoutine, journal: Journal, open: (LocalDate) -> Unit) {
    val primary = Violet
    val other = if (Dark) Color(0xFFFFCD77) else Color(0xFFBE7309)
    val track = Mist
    val grid = PanelColor
    Panel {
        Section(stringResource(R.string.routine_graph))
        Row(Modifier.fillMaxWidth().padding(start = 56.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            for (time in listOf("20", "02", "08", "14", "20")) Text(time, fontSize = 12.sp, color = Muted)
        }
        for (row in r.rows) {
            val daily = row.daily
            val date = daily.day
            val label = stringResource(R.string.routine_row, date.fmt(), row.mainTotal.lengthText(), row.napTotal.lengthText())
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { open(date) }.heightIn(min = 32.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(date.fmt("EEE d"), Modifier.width(56.dp), fontSize = 13.sp, color = Muted)
                if (daily.total == 0L) {
                    Hint(stringResource(if (daily.recorded) R.string.journal_no_sleep else R.string.journal_no_data))
                } else Canvas(Modifier.weight(1f).height(20.dp).semantics { contentDescription = label }) {
                    val round = CornerRadius(4.dp.toPx())
                    drawRoundRect(track, cornerRadius = round)
                    for (n in 1..3) {
                        val x = size.width * n / 4f
                        drawLine(grid, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                    }
                    fun bar(a: Float, b: Float, color: Color) {
                        val w = minOf(size.width, maxOf(2.dp.toPx(), (b - a) * size.width))
                        drawRoundRect(color, Offset(minOf(a * size.width, size.width - w), 0f), Size(w, size.height), round)
                    }
                    for (sleep in daily.sleeps) {
                        val color = if (sleep in row.main) primary else other
                        for (part in sleep.clockBars(journal.wakeZone(sleep))) {
                            bar(part.start / (24f * HOUR), part.end / (24f * HOUR), color)
                        }
                    }
                }
            }
        }
        for ((id, tint, total) in listOf(Triple(R.string.routine_main, primary, r.mainTotal),
            Triple(R.string.routine_other, other, r.napTotal))) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).background(tint, CircleShape))
                Spacer(Modifier.width(8.dp))
                Hint(stringResource(id), Modifier.weight(1f))
                Text(if (r.recorded > 0) total.lengthText() else stringResource(R.string.journal_no_data),
                    fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
