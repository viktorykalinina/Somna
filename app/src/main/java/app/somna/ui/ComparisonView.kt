package app.somna.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.somna.R
import app.somna.data.Journal
import app.somna.progressfile.ProgressFiles
import app.somna.security.privatePreferences
import app.somna.sharing.*
import java.time.LocalDate

@Composable
internal fun Comparison(journal: Journal, mode: Int, day: LocalDate, today: LocalDate, pick: (LocalDate) -> Unit) {
    val context = LocalContext.current
    val cloud by SharingSync.state.collectAsState()
    val files by ProgressFiles.state.collectAsState()
    val available = if (cloud.connected) cloud.people else files.people
    val people = remember(available) { available.filter { it.id != SELF && it.id.isNotBlank() }.distinctBy { it.id } }
    val prefs = remember(context) { privatePreferences(context, "somna.comparison") }
    val key = peerPreferenceKey(cloud.ownerId)
    var peerId by remember(key) { mutableStateOf(prefs.getString(key, null)) }
    var access by rememberSaveable { mutableStateOf(false) }
    var choosing by remember(key) { mutableStateOf(false) }
    var average by rememberSaveable { mutableStateOf(false) }
    val period = remember(journal, mode, day, today) { journal.calendarPeriod(mode, day, today) }
    val dates = remember(period) { period.days.map { it.day } }
    val start = dates.first()
    val end = dates.last()
    val own = remember(period) { period.days.filter { it.recorded }.associate { it.day.toString() to it.total } }
    val selfLabel = stringResource(R.string.exchange_self)
    val rows = compareSleep(dates, own, people, peerId, selfLabel)
    val avgMode = average && mode != 0
    val max = rows.maxOf { it.result.value(avgMode) }.coerceAtLeast(1L)
    fun navigate(step: Long) {
        pick(day.shiftPeriod(mode, step, today))
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = Pad, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Column(Modifier.fillMaxWidth().clip(Shape).background(PanelColor).padding(10.dp, 4.dp, 10.dp, 10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ navigate(-1) }) { Icon(Icons.Rounded.ChevronLeft, stringResource(R.string.journal_earlier)) }
                    val datesText = when (mode) {
                        0 -> day.fmt("d MMMM yyyy")
                        1 -> stringResource(R.string.journal_range, start.fmt("d MMM"), end.fmt("d MMM yyyy"))
                        3 -> day.fmt("yyyy")
                        else -> day.fmt("LLLL yyyy").replaceFirstChar { it.uppercase() }
                    }
                    Text(datesText, Modifier.weight(1f).clickable(onClick = rememberDatePicker(day, today, pick = pick))
                        .padding(vertical = 10.dp), fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center, fontSize = 15.sp)
                    IconButton({ navigate(1) }, enabled = end < today) { Icon(Icons.Rounded.ChevronRight, stringResource(R.string.journal_later)) }
                }
                if (mode == 0) WeekStrip(journal, day, today, pick, showMarks = false)
                else Switcher(listOf(stringResource(R.string.journal_total), stringResource(R.string.journal_average)), if (average) 1 else 0) { average = it == 1 }
            }
        }
        item {
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Section(stringResource(R.string.journal_compare_with), Modifier.weight(1f))
                    TextButton({ choosing = true }, enabled = people.isNotEmpty() || peerId != null) {
                        Text(stringResource(R.string.journal_choose_peer))
                    }
                }
                if (peerId != null && rows.size == 1) Hint(stringResource(R.string.journal_peer_unavailable))
                if (people.isEmpty()) Hint(stringResource(R.string.journal_invite_hint))
                TextButton({ access = true }) {
                    Icon(Icons.Rounded.PersonAdd, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.journal_access))
                }
                if (cloud.connected && (cloud.busy || cloud.people.isEmpty())) Hint(cloud.message.resolve(context))
            }
        }
        item {
            Panel {
                Section(if (avgMode) stringResource(R.string.journal_daily_average) else stringResource(R.string.journal_total))
                rows.forEachIndexed { i, row ->
                    val result = row.result
                    val value = result.value(avgMode)
                    val color = if (row.id == SELF) Violet else Green
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(row.label, Modifier.weight(1f).padding(end = 10.dp), fontWeight = FontWeight.Medium)
                            Text(if (result.days == 0) stringResource(R.string.journal_no_data) else value.lengthText(), color =
                                if (result.days == 0) Muted else color, fontWeight = FontWeight.Bold)
                        }
                        Box(Modifier.fillMaxWidth().height(12.dp).clip(CircleShape).background(Soft)) {
                            if (value > 0) Box(Modifier.fillMaxWidth(value.toFloat() / max).fillMaxHeight()
                                .clip(CircleShape).background(color))
                        }
                        if (mode > 0) Hint(when {
                            result.days == 0 -> stringResource(R.string.journal_days_count, result.days, dates.size)
                            avgMode -> stringResource(R.string.journal_count_total, result.days, dates.size, result.total.lengthText())
                            else -> stringResource(R.string.journal_count_average, result.days, dates.size, result.average.lengthText())
                        })
                    }
                    if (i != rows.lastIndex) HorizontalDivider(color = Soft)
                }
                if (mode > 0) Hint(stringResource(R.string.journal_average_explainer))
            }
        }
    }
    if (access) SharingDialog { access = false }
    if (choosing) {
        fun choose(id: String?) {
            if (prefs.edit().putString(key, id).commit()) {
                peerId = id
                choosing = false
            } else context.tell(context.getString(R.string.protected_save_failed))
        }
        AlertDialog(onDismissRequest = { choosing = false },
            title = { Text(stringResource(R.string.journal_compare_with)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                    PeerOption(stringResource(R.string.journal_only_self), peerId == null) { choose(null) }
                    people.forEach { person ->
                        PeerOption(person.email, peerId == person.id) { choose(person.id) }
                    }
                }
            },
            confirmButton = { TextButton({ choosing = false }) { Text(stringResource(R.string.journal_cancel)) } })
    }
}

@Composable
private fun PeerOption(label: String, checked: Boolean, select: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(ButtonShape).selectable(checked, role = Role.RadioButton, onClick = select),
        verticalAlignment = Alignment.CenterVertically) {
        RadioButton(checked, null, Modifier.size(48.dp))
        Text(label, Modifier.weight(1f))
    }
}
