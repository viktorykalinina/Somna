package app.somna.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.somna.R
import app.somna.data.Journal
import app.somna.watch.Segment
import app.somna.watch.Signal
import app.somna.watch.SleepTimeline
import app.somna.watch.WatchSession
import app.somna.watch.sleepTimelines
import java.time.LocalDate
import java.time.ZoneId

private data class Key(@param:StringRes val title: Int, val color: Color)

@Composable
private fun signalKeys(): Map<Signal, Key> {
    val dark = Dark
    return mapOf(
        Signal.AWAKE to Key(R.string.stages_awake, if (dark) Color(0xFFFFBC77) else Color(0xFFD47231)),
        Signal.REM to Key(R.string.stages_rem, Green),
        Signal.LIGHT to Key(R.string.stages_light, if (dark) Color(0xFF70C6F5) else Color(0xFF308AD0)),
        Signal.DEEP to Key(R.string.stages_deep, Violet),
        Signal.UNSPECIFIED to Key(R.string.stages_unspecified, if (dark) Color(0xFFEF9FCA) else Color(0xFFAF5795)),
        Signal.NO_STAGE to Key(R.string.stages_unknown, Muted),
        Signal.ON to Key(R.string.journal_screen_on, if (dark) Color(0xFFFFCE72) else Color(0xFFC2770E)),
        Signal.OFF to Key(R.string.journal_screen_off, Violet),
        Signal.NO_SCREEN to Key(R.string.stages_no_screen, Soft),
    )
}

@Composable
internal fun SleepStagesPanel(journal: Journal, day: LocalDate, sessions: List<WatchSession>) {
    val timelines = remember(journal, day, sessions) { sleepTimelines(journal, day, sessions) }
    if (timelines.isEmpty()) return
    val stages = timelines.flatMap { it.stages }.takeIf { data -> data.any { it.type != Signal.NO_STAGE } }.orEmpty()
    val screen = timelines.flatMap { it.screen }.takeIf { data -> data.any { it.type != Signal.NO_SCREEN } }.orEmpty()
    val keys = signalKeys()
    var details by remember(day, timelines) { mutableStateOf(false) }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Section(stringResource(R.string.stages_title), Modifier.weight(1f))
            if (stages.isNotEmpty() || screen.isNotEmpty()) {
                TextButton({ details = true }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Icon(Icons.Rounded.Schedule, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.stages_details))
                }
            }
        }
        Hint(stringResource(if (stages.isEmpty()) R.string.stages_unavailable else R.string.stages_watch))
        if (stages.isNotEmpty()) {
            SignalChart(timelines, keys, day, journal.localZone(day), stages)
        }
        if (screen.isNotEmpty()) {
            if (stages.isNotEmpty()) HorizontalDivider(color = Soft)
            Text(stringResource(R.string.stages_screen), fontWeight = FontWeight.SemiBold)
            SignalChart(timelines, keys, day, journal.localZone(day), screen, phone = true)
            if (stages.isNotEmpty()) Hint(stringResource(R.string.stages_screen_hint))
        }
    }
    if (details) AlertDialog(
        onDismissRequest = { details = false },
        title = { Text(stringResource(R.string.stages_details)) },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                for (data in listOf(stages, screen)) {
                    if (data.isEmpty()) continue
                    item {
                        Text(stringResource(if (data === stages) R.string.stages_title else R.string.stages_screen),
                            fontWeight = FontWeight.Bold)
                    }
                    items(data) { part ->
                        Column(Modifier.semantics(mergeDescendants = true) {}) {
                            Hint(periodLabel(part.start, part.end, day, journal.localZone(day)))
                            SignalLabel(keys.getValue(part.type), part.end - part.start)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton({ details = false }) { Text(stringResource(R.string.health_close)) } },
    )
}

@Composable
private fun SignalLabel(key: Key, duration: Long) {
    Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).background(key.color, CircleShape))
        Spacer(Modifier.width(8.dp))
        Hint(stringResource(key.title), Modifier.weight(1f), color = Ink)
        Spacer(Modifier.width(6.dp))
        Text(duration.lengthText(), fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SignalChart(
    timelines: List<SleepTimeline>, keys: Map<Signal, Key>, day: LocalDate, zone: ZoneId,
    data: List<Segment>, phone: Boolean = false,
) {
    val totals = data.groupingBy { it.type }.fold(0L) { total, part -> total + part.end - part.start }
    val types = keys.keys.filter { it in totals }
    val rows = if (phone) 1 else types.size
    val track = Soft.copy(alpha = 0.4f)
    for (timeline in timelines) {
        val parts = if (phone) timeline.screen else timeline.stages
        Canvas(Modifier.fillMaxWidth().height(18.dp * rows)) {
            val step = size.height / rows
            val bar = step * 0.68f
            fun x(time: Long) = size.width * (time - timeline.start) / (timeline.end - timeline.start)
            fun y(type: Signal) = step * (if (phone) 0 else types.indexOf(type)) + step / 2
            repeat(rows) { row ->
                drawLine(track, Offset(0f, step * (row + 0.5f)), Offset(size.width, step * (row + 0.5f)), bar)
            }
            var previous: Segment? = null
            for (part in parts) {
                val left = x(part.start)
                val color = keys.getValue(part.type).color
                val center = y(part.type)
                val width = (x(part.end) - left).coerceAtLeast(1f)
                if (!phone && previous != null) {
                    drawLine(color.copy(alpha = 0.55f), Offset(left, y(previous.type)), Offset(left, center), 1.5.dp.toPx())
                }
                drawRoundRect(color, Offset(left, center - bar / 2), Size(width, bar),
                    CornerRadius(minOf(width / 2, 3.dp.toPx())))
                previous = part
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Hint(timeline.start.timeLabel(day, zone))
            Hint(timeline.end.timeLabel(day, zone))
        }
    }
    types.forEach { SignalLabel(keys.getValue(it), totals.getValue(it)) }
}
