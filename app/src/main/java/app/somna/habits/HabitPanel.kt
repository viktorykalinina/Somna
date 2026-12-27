package app.somna.habits

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.somna.R
import app.somna.data.EditingConflict
import app.somna.ui.*
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@get:StringRes
internal val Factor.title get() = when (this) {
    Factor.CAFFEINE -> R.string.habits_caffeine
    Factor.ALCOHOL -> R.string.habits_alcohol
    Factor.EXERCISE -> R.string.habits_exercise
    Factor.STRESS -> R.string.habits_stress
    Factor.MEDICATION -> R.string.habits_medication
}

@Composable
internal fun WithHabits(content: @Composable (HabitLog) -> Unit) {
    val context = LocalContext.current.applicationContext
    val state by HabitStore.state.collectAsState()
    var retry by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(retry) {
        failed = false
        try {
            HabitStore.open(context)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }
    val log = state
    if (log != null) content(log)
    else if (failed) Panel {
        Hint(stringResource(R.string.habits_failed))
        TextButton({ retry++ }) { Text(stringResource(R.string.journal_retry)) }
    }
}

@Composable
fun HabitPanel(day: LocalDate) = WithHabits { log ->
    val saved = log[day]
    var editing by remember(day) { mutableStateOf(false) }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.FavoriteBorder, null, tint = Violet)
            Spacer(Modifier.width(10.dp))
            Section(stringResource(R.string.habits_title))
        }
        if (saved == null) Hint(stringResource(R.string.habits_intro))
        else {
            saved.wellbeing?.let { HabitLine(stringResource(R.string.habits_wellbeing), stringResource(R.string.habits_score, it)) }
            saved.quality?.let { HabitLine(stringResource(R.string.habits_quality), stringResource(R.string.habits_score, it)) }
            Hint(stringResource(R.string.habits_answered, saved.factors.size))
        }
        TextButton({ editing = true }, contentPadding = PaddingValues(0.dp)) {
            Icon(if (saved == null) Icons.Rounded.Add else Icons.Rounded.Edit, null, Modifier.size(19.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(if (saved == null) R.string.habits_add else R.string.habits_edit))
        }
    }
    if (editing) key(day) { HabitEditor(day, remember { saved }) { editing = false } }
}

@Composable
internal fun HabitLine(title: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Hint(title, Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Text(value, fontWeight = FontWeight.SemiBold, color = Violet)
    }
}

@Composable
internal fun HabitDialog(title: String, close: () -> Unit, action: @Composable () -> Unit = {},
                         body: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = Paper) {
            Column(Modifier.safeDrawingPadding().imePadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    IconButton(close) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.journal_close)) }
                    Section(title, Modifier.weight(1f))
                    action()
                }
                Column(Modifier.verticalScroll(rememberScrollState()).padding(Pad),
                    verticalArrangement = Arrangement.spacedBy(14.dp), content = body)
            }
        }
    }
}

private enum class Confirm { DELETE, DISCARD }

@Composable
private fun HabitEditor(day: LocalDate, previous: HabitEntry?, close: () -> Unit) {
    ProtectDiaryDraft()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val initial = previous ?: HabitEntry()
    // Keep draft health details out of system saved-instance state.
    var entry by remember { mutableStateOf(initial) }
    var saving by remember { mutableStateOf(false) }
    var confirmation by remember { mutableStateOf<Confirm?>(null) }
    fun leave() {
        if (saving) return
        if (entry == initial) close() else confirmation = Confirm.DISCARD
    }
    fun save(next: HabitEntry?) {
        if (saving) return
        saving = true
        scope.launch {
            try {
                HabitStore.save(context.applicationContext, day, previous, next)
                close()
            } catch (e: CancellationException) {
                throw e
            } catch (_: EditingConflict) {
                context.tell(context.getString(R.string.habits_conflict))
                close()
            } catch (_: Exception) {
                context.tell(context.getString(R.string.habits_save_failed))
            } finally {
                saving = false
            }
        }
    }
    HabitDialog(stringResource(R.string.habits_title), ::leave, action = {
        TextButton({ save(entry) }, enabled = !saving && entry != initial && entry.valid()) {
            Text(stringResource(R.string.journal_save))
        }
    }) {
        Panel {
            Section(stringResource(R.string.habits_day, day.fmt("d MMMM yyyy")))
            Hint(stringResource(R.string.habits_timing))
            Score(R.string.habits_wellbeing, entry.wellbeing) { entry = entry.copy(wellbeing = it) }
            Score(R.string.habits_quality, entry.quality) { entry = entry.copy(quality = it) }
            Hint(stringResource(R.string.habits_quality_note))
        }
        Panel {
            Section(stringResource(R.string.habits_before))
            Hint(stringResource(R.string.habits_before_note))
            for (factor in Factor.entries) {
                HorizontalDivider(color = Soft)
                FactorInput(factor, entry.factors[factor]) { entry = entry.withFactor(factor, it) }
            }
        }
        Row {
            Icon(Icons.Rounded.Lock, null, Modifier.size(18.dp), tint = Muted)
            Spacer(Modifier.width(8.dp))
            Hint(stringResource(R.string.habits_private))
        }
        Action(stringResource(R.string.journal_save), Icons.Rounded.Check, !saving && entry != initial && entry.valid()) {
            save(entry)
        }
        if (previous != null) {
            TextButton({ confirmation = Confirm.DELETE }, enabled = !saving) {
                Text(stringResource(R.string.habits_delete), color = Red)
            }
        }
    }
    confirmation?.let { reason ->
        val delete = reason == Confirm.DELETE
        AlertDialog(onDismissRequest = { confirmation = null },
            title = { Text(if (delete) stringResource(R.string.habits_delete_title, day.fmt())
                else stringResource(R.string.habits_unsaved)) },
            text = if (delete) ({ Text(stringResource(R.string.habits_delete_note)) }) else null,
            confirmButton = {
                TextButton({
                    confirmation = null
                    if (delete) save(null) else close()
                }) {
                    Text(stringResource(if (delete) R.string.journal_delete else R.string.habits_discard), color = Red)
                }
            },
            dismissButton = { TextButton({ confirmation = null }) { Text(stringResource(R.string.journal_cancel)) } })
    }
}

@Composable
private fun Score(@StringRes title: Int, score: Int?, onChange: (Int?) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(title), Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
        TextButton({ onChange(null) }, enabled = score != null) { Text(stringResource(R.string.habits_skip)) }
    }
    Switcher(listOf("1", "2", "3", "4", "5"), (score ?: 0) - 1) { onChange(it + 1) }
}

@Composable
private fun FactorInput(factor: Factor, value: Exposure?, onChange: (Exposure?) -> Unit) {
    Text(stringResource(factor.title), fontWeight = FontWeight.SemiBold)
    Switcher(listOf(stringResource(R.string.habits_skip), stringResource(R.string.habits_no), stringResource(R.string.habits_yes)),
        when (value?.present) { null -> 0; false -> 1; true -> 2 }) { onChange(if (it == 0) null else Exposure(it == 2)) }
    if (value?.present != true) return
    val name = when (factor) {
        Factor.EXERCISE -> R.string.habits_activity
        Factor.STRESS -> R.string.habits_stress_detail
        Factor.MEDICATION -> R.string.habits_medicine
        else -> R.string.habits_name
    }
    OutlinedTextField(value.name, { if (it.length <= MAX_LABEL) onChange(value.copy(name = it)) },
        Modifier.fillMaxWidth(), label = { Text(stringResource(name)) }, singleLine = true, shape = ButtonShape)
    if (factor != Factor.STRESS) {
        val amount = when (factor) {
            Factor.EXERCISE -> R.string.habits_duration
            Factor.MEDICATION -> R.string.habits_dose
            else -> R.string.habits_amount
        }
        OutlinedTextField(value.amount, { if (it.length <= MAX_AMOUNT) onChange(value.copy(amount = it)) },
            Modifier.fillMaxWidth(), label = { Text(stringResource(amount)) }, singleLine = true, shape = ButtonShape)
    }
}
