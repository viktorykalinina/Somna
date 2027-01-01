package app.somna.ui

import android.app.TimePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.somna.R
import androidx.lifecycle.ViewModel
import app.somna.data.*
import app.somna.tracking.ScreenTracker
import app.somna.watch.WatchSession
import app.somna.watch.WatchSync
import app.somna.watch.matchPhone
import java.time.*
import java.util.UUID
import kotlinx.coroutines.launch

internal fun List<WatchSession>.sleepWindows(): List<Range> =
    filter { it.asleep.isNotEmpty() }.map { Range(it.start, it.end) }

class Session(val day: LocalDate, val original: List<Group>, val default: Int, val journal: Journal,
              automatic: Set<String> = emptySet()) {
    var autoIds by mutableStateOf(automatic)
        private set
    private val initial = original.map { group ->
        if (group.id in automatic) group.copy(parts = group.parts.map { it.copy(selected = true) }) else group
    }
    var groups by mutableStateOf(initial)
    internal val edit = mutableStateOf<Edit?>(null)
    val changed get() = groups != original
    val hasEdits get() = changed && groups != initial

    fun clearAutomatic(ids: Set<String> = autoIds) {
        val removed = autoIds.intersect(ids)
        if (removed.isEmpty()) return
        autoIds = autoIds - removed
        groups = groups.map { group ->
            if (group.id in removed) group.copy(parts = group.parts.map { it.copy(selected = false) }) else group
        }
    }

    // The watch may finish loading after the editor opens. Never overwrite a
    // manual edit or reapply a suggestion the user has already unchecked.
    fun reconcileWatch(watch: List<WatchSession>) {
        if (autoIds.isNotEmpty() && watch.isNotEmpty()) {
            clearAutomatic(autoIds - journal.sleepDraft(day, watch.sleepWindows()).autoIds)
            protectPreviousZero()
        }
    }

    // If the only morning continuation was removed, Journal.date will move
    // the evening back to yesterday. Only an explicit selection may replace
    // yesterday's confirmed zero. A manually edited evening is no longer auto.
    private fun protectPreviousZero() {
        val yesterday = day.minusDays(1)
        if (autoIds.isEmpty() || journal.diary.noSleep[yesterday.toString()]?.checked != true) return
        val zone = journal.zone
        val morningOffsets = groups.flatMap { it.parts }.mapNotNull { p ->
            val wake = p.endZone.orZone(zone)
            val start = p.start.local(p.startZone.orZone(zone))
            if (p.selected && p.end.day(wake) == day &&
                (start.toLocalDate() < day || start.toLocalDate() == day && start.hour < 8)
            ) day.atStartOfDay(wake).offset else null
        }
        clearAutomatic(groups.filter { group ->
            val p = group.parts.first()
            val wake = p.endZone.orZone(zone)
            group.id in autoIds && p.end.day(wake) == yesterday && day.atStartOfDay(wake).offset !in morningOffsets
        }.mapTo(mutableSetOf()) { it.id })
    }

    fun zeroLatency(id: String, index: Int) {
        val part = groups.first { it.id == id }.parts[index]
        if (part.selected && part.delay != 0) replace(id, index, listOf(part.copy(delay = 0)))
    }

    fun replace(id: String, index: Int, replacement: List<Part>) {
        autoIds = autoIds - id
        groups = groups.map {
            if (it.id == id) it.copy(parts = it.parts.take(index) + replacement + it.parts.drop(index + 1))
            else it
        }
        protectPreviousZero()
    }
}

class EditState : ViewModel() {
    var session by mutableStateOf<Session?>(null)
    fun begin(journal: Journal, day: LocalDate) {
        val draft = journal.sleepDraft(day, WatchSync.state.value.sessions.sleepWindows())
        session = Session(day, draft.original, journal.diary.latency.minutes, journal, draft.autoIds)
    }
}

internal data class Edit(val id: String?, val index: Int, val part: Part, val split: Boolean = false)
private data class Choice(val group: Group, val index: Int, val part: Part)

@Composable
fun Editor(model: EditState, session: Session, today: LocalDate, zone: ZoneId, now: Long,
           openToday: () -> Unit, finished: (LocalDate, Boolean) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var archive by rememberSaveable { mutableStateOf(false) }
    var active by rememberSaveable { mutableStateOf(false) }
    var confirmExit by remember { mutableStateOf(false) }
    var switchToToday by remember { mutableStateOf(false) }
    var confirmSave by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var edit by session.edit
    val list = rememberLazyListState()
    val day = session.day
    val watch by WatchSync.state.collectAsState()
    LaunchedEffect(session, watch.sessions) { session.reconcileWatch(watch.sessions) }
    val cutoff = remember(now, session.groups, watch.sessions) { System.currentTimeMillis() }
    val suggestions = remember(watch.sessions, session.groups, active, archive, cutoff) {
        if (active || archive) emptyList() else watch.sessions.filter { record ->
            val id = "watch-" + record.id
            record.end <= cutoff && record.asleep.isNotEmpty() && session.journal.watchDate(record) == day &&
                id !in session.journal.diary.reviews && session.groups.none { it.id == id }
        }
    }
    // The clock can move backwards while an editor is still open.
    val completed = session.groups.filter { it.parts.last().end <= cutoff }
    val clockChanged = completed.size != session.groups.size
    val all = completed.flatMap { group -> group.parts.mapIndexed { i, part -> Choice(group, i, part) } }
    val chosen = all.filter { it.part.selected }
    val coverage = remember(completed) {
        SleepCoverage(chosen.map { Range(it.part.sleepStart, it.part.end) })
    }
    val originals = remember(session) { session.original.associateBy { it.id } }
    val options = all.filter { (g, i, _) -> g.visible(i, originals[g.id], active, archive) }
    val archiveCount = session.groups.count { !it.reviewed && it.source?.suggested == true && !it.selected }
    // A watch refresh and the screen importer can finish in either order.
    // Update the evidence while preserving the original groups for conflict detection.
    val currentDiary by SleepStore.state.collectAsState()
    val spans = currentDiary?.spans ?: session.journal.diary.spans
    val latest = remember(session, watch.checkedAt, spans) { ScreenTracker.currentStart(context)?.takeIf {
        ScreenTracker.isInteractive(context) == true && it < System.currentTimeMillis()
    } }
    // Also protect a saved period which ends on another day. The draft takes
    // precedence over saved groups in this editor, including deselections.
    val elsewhere = remember(session) {
        session.journal.diary.reviews.filterKeys { it !in originals }
            .map { (id, entry) -> Group(id, null, entry.parts, true) }
    }
    val screen = remember(spans, latest, watch.checkedAt) {
        if (latest == null) spans else spans + ScreenSpan(latest, System.currentTimeMillis(), true)
    }
    fun close() {
        if (switchToToday) openToday() else model.session = null
    }
    fun leave(toToday: Boolean = false) {
        if (saving) return
        switchToToday = toToday
        if (session.hasEdits) confirmExit = true else close()
    }
    fun save() {
        if (saving) return
        saving = true
        confirmSave = false
        val draft = session.groups
        val autoIds = session.autoIds
        scope.launch {
            try {
                val wakeDay = SleepStore.save(context, session.original, draft) { latest ->
                    session.journal.validateAutoSleep(day, autoIds, latest, WatchSync.state.value.sessions.sleepWindows())
                }
                model.session = null
                val last = chosen.lastOrNull { it.group.source == null && !it.group.reviewed }
                finished(wakeDay ?: last?.part?.let { it.end.day(it.endZone.orZone(zone)) } ?: day, wakeDay != null)
            } catch (_: EditingConflict) {
                context.tell(context.getString(if (autoIds.isEmpty()) R.string.journal_edit_conflict else R.string.auto_sleep_conflict))
            } catch (_: Exception) {
                context.tell(context.getString(R.string.journal_save_failed))
            } finally { saving = false }
        }
    }
    BackHandler { leave() }
    Scaffold(topBar = {
        Column(Modifier.statusBarsPadding().padding(horizontal = 12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton({ leave() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.journal_back)) }
                if (day != today) TextButton({ leave(toToday = true) }, enabled = !saving) {
                    Text(stringResource(R.string.journal_today))
                }
                Spacer(Modifier.weight(1f))
                TextButton({
                    archive = !archive
                    active = false
                    scope.launch { list.scrollToItem(0) }
                }) {
                    Icon(if (archive) Icons.Rounded.Inbox else Icons.Rounded.Inventory2, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(7.dp))
                    Text(if (archive) stringResource(R.string.journal_hide_archive) else stringResource(R.string.journal_view_archive))
                }
            }
            Column(Modifier.padding(horizontal = 8.dp)) {
                Section(stringResource(if (archive) R.string.journal_all_periods else R.string.journal_sleep_on,
                    day.historyLabel(today)))
                Spacer(Modifier.height(10.dp))
                if (!archive) Switcher(listOf(stringResource(R.string.journal_periods), stringResource(R.string.journal_screen_on)), if (active) 1 else 0) {
                    active = it == 1
                    scope.launch { list.scrollToItem(0) }
                }
            }
        }
    }, bottomBar = {
        Column(Modifier.fillMaxWidth().background(PanelColor).navigationBarsPadding().padding(16.dp, 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Hint(stringResource(R.string.journal_selected_periods, chosen.size), Modifier.weight(1f))
                val rating = session.journal.guide.rate(coverage.total)
                Text(coverage.total.lengthText(), fontWeight = FontWeight.Bold, fontSize = 19.sp,
                    color = if (chosen.isEmpty()) Ink else Color(SleepColors.text(Dark)[rating]))
            }
            if (coverage.overlaps) Hint(stringResource(R.string.journal_overlap_counted), color = Violet)
            if (clockChanged) Hint(stringResource(R.string.journal_clock_changed), color = Red)
            Action(stringResource(R.string.journal_save), Icons.Rounded.Check, !saving && !clockChanged && (session.changed || archiveCount > 0)) {
                if (archiveCount > 0) confirmSave = true else save()
            }
        }
    }) { pads ->
        LazyColumn(Modifier.padding(pads).fillMaxSize(), state = list,
            contentPadding = Pad, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!active && !archive && session.autoIds.isNotEmpty()) item(key = "auto-sleep") {
                Panel {
                    Text(stringResource(R.string.auto_sleep_preview, session.autoIds.size),
                        fontWeight = FontWeight.SemiBold, color = Violet)
                    Hint(stringResource(R.string.auto_sleep_details))
                    TextButton({ session.clearAutomatic() }, enabled = !saving, contentPadding = PaddingValues(0.dp)) {
                        Text(stringResource(R.string.auto_sleep_clear))
                    }
                }
            }
            item {
                Hint(when {
                    archive -> stringResource(R.string.journal_archive_info)
                    active -> stringResource(R.string.journal_screen_on_info)
                    else -> stringResource(R.string.journal_sleep_info)
                })
                OutlinedButton({
                    val local = session.journal.localZone(day)
                    val end = minOf(System.currentTimeMillis() / MINUTE * MINUTE,
                        day.atTime(8, 0).atZone(local).toInstant().toEpochMilli())
                    edit = Edit(null, 0, Part.create(end - 8 * HOUR, end, session.default, true).anchored(local))
                }, Modifier.fillMaxWidth().padding(top = 12.dp), shape = ButtonShape) {
                    Icon(Icons.Rounded.Add, null)
                    Text(stringResource(R.string.journal_manual_add))
                }
            }
            if (active && day == today && latest != null) item {
                Panel {
                    Text(stringResource(R.string.journal_screen_since, latest.timeLabel(day, zone)), fontWeight = FontWeight.SemiBold)
                    TextButton({
                        val now = System.currentTimeMillis()
                        edit = Edit(null, 0, TravelClock.current.annotate(Part.create(latest, now, session.default, true)))
                    }) { Text(stringResource(R.string.journal_select_part)) }
                }
            }
            items(suggestions, key = { "proposal-" + it.id }) { proposal ->
                val match = remember(proposal, watch.navigation, session.groups, screen) {
                    proposal.matchPhone(screen, watch.navigation, session.groups + elsewhere)
                }
                WatchSuggestion(proposal, day, zone, match) { chosenSpans ->
                    session.groups = listOf(proposal.copy(asleep = chosenSpans).asSleep()) + session.groups
                    scope.launch { list.scrollToItem(0) }
                }
            }
            if (options.isEmpty() && suggestions.isEmpty()) item {
                Panel {
                    Section(if (active) stringResource(R.string.journal_no_activity) else stringResource(R.string.journal_empty_list))
                    Hint(if (archive) stringResource(R.string.journal_archive_empty)
                        else stringResource(R.string.journal_no_suggestions))
                }
            }
            items(options, key = { it.group.id + "_" + it.index }) { (g, i, p) ->
                fun toggle() {
                    if (g.source?.active == true && !p.selected) edit = Edit(g.id, i, p)
                    else session.replace(g.id, i, listOf(p.copy(selected = !p.selected)))
                }
                val state = when (g.source?.active) {
                    true -> stringResource(R.string.journal_screen_on)
                    false -> if (g.sourceCount > 1) stringResource(R.string.journal_joined_count, g.sourceCount) else stringResource(R.string.journal_screen_off)
                    null -> if (g.id.startsWith("watch-")) stringResource(R.string.journal_health_connect) else stringResource(R.string.journal_manual)
                }
                Column(Modifier.fillMaxWidth().clip(Shape).background(PanelColor).border(
                    if (p.selected) 1.5.dp else 0.dp, if (p.selected) Violet else PanelColor, Shape
                ).padding(12.dp)) {
                    Row(Modifier.fillMaxWidth().clip(ButtonShape).toggleable(p.selected, role = Role.Checkbox) { toggle() },
                        verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(p.selected, null, Modifier.size(48.dp))
                        Column(Modifier.weight(1f)) {
                            Text(periodLabel(p.start, p.end, day, p.startZone.orZone(zone), p.endZone.orZone(zone)),
                                fontSize = 17.sp, fontWeight = FontWeight.Bold)
                            when {
                                g.id in session.autoIds -> Hint(stringResource(R.string.auto_sleep_selected, state), color = Violet)
                                g.reviewed && !p.selected -> Hint(stringResource(R.string.journal_archived, state))
                                else -> Hint(state)
                            }
                            val source = g.source
                            if (source != null && (p.start != source.start || p.end != source.end)) {
                                Hint(stringResource(R.string.journal_screen_range, source.start.timeLabel(day, source.startZone.orZone(zone)), source.end.timeLabel(day, source.endZone.orZone(zone))))
                            }
                        }
                        IconButton({ edit = Edit(g.id, i, p) }) { Icon(Icons.Rounded.Edit, stringResource(R.string.journal_edit_time), tint = Violet) }
                    }
                    if (g.sourceCount > 1) Hint(stringResource(R.string.journal_joined_info), Modifier.padding(6.dp))
                    if (watch.steps.isNotEmpty() && (p.selected || g.source?.active == false)) {
                        MovementHint(watch.steps, p, zone)
                    }
                    if (p.selected) {
                        HorizontalDivider(Modifier.padding(vertical = 8.dp), color = Soft)
                        Row(Modifier.padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Hint(stringResource(R.string.journal_sleep_amount, p.duration.lengthText()), Modifier.weight(1f), Violet)
                            TextButton({ edit = Edit(g.id, i, p) }) { Text(stringResource(R.string.journal_latency, p.delay)) }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically) {
                            if (p.end - p.start > 2 * MINUTE) {
                                TextButton({ edit = Edit(g.id, i, p, split = true) }, Modifier.weight(1f, fill = false)) {
                                    Icon(Icons.Rounded.ContentCut, null, Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(stringResource(R.string.journal_add_waking))
                                }
                            } else Spacer(Modifier.weight(1f))
                            ZeroLatencyButton(enabled = !saving && p.delay != 0) {
                                session.zeroLatency(g.id, i)
                            }
                        }
                    } else {
                        Hint(stringResource(R.string.journal_duration, (p.end - p.start).lengthText()), Modifier.padding(start = 48.dp, top = 4.dp))
                    }
                }
            }
        }
    }
    if (confirmExit) AlertDialog(onDismissRequest = { confirmExit = false },
        title = { Text(stringResource(R.string.journal_discard_confirm)) }, text = { Text(stringResource(R.string.journal_discard_details)) },
        dismissButton = { TextButton({ confirmExit = false }) { Text(stringResource(R.string.journal_keep_editing)) } },
        confirmButton = { TextButton({ close() }) { Text(stringResource(R.string.journal_close)) } })
    if (confirmSave) AlertDialog(onDismissRequest = { confirmSave = false },
        title = { Text(stringResource(R.string.journal_confirm_selection)) },
        text = { Text(stringResource(R.string.journal_archive_unselected, day.fmt(), archiveCount)) },
        confirmButton = { TextButton({ save() }) { Text(stringResource(R.string.journal_save)) } },
        dismissButton = { TextButton({ confirmSave = false }) { Text(stringResource(R.string.journal_back)) } })
    edit?.let { request ->
        val group = session.groups.find { it.id == request.id }
        EditDialog(request, group, zone, session.default, { edit = null }) { parts ->
            if (request.id == null) {
                session.groups = listOf(Group("manual-" + UUID.randomUUID(), null, parts, false)) + session.groups
                active = false
                scope.launch { list.scrollToItem(0) }
            } else session.replace(request.id, request.index, parts)
            edit = null
        }
    }
}

@Composable
private fun ZeroLatencyButton(enabled: Boolean, modifier: Modifier = Modifier, reset: () -> Unit) {
    val description = stringResource(R.string.journal_zero_latency_action)
    FilledTonalButton(reset, modifier.semantics { contentDescription = description },
        enabled = enabled, shape = ButtonShape, contentPadding = PaddingValues(horizontal = 14.dp)) {
        Text(stringResource(R.string.journal_zero_latency))
    }
}

@Composable
internal fun LatencyField(value: String, label: String, change: (String) -> Unit) {
    val focus = LocalFocusManager.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        MinutesField(value, label, Modifier.fillMaxWidth(), change)
        ZeroLatencyButton(enabled = value != "0", modifier = Modifier.fillMaxWidth()) {
            change("0")
            focus.clearFocus()
        }
    }
}

@Composable
private fun EditDialog(edit: Edit, group: Group?, zone: ZoneId, default: Int,
                       cancel: () -> Unit, apply: (List<Part>) -> Unit) {
    val p = edit.part
    val length = p.end - p.start
    val mid = (p.start + length / 2) / MINUTE * MINUTE
    var start by rememberSaveable { mutableLongStateOf(if (edit.split) mid.coerceAtLeast(p.start + 1) else p.start) }
    var end by rememberSaveable { mutableLongStateOf(if (edit.split) minOf(mid + 10 * MINUTE, p.end - 1) else p.end) }
    val originalStartZone = flightZone(p.startZone, zone)
    val originalEndZone = flightZone(p.endZone, zone)
    var startZoneId by rememberSaveable { mutableStateOf(originalStartZone.id) }
    var endZoneId by rememberSaveable { mutableStateOf(originalEndZone.id) }
    val startZone = flightZone(startZoneId, zone)
    val endZone = flightZone(endZoneId, zone)
    var delay by rememberSaveable { mutableStateOf(p.delay.toString()) }
    val max = ((end - start) / MINUTE).toInt().coerceAtLeast(0)
    val prev = group?.parts?.getOrNull(edit.index - 1)
    val next = group?.parts?.getOrNull(edit.index + 1)
    val error = when {
        start <= 0L -> stringResource(R.string.journal_date_too_early)
        start >= end -> stringResource(R.string.journal_invalid_range)
        end > System.currentTimeMillis() -> stringResource(R.string.journal_future_end)
        edit.split && (start <= p.start || end >= p.end) -> stringResource(R.string.journal_waking_outside)
        prev != null && prev.end > start || next != null && next.start < end -> stringResource(R.string.journal_overlap)
        !edit.split && delay.toIntOrNull() !in 0..max -> stringResource(R.string.journal_delay_range, max)
        else -> null
    }
    fun fit() {
        if ((delay.toIntOrNull() ?: 0) > maxOf(0, (end - start) / MINUTE)) {
            delay = maxOf(0, (end - start) / MINUTE).toString()
        }
    }
    AlertDialog(onDismissRequest = cancel, title = {
        Text(if (edit.split) stringResource(R.string.journal_waking) else if (edit.id == null) stringResource(R.string.journal_add_sleep) else stringResource(R.string.journal_sleep_time))
    }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (edit.split) Hint(stringResource(R.string.journal_split_hint, p.start.clock(originalStartZone), p.end.clock(originalEndZone)))
            if (group?.source?.active == true && !edit.split) Hint(stringResource(R.string.journal_screen_hint, group.source.start.clock(originalStartZone), group.source.end.clock(originalEndZone)))
            TimeRow(if (edit.split) stringResource(R.string.journal_woke_up) else stringResource(R.string.journal_bedtime), start, startZone) { value, selected ->
                start = value
                startZoneId = selected.id
                fit()
            }
            TimeRow(if (edit.split) stringResource(R.string.journal_back_to_bed) else stringResource(R.string.journal_woke_up), end, endZone) { value, selected ->
                end = value
                endZoneId = selected.id
                fit()
            }
            if (!edit.split) {
                LatencyField(delay, stringResource(R.string.journal_latency_field)) { delay = it }
                if (error == null) Hint(stringResource(R.string.journal_actual_sleep, (end - start - delay.toLong() * MINUTE).lengthText()), color = Violet)
            }
            if (error != null) Hint(error, color = Red)
        }
    }, confirmButton = { TextButton({
        if (edit.split) {
            val (before, after) = p.split(start, end, default)
            apply(listOf(
                before.copy(startZone = originalStartZone.id, endZone = startZone.id),
                after.copy(startZone = endZone.id, endZone = originalEndZone.id)
            ))
        } else apply(listOf(Part(start, end, delay.toInt(), true, startZone.id, endZone.id)))
    }, enabled = error == null) { Text(if (edit.split) stringResource(R.string.journal_split) else stringResource(R.string.journal_apply)) } },
        dismissButton = { TextButton(cancel) { Text(stringResource(R.string.journal_cancel)) } })
}

@Composable
private fun TimeRow(title: String, millis: Long, zone: ZoneId, change: (Long, ZoneId) -> Unit) {
    val context = LocalContext.current
    val time = millis.local(zone)
    var ambiguous by rememberSaveable { mutableStateOf<LocalDateTime?>(null) }
    fun setLocal(value: LocalDateTime) {
        val instant = value.flightInstants(zone).singleOrNull()
        if (instant != null) change(instant, zone) else ambiguous = value
    }
    Column {
        Text(title, fontWeight = FontWeight.SemiBold, color = Ink)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val choose = rememberDatePicker(time.toLocalDate(), LocalDate.now(zone), earliest = 1L.day(zone)) {
                setLocal(it.atTime(time.toLocalTime()))
            }
            OutlinedButton(choose, Modifier.weight(1f), contentPadding = PaddingValues(6.dp), shape = ButtonShape) {
                Text(time.toLocalDate().fmt("d MMM yyyy"))
            }
            FilledTonalButton({
                TimePickerDialog(context, { _, h, m ->
                    setLocal(time.toLocalDate().atTime(h, m))
                }, time.hour, time.minute, true).show()
            }, contentPadding = PaddingValues(14.dp, 8.dp), shape = ButtonShape) {
                Text(millis.clock(zone), fontWeight = FontWeight.Bold, fontSize = 18.sp)
            }
        }
        BoundaryZone(millis, zone, change)
    }
    ambiguous?.let { local ->
        AmbiguousTime(local, zone, { ambiguous = null }) {
            ambiguous = null
            change(it, zone)
        }
    }
}

@Composable
fun MinutesField(value: String, label: String, modifier: Modifier = Modifier, change: (String) -> Unit) {
    OutlinedTextField(value, { if (it.length <= 6 && it.all(Char::isDigit)) change(it) }, modifier,
        label = { Text(label) }, singleLine = true, shape = ButtonShape,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
}
