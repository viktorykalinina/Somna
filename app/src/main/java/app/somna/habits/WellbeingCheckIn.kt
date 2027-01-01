package app.somna.habits

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.somna.R
import app.somna.data.EditingConflict
import app.somna.ui.*
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun WellbeingCheckIn(day: LocalDate, dismiss: () -> Unit) {
    val app = LocalContext.current.applicationContext
    val log by HabitStore.state.collectAsState()
    // A second prompt or a concurrently saved full diary entry must not replace an answer.
    if (log?.get(day)?.wellbeing != null) {
        LaunchedEffect(Unit) { dismiss() }
        return
    }

    var retry by remember { mutableIntStateOf(0) }
    var loadFailed by remember { mutableStateOf(false) }
    if (log == null) LaunchedEffect(retry) {
        loadFailed = false
        try {
            HabitStore.open(app)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            loadFailed = true
        }
    }
    if (log == null && !loadFailed) return

    // As in the full editor, keep unsaved health details out of saved-instance state.
    var score by remember { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun save() {
        if (saving || score !in 1..5) return
        saving = true
        saveFailed = false
        scope.launch {
            try {
                // The store publishes the committed answer, which closes this dialog.
                HabitStore.checkIn(app, day, score)
            } catch (e: CancellationException) {
                throw e
            } catch (_: EditingConflict) {
                app.tell(app.getString(R.string.habits_conflict))
            } catch (_: Exception) {
                saveFailed = true
            } finally {
                saving = false
            }
        }
    }

    Dialog(onDismissRequest = { if (!saving) dismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.padding(16.dp).widthIn(max = 410.dp).fillMaxWidth(),
            shape = Shape, color = PanelColor) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.WbSunny, null, Modifier.size(18.dp), tint = Violet)
                    Spacer(Modifier.width(7.dp))
                    Hint(day.fmt("d MMMM yyyy"), color = Violet)
                }
                Spacer(Modifier.height(12.dp))
                if (log == null) {
                    Hint(stringResource(R.string.habits_failed), color = Red)
                    Spacer(Modifier.height(12.dp))
                    Action(stringResource(R.string.journal_retry), Icons.Rounded.Refresh) { retry++ }
                } else {
                    Text(stringResource(R.string.check_in_question), style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, color = Ink)
                    Spacer(Modifier.height(18.dp))
                    WellbeingScale(score, enabled = !saving) { score = it }
                    if (saveFailed) {
                        Spacer(Modifier.height(8.dp))
                        Hint(stringResource(R.string.habits_save_failed), color = Red)
                    }
                    Spacer(Modifier.height(18.dp))
                    Action(stringResource(R.string.journal_save), Icons.Rounded.Check, !saving && score != 0, ::save)
                }
                TextButton(dismiss, enabled = !saving, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.check_in_skip))
                }
            }
        }
    }
}

@Composable
private fun WellbeingScale(score: Int, enabled: Boolean, choose: (Int) -> Unit) {
    val labels = listOf(R.string.check_in_low, R.string.check_in_fair, R.string.check_in_ok,
        R.string.check_in_good, R.string.check_in_great)
    val faces = listOf(Icons.Rounded.SentimentVeryDissatisfied, Icons.Rounded.SentimentDissatisfied,
        Icons.Rounded.SentimentNeutral, Icons.Rounded.SentimentSatisfied, Icons.Rounded.SentimentVerySatisfied)
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (index in faces.indices) {
            val selected = score == index + 1
            val tint = if (selected) OnViolet else Violet
            Column(Modifier.weight(1f).clip(ButtonShape).background(if (selected) Violet else Mist)
                .selectable(selected, enabled, Role.RadioButton) { choose(index + 1) }
                .padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(faces[index], stringResource(labels[index]), Modifier.size(29.dp), tint = tint)
                Spacer(Modifier.height(4.dp))
                Text((index + 1).toString(), fontWeight = FontWeight.Bold, color = tint)
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        if (score == 0) {
            Hint(stringResource(labels.first()), Modifier.weight(1f))
            Text(stringResource(labels.last()), Modifier.weight(1f), textAlign = TextAlign.End,
                color = Muted, style = MaterialTheme.typography.bodyMedium)
        } else {
            Text(stringResource(labels[score - 1]), Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
                fontWeight = FontWeight.SemiBold, color = Violet, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
