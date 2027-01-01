package app.somna.sound

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.somna.R
import app.somna.ui.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.*

@Composable
fun SoundPanel(day: LocalDate) {
    val context = LocalContext.current
    val capture by NightSounds.capture.collectAsState()
    val automatic by NightSounds.activePlan.collectAsState()
    var open by rememberSaveable { mutableStateOf(false) }
    Panel(Modifier.clickable { open = true }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Token(Icons.Rounded.GraphicEq)
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Section(stringResource(R.string.sound_title))
                Hint(when {
                    capture.start != 0L -> stringResource(R.string.sound_listening)
                    capture.waiting -> capture.waitingText()
                    else -> stringResource(capture.message ?: R.string.sound_hint)
                })
            }
            if (capture.start != 0L || capture.manualWaiting || automatic != null) Button({ NightSounds.stop(context) }) {
                Text(stringResource(R.string.sound_stop))
            } else Icon(Icons.Rounded.ChevronRight, stringResource(R.string.sound_open), tint = Violet)
        }
    }
    if (open) Dialog(onDismissRequest = { open = false },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        SoundScreen(day, capture) { open = false }
    }
}

@Composable
private fun SoundScreen(day: LocalDate, capture: Capture, close: () -> Unit) {
    val context = LocalContext.current
    val zone = ZoneId.systemDefault()
    val archive = remember { NightSounds.archive(context) }
    val catalog by archive.state.collectAsState()
    val scope = rememberCoroutineScope()
    var date by rememberSaveable { mutableStateOf(day) }
    var followToday by rememberSaveable { mutableStateOf(day == LocalDate.now()) }
    var filter by rememberSaveable { mutableStateOf(SoundFilter.ALL) }
    var error by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf<String?>(null) }
    var edit by remember { mutableStateOf<SoundClip?>(null) }
    var remove by remember { mutableStateOf<SoundClip?>(null) }
    var wipe by remember { mutableStateOf(false) }
    var unkeep by remember { mutableStateOf<SoundClip?>(null) }
    val automatic by NightSounds.activePlan.collectAsState()
    val initial = remember { NightSounds.lastPlan(context).takeIf { it.valid } ?: RecordingPlan() }
    var from by rememberSaveable { mutableIntStateOf(initial.from) }
    var until by rememberSaveable { mutableIntStateOf(initial.until) }
    var onRest by rememberSaveable { mutableStateOf(initial.onRest) }
    val draft = RecordingPlan(from, until, onRest)
    val plan = automatic ?: draft
    var autoConsent by remember { mutableStateOf(false) }
    var replaceSchedule by remember { mutableStateOf<RecordingPlan?>(null) }
    var requestedAuto by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var recordConsent by remember { mutableStateOf(false) }
    val active = capture.start != 0L
    val ready = !active && !capture.manualWaiting && !busy
    var asOf by remember(catalog) { mutableLongStateOf(System.currentTimeMillis()) }
    val data = remember(catalog, asOf) { catalog?.recent(asOf) ?: SoundCatalog() }
    LaunchedEffect(catalog) {
        while (true) {
            val first = catalog?.clips?.filterNot { it.keepForever || it.pastRetention(asOf) }
                ?.minOfOrNull { it.start } ?: break
            delay((first + SOUND_RETENTION_MS - System.currentTimeMillis()).coerceAtLeast(1))
            asOf = System.currentTimeMillis()
            if (first <= asOf - SOUND_RETENTION_MS) {
                try { withContext(Dispatchers.IO) { archive.read() } }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { error = R.string.sound_storage }
            }
        }
    }

    fun change(action: () -> Unit) {
        if (busy) return
        busy = true
        playing = null
        scope.launch {
            error = null
            try { withContext(Dispatchers.IO) { action() } }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = R.string.sound_storage }
            finally { busy = false }
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (followToday) date = LocalDate.now()
        asOf = System.currentTimeMillis()
        change { archive.read() }
    }
    LaunchedEffect(active) {
        if (active) playing = null
        if (followToday) date = LocalDate.now()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { playing = null }
    LaunchedEffect(playing) {
        val id = playing ?: return@LaunchedEffect
        try { playClip(context, archive, id) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = R.string.sound_play_failed }
        finally { if (playing == id) playing = null }
    }

    val visible = remember(date, zone, data, filter) {
        data.visible(filter).filter { filter == SoundFilter.SAVED || it.date(zone) == date }
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        // An orphaned permission result is never consent to start a new recording.
        val auto = requestedAuto ?: return@rememberLauncherForActivityResult
        requestedAuto = null
        if (NightSounds.allowed(context)) {
            date = LocalDate.now()
            followToday = true
            filter = SoundFilter.ALL
            if (auto) NightSounds.enable(context, draft) else NightSounds.start(context)
        } else error = R.string.sound_permissions
    }
    fun requestAudio(auto: Boolean) {
        if (!ready || automatic != null || (auto && !draft.valid)) return
        requestedAuto = auto
        permissions.launch(buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.toTypedArray())
    }

    Column(Modifier.fillMaxSize().background(Paper).systemBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            IconButton(close) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.sound_close)) }
            Section(stringResource(R.string.sound_title), Modifier.weight(1f))
            if (active || capture.manualWaiting) Button({ NightSounds.stop(context) }) { Text(stringResource(R.string.sound_stop)) }
            else IconButton({ wipe = true }, enabled = ready && (data.clips.isNotEmpty() || error != null)) {
                Icon(Icons.Rounded.DeleteSweep, stringResource(R.string.sound_wipe))
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        LazyColumn(Modifier.fillMaxSize(), contentPadding = Pad, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                AutoSoundPanel(plan, automatic != null, capture, ready && catalog != null,
                    {
                        from = it.from
                        until = it.until
                        onRest = it.onRest
                    }, allDay = {
                        playing = null
                        error = null
                        replaceSchedule = automatic
                    }) {
                    playing = null
                    error = null
                    autoConsent = true
                }
            }
            item {
                if (capture.manualWaiting) Panel {
                    Section(stringResource(R.string.sound_manual_title))
                    Hint(capture.waitingText(), color = Violet)
                } else if (active) Panel {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Mic, null, tint = Red)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.sound_listening), fontWeight = FontWeight.SemiBold)
                    }
                    Hint(stringResource(R.string.sound_play_later))
                } else if (automatic == null) Action(stringResource(R.string.sound_start), Icons.Rounded.Mic, ready && catalog != null) {
                    playing = null
                    error = null
                    recordConsent = true
                }
            }
            val message = error ?: capture.message
            if (message != null) item {
                Panel {
                    Hint(stringResource(message), color = Red)
                    if (message == R.string.sound_permissions || message == R.string.sound_unavailable)
                        TextButton({
                            runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", context.packageName, null))) }
                        }) { Text(stringResource(R.string.sound_settings)) }
                    else if (message == R.string.sound_storage) TextButton({ change { archive.read() } }) {
                        Text(stringResource(R.string.sound_retry))
                    }
                }
            }
            item {
                if (filter == SoundFilter.SAVED) Section(stringResource(R.string.sound_saved_all))
                else Panel {
                    DayPicker(date, LocalDate.now()) {
                        playing = null
                        followToday = it == LocalDate.now()
                        date = it
                    }
                    SnoreSummary(data, date, zone)
                }
            }
            item {
                Section(stringResource(R.string.sound_clips, visible.size))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(SoundFilter.entries) { option ->
                        FilterChip(filter == option, { playing = null; filter = option },
                            label = { Text(stringResource(option.title)) })
                    }
                }
            }
            items(visible, key = { it.id }) { clip ->
                ClipRow(clip, zone, ready, playing == clip.id,
                    canKeep = !busy,
                    keep = {
                        if (clip.keepForever) unkeep = clip
                        else change { archive.keep(clip.id, true) }
                    },
                    play = { playing = if (playing == clip.id) null else clip.id },
                    edit = { edit = clip }, delete = { playing = null; remove = clip })
            }
            if (visible.isEmpty()) item {
                Hint(stringResource(if (filter == SoundFilter.ALL) R.string.sound_empty else R.string.sound_no_results))
            }
            item { Hint(stringResource(R.string.sound_periods)) }
            item { Hint(stringResource(R.string.sound_retention)) }
        }
    }
    if (recordConsent) Confirm(R.string.sound_consent,
        listOf(R.string.sound_consent_detail, R.string.sound_swipe_note, R.string.sound_retention),
        R.string.sound_accept, { recordConsent = false }) {
        recordConsent = false
        requestAudio(false)
    }
    val previous = replaceSchedule
    val proposed = previous?.copy(onRest = true) ?: draft
    if (autoConsent || previous != null) Confirm(
        if (proposed.onRest) R.string.sound_rest_consent else R.string.sound_auto_consent,
        if (proposed.onRest) listOf(R.string.sound_rest_detail, R.string.sound_auto_minimum,
            R.string.sound_swipe_note, R.string.sound_rest_watch, R.string.sound_retention)
        else listOf(R.string.sound_auto_detail, R.string.sound_auto_minimum,
            R.string.sound_swipe_note, R.string.sound_retention),
        R.string.sound_auto_accept, { autoConsent = false; replaceSchedule = null }, proposed) {
        autoConsent = false
        replaceSchedule = null
        when {
            previous == null -> requestAudio(true)
            !NightSounds.allowed(context) -> error = R.string.sound_permissions
            NightSounds.switchToAllDay(context, previous) -> onRest = true
            else -> error = R.string.sound_storage
        }
    }
    unkeep?.let { selected ->
        Confirm(R.string.sound_unkeep, listOf(R.string.sound_unkeep_confirm),
            R.string.sound_unkeep, { unkeep = null }) {
            unkeep = null
            change { archive.keep(selected.id, false) }
        }
    }
    if (wipe || remove != null) Confirm(if (wipe) R.string.sound_wipe else R.string.sound_remove,
        listOf(if (wipe) R.string.sound_wipe_confirm else R.string.sound_remove_confirm), R.string.sound_remove,
        { wipe = false; remove = null }) {
        val id = remove?.id
        remove = null
        wipe = false
        change { if (id == null) archive.clear() else archive.delete(id) }
    }
    edit?.let { selected ->
        Labels(selected, { edit = null }) { kind ->
            edit = null
            change { archive.review(selected.id, kind) }
        }
    }
}

@Composable
private fun Confirm(title: Int, body: List<Int>, action: Int, close: () -> Unit,
                    plan: RecordingPlan? = null, confirm: () -> Unit) {
    AlertDialog(onDismissRequest = close,
        title = { Text(stringResource(title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                body.forEach {
                    if (it == R.string.sound_auto_detail && plan != null)
                        Text(stringResource(it, clockLabel(plan.from), clockLabel(plan.until)))
                    else if (it == R.string.sound_rest_watch)
                        Text(stringResource(it, stringResource(R.string.health_watch)))
                    else Text(stringResource(it))
                }
            }
        },
        dismissButton = { TextButton(close) { Text(stringResource(R.string.sound_cancel)) } },
        confirmButton = { TextButton(confirm) { Text(stringResource(action)) } })
}

private val SoundFilter.title get() = when (this) {
    SoundFilter.ALL -> R.string.sound_filter_all
    SoundFilter.SAVED -> R.string.sound_saved
    SoundFilter.SNORING -> R.string.sound_snore
    SoundFilter.UNREVIEWED -> R.string.sound_unreviewed
}

private val SoundKind.title get() = when (this) {
    SoundKind.UNREVIEWED -> R.string.sound_unreviewed
    SoundKind.SNORE -> R.string.sound_snore
    SoundKind.SPEECH -> R.string.sound_speech
    SoundKind.COUGH -> R.string.sound_cough
    SoundKind.NOISE -> R.string.sound_noise
}

@Composable
private fun soundDuration(time: Long) = when {
    time == 0L -> stringResource(R.string.sound_none)
    time < 1_000 -> stringResource(R.string.sound_fraction)
    time < 60_000 -> stringResource(R.string.sound_seconds, time / 1000)
    else -> stringResource(R.string.sound_duration, time / 60_000, time / 1000 % 60)
}

@Composable
private fun SnoreSummary(data: SoundCatalog, date: LocalDate, zone: ZoneId) {
    val daily = data.snoringMs(date, zone)
    val weekly = data.snoringMs(date, zone, 7)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.sound_summary), Modifier.weight(1f), fontWeight = FontWeight.Bold)
        Text(soundDuration(daily), color = Violet, fontSize = 18.sp, fontWeight = FontWeight.Bold)
    }
    HorizontalDivider(color = Soft)
    Text(stringResource(R.string.sound_week, soundDuration(weekly)), fontWeight = FontWeight.SemiBold)
    Hint(stringResource(R.string.sound_summary_hint))
}

@Composable
private fun ClipRow(clip: SoundClip, zone: ZoneId, ready: Boolean,
                    playing: Boolean, canKeep: Boolean, keep: () -> Unit,
                    play: () -> Unit, edit: () -> Unit, delete: () -> Unit) {
    val stamp = DateTimeFormatter.ofPattern(if (clip.keepForever) "dd.MM.yyyy HH:mm:ss" else "dd.MM HH:mm:ss", Locale.ROOT).withZone(clip.recordedZone(zone))
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(play, Modifier.background(Mist, CircleShape), enabled = ready) {
                Icon(if (playing) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                    stringResource(if (playing) R.string.sound_stop else R.string.sound_play), tint = Violet)
            }
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text(stamp.format(Instant.ofEpochMilli(clip.start)) + " · " + soundDuration(clip.durationMs),
                    fontWeight = FontWeight.SemiBold)
                Hint(stringResource(R.string.sound_active_time, soundDuration(clip.activeMs)))
            }
            IconButton(delete, enabled = ready) { Icon(Icons.Rounded.DeleteOutline, stringResource(R.string.sound_remove)) }
        }
        OutlinedButton(keep, Modifier.fillMaxWidth(), enabled = canKeep, shape = ButtonShape) {
            Icon(if (clip.keepForever) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                null, Modifier.size(19.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(if (clip.keepForever) R.string.sound_unkeep else R.string.sound_keep))
        }
        val hint = when (clip.hint) {
            SoundHint.SOUND -> null
            SoundHint.RHYTHM -> R.string.sound_hint_rhythm
            SoundHint.BURST -> R.string.sound_hint_burst
            SoundHint.VARIABLE -> R.string.sound_hint_variable
            SoundHint.STEADY -> R.string.sound_hint_steady
        }
        if (clip.kind == SoundKind.UNREVIEWED && hint != null) Hint(stringResource(hint))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(clip.kind.title), Modifier.weight(1f))
            TextButton(edit, enabled = ready) {
                Text(stringResource(if (clip.kind == SoundKind.UNREVIEWED) R.string.sound_edit else R.string.sound_change))
            }
        }
    }
}

@Composable
private fun Labels(clip: SoundClip, close: () -> Unit, apply: (SoundKind) -> Unit) {
    var kind by remember(clip) { mutableStateOf(clip.kind) }
    AlertDialog(onDismissRequest = close, title = { Text(stringResource(R.string.sound_kind)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SoundKind.entries.forEach { option ->
                    Choice(option.title, kind == option) { kind = option }
                }
            }
        },
        confirmButton = { TextButton({ apply(kind) }) { Text(stringResource(R.string.sound_save)) } },
        dismissButton = { TextButton(close) { Text(stringResource(R.string.sound_cancel)) } })
}

@Composable
private fun Choice(title: Int, selected: Boolean, click: () -> Unit) {
    Row(Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = click)
        .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, null)
        Text(stringResource(title), Modifier.padding(horizontal = 12.dp))
    }
}
