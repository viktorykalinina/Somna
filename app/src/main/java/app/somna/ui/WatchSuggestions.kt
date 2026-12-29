package app.somna.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.somna.R
import app.somna.data.Group
import app.somna.data.Journal
import app.somna.data.Part
import app.somna.watch.WatchMatch
import app.somna.watch.WatchSpan
import app.somna.watch.WatchSession
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import app.somna.watch.WatchSteps
import java.time.LocalDate
import java.time.ZoneId

internal fun Journal.watchDate(record: WatchSession): LocalDate = record.wakeDate(this)

// Only intervals explicitly accepted as diary entries are saved. Sleep stages
// already mark sleep onset, so there is no second default latency.
internal fun WatchSession.asSleep(): Group = Group(
    "watch-$id", null, asleep.mapIndexed { index, span ->
        // A single flight must not produce a time-zone jump in each stage.
        val endOffset = if (index == asleep.lastIndex) wakeOffset else onsetOffset
        Part(span.start, span.end, delay = 0, selected = true,
            startZone = onsetOffset?.id, endZone = endOffset?.id)
    }, false
)

internal fun WatchSession.intersects(group: Group): Boolean = group.parts.any { part ->
    part.selected && asleep.any { span -> part.start < span.end && part.end > span.start }
}

internal fun WatchSteps.overlaps(part: Part): Boolean =
    count > 0 && start < part.end && end > part.start

@Composable
internal fun WatchSuggestion(
    proposal: WatchSession, day: LocalDate, zone: ZoneId, match: WatchMatch,
    accept: (List<WatchSpan>) -> Unit,
) {
    var review by remember(proposal, match) { mutableStateOf(false) }
    var kept by remember(proposal, match, review) { mutableStateOf(match.keptByDefault) }
    val chosen = remember(match, kept) { match.keeping(kept) }
    val duration = chosen.sumOf { it.end - it.start }
    val hasWakes = match.possibleWakes.isNotEmpty()
    val onsetZone = proposal.onsetOffset ?: zone
    val wakeZone = proposal.wakeOffset ?: zone
    val overlaps = match.available != proposal.asleep
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Token(Icons.Rounded.Watch)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(proposal.label?.resolve(LocalContext.current) ?: proposal.source, fontWeight = FontWeight.SemiBold)
                Hint(periodLabel(proposal.start, proposal.end, day, onsetZone, wakeZone))
            }
        }
        if (match.available.isEmpty()) {
            Hint(stringResource(R.string.health_overlap_short))
        } else {
            Hint(stringResource(R.string.health_suggestion_summary, duration.lengthText(), chosen.size), color = Violet)
            if (match.screenOn > 0) Hint(stringResource(R.string.watch_screen_lit, match.screenOn.lengthText()))
            if (hasWakes) Hint(stringResource(R.string.watch_possible_wake), color = Violet)
            if (overlaps) Hint(stringResource(R.string.health_overlap))
            OutlinedButton({ review = true }, shape = ButtonShape) { Text(stringResource(R.string.health_review)) }
        }
    }
    if (review) AlertDialog(onDismissRequest = { review = false },
        title = { Text(stringResource(R.string.health_suggestion_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                if (match.screenOn > 0) Hint(stringResource(R.string.watch_background))
                if (hasWakes) {
                    Text(stringResource(R.string.watch_possible_wake), color = Violet, fontWeight = FontWeight.SemiBold)
                    Hint(stringResource(R.string.watch_navigation))
                    match.possibleWakes.forEach { span ->
                        val exclude = span !in kept
                        Row(Modifier.fillMaxWidth().toggleable(exclude, role = Role.Checkbox) {
                            kept = if (it) kept - span else kept + span
                        }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(exclude, null, Modifier.size(48.dp))
                            Column {
                                Text(periodLabel(span.start, span.end, day, onsetZone))
                                Hint(stringResource(R.string.watch_exclude_wake))
                            }
                        }
                    }
                    HorizontalDivider(color = Soft)
                }
                Text(stringResource(R.string.health_suggestion_summary, duration.lengthText(), chosen.size),
                    fontWeight = FontWeight.SemiBold, color = Violet)
                chosen.forEachIndexed { index, span ->
                    val finish = if (index == chosen.lastIndex) wakeZone else onsetZone
                    Text(periodLabel(span.start, span.end, day, onsetZone, finish))
                }
                if (overlaps) Hint(stringResource(R.string.health_overlap))
                Hint(stringResource(R.string.health_sleep_onset))
                Hint(stringResource(R.string.watch_finish_hint))
                Hint(stringResource(R.string.health_suggestion_save))
            }
        },
        confirmButton = { TextButton({ review = false; accept(chosen) }, enabled = chosen.isNotEmpty()) {
            Text(stringResource(R.string.watch_confirm_draft))
        } },
        dismissButton = { TextButton({ review = false }) { Text(stringResource(R.string.health_close)) } })
}

@Composable
internal fun MovementHint(steps: List<WatchSteps>, part: Part, zone: ZoneId) {
    val matches = steps.filter { it.overlaps(part) }
    if (matches.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }
    TextButton({ expanded = !expanded }) {
        Icon(Icons.AutoMirrored.Rounded.DirectionsWalk, null, Modifier.size(19.dp))
        Spacer(Modifier.width(6.dp))
        Text(if (expanded) stringResource(R.string.health_hide_activity) else stringResource(R.string.health_show_activity))
    }
    if (expanded) {
        Hint(stringResource(R.string.health_activity_hint))
        matches.forEach {
            Hint(stringResource(R.string.health_step_count, it.start.clock(zone), it.end.clock(zone), it.count))
        }
    }
}
