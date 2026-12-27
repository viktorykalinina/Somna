package app.somna.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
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
import app.somna.R
import app.somna.data.*
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal class QuestionnaireDraft : androidx.lifecycle.ViewModel() {
    val profile = mutableStateOf<SleepProfile?>(null)
}

@Composable
internal fun GoalCalculator(diary: Diary, today: LocalDate, google: Boolean, file: Boolean, close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val zone = ZoneId.systemDefault()
    // Until the user edits a field, allow an arriving private backup to populate the form.
    // Keep unsaved health answers out of the system saved-state Bundle.
    var edited by androidx.lifecycle.viewmodel.compose.viewModel<QuestionnaireDraft>().profile
    val draft = edited ?: diary.profile
    val change: (SleepProfile) -> Unit = { edited = it }
    val journal = remember(diary.reviews, diary.noSleep, today, zone) { Journal(diary, zone) }
    val days = remember(journal, draft.restedDays) { journal.calculatorDays(today, draft.restedDays) }
    val result = draft.estimate(days)
    var busy by remember { mutableStateOf(false) }
    var reset by remember { mutableStateOf(false) }
    var conflict by remember { mutableStateOf(false) }

    fun save(apply: Estimate? = null) {
        if (busy) return
        if (edited == null && apply == null) return close()
        busy = true
        scope.launch {
            try {
                SleepStore.saveProfile(context, draft, apply)
                edited = null
                close()
            } catch (e: CancellationException) {
                throw e
            } catch (_: EditingConflict) {
                conflict = true
            } catch (_: Exception) {
                context.tell(context.getString(R.string.health_profile_save_error))
            } finally {
                busy = false
            }
        }
    }

    Dialog(onDismissRequest = { save() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Paper).safeDrawingPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Section(stringResource(R.string.health_goal_title), Modifier.weight(1f))
                TextButton({ save() }, enabled = !busy) { Text(stringResource(R.string.health_save_exit)) }
            }
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(Pad),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Panel {
                    Section(stringResource(R.string.health_about_you))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MinutesField(draft.years, stringResource(R.string.health_age_years), Modifier.weight(1f)) {
                            change(draft.copy(years = it))
                        }
                        if (draft.years.toIntOrNull() == 0) {
                            MinutesField(draft.months, stringResource(R.string.health_age_months), Modifier.weight(1f)) { change(draft.copy(months = it)) }
                        }
                    }
                    if (draft.years.isNotEmpty() && draft.ageBand() == null) {
                        Hint(if (draft.years.toIntOrNull() == 0) stringResource(R.string.health_months_error) else stringResource(R.string.health_age_error), color = Red)
                    }
                }
                Panel {
                    Section(stringResource(R.string.health_goal_basis))
                    Switcher(listOf(stringResource(R.string.health_basis_age), stringResource(R.string.health_basis_manual), stringResource(R.string.health_basis_diary)), draft.basis.ordinal) {
                        change(draft.copy(basis = Basis.entries[it]))
                    }
                    when (draft.basis) {
                        Basis.AGE -> Hint(stringResource(R.string.health_age_hint))
                        Basis.TYPICAL -> {
                            Hint(stringResource(R.string.health_typical_prompt))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                MinutesField(draft.hours, stringResource(R.string.health_hours), Modifier.weight(1f)) { change(draft.copy(hours = it)) }
                                MinutesField(draft.minutes, stringResource(R.string.health_minutes), Modifier.weight(1f)) { change(draft.copy(minutes = it)) }
                            }
                            if (draft.hours.isNotEmpty() && draft.typical() == null) {
                                Hint(stringResource(R.string.health_typical_error), color = Red)
                            }
                        }
                        Basis.DIARY -> SamplePicker(days, draft, change)
                    }
                }
                Panel {
                    Section(stringResource(R.string.health_result_title))
                    draft.ageBand()?.let { Hint(stringResource(R.string.health_age_range, it.first / 60, it.last / 60)) }
                    if (result != null) {
                        Hint(result.explanation())
                        if (result.outsideBand) Hint(stringResource(R.string.health_outside_range))
                    }
                    Hint(stringResource(R.string.health_result_limits))
                }
                Panel {
                    Section(stringResource(R.string.health_profile_storage))
                    Hint(stringResource(R.string.health_profile_private))
                    Hint(when {
                        google -> stringResource(R.string.health_profile_google)
                        file -> stringResource(R.string.health_profile_file)
                        else -> stringResource(R.string.health_profile_local)
                    })
                    TextButton({ reset = true }, enabled = !busy) { Text(stringResource(R.string.health_clear_profile), color = Red) }
                }
            }
            Column(Modifier.fillMaxWidth().background(PanelColor).padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (result != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text((result.minutes * MINUTE).lengthText(), Modifier.weight(1f),
                            fontSize = 23.sp, fontWeight = FontWeight.Bold, color = Violet)
                        Hint(when (result.basis) {
                            Basis.AGE -> stringResource(R.string.health_result_age)
                            Basis.TYPICAL -> stringResource(R.string.health_result_typical)
                            Basis.DIARY -> stringResource(R.string.health_result_diary)
                        })
                    }
                    Hint(stringResource(R.string.health_goal_effective))
                    Action(stringResource(R.string.health_apply_goal), Icons.Rounded.Check, !busy) { save(result) }
                } else Hint(when {
                    draft.ageBand() == null -> stringResource(R.string.health_enter_age)
                    draft.basis == Basis.DIARY -> stringResource(R.string.health_select_min_days, MIN_SAMPLE)
                    else -> stringResource(R.string.health_enter_typical)
                }, color = Violet)
            }
        }
    }
    if (conflict) AlertDialog(onDismissRequest = { conflict = false },
        title = { Text(stringResource(R.string.health_conflict)) },
        text = { Text(stringResource(R.string.health_conflict_hint)) },
        confirmButton = { TextButton({ edited = null; conflict = false }) { Text(stringResource(R.string.health_load_saved)) } },
        dismissButton = { TextButton({ change(draft.copy(changed = diary.profile.changed)); conflict = false }) { Text(stringResource(R.string.health_keep_draft)) } })
    if (reset) AlertDialog(onDismissRequest = { reset = false },
        title = { Text(stringResource(R.string.health_clear_confirm)) },
        text = { Text(stringResource(R.string.health_clear_hint)) },
        confirmButton = { TextButton({ change(SleepProfile(changed = draft.changed)); reset = false }) { Text(stringResource(R.string.health_clear)) } },
        dismissButton = { TextButton({ reset = false }) { Text(stringResource(R.string.health_cancel)) } })
}

@Composable
private fun Estimate.explanation(): String = when (basis) {
    Basis.AGE -> stringResource(R.string.health_explain_age)
    Basis.TYPICAL -> stringResource(R.string.health_explain_typical, observed!!.lengthText())
    Basis.DIARY -> stringResource(R.string.health_explain_diary, observed!!.lengthText())
}

@Composable
private fun CheckLine(title: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox, onValueChange = change)
        .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onCheckedChange = null)
        Spacer(Modifier.width(12.dp))
        Text(title, fontSize = 15.sp)
    }
}

@Composable
private fun SamplePicker(days: List<Daily>, draft: SleepProfile, change: (SleepProfile) -> Unit) {
    val available = days.map { it.day.toString() }
    val chosen = draft.restedDays.intersect(available.toSet())
    val context = LocalContext.current
    var expanded by rememberSaveable { mutableStateOf(false) }
    Hint(stringResource(R.string.health_sample_prompt, MIN_SAMPLE, SAMPLE_DAYS))
    Hint(stringResource(R.string.health_sample_count, chosen.size, days.size), color = Violet)
    if (draft.restedDays.size > chosen.size) Hint(stringResource(R.string.health_sample_missing))
    if (days.size < MIN_SAMPLE) Hint(stringResource(R.string.health_sample_short))
    val visible = if (expanded) days else days.filterIndexed { index, day -> index < 5 || day.day.toString() in chosen }
    visible.forEach { day ->
        val key = day.day.toString()
        CheckLine(stringResource(R.string.health_sample_day, day.day.fmt("d MMM yyyy"), day.total.lengthText()), key in chosen) { checked ->
            if (checked && chosen.size >= SAMPLE_DAYS) context.tell(context.getString(R.string.health_sample_limit, SAMPLE_DAYS))
            else change(draft.copy(restedDays = (if (checked) chosen + key else chosen - key).sorted()))
        }
    }
    if (expanded || visible.size < days.size) TextButton({ expanded = !expanded }) {
        Text(if (expanded) stringResource(R.string.health_collapse) else stringResource(R.string.health_expand))
    }
}
