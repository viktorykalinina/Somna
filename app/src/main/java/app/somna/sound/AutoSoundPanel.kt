package app.somna.sound

import android.app.TimePickerDialog
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.somna.R
import app.somna.ui.*
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

internal fun clockLabel(minute: Int): String = LocalTime.of(minute / 60, minute % 60)
    .format(DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT))

@Composable
internal fun AutoSoundPanel(
    plan: RecordingPlan,
    automatic: Boolean,
    capture: Capture,
    ready: Boolean,
    setTime: (RecordingPlan) -> Unit,
    enable: () -> Unit
) {
    val context = LocalContext.current
    val title = stringResource(R.string.sound_auto)
    val toggle = stringResource(if (automatic) R.string.sound_auto_off else R.string.sound_auto)
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Token(Icons.Rounded.Schedule)
            Spacer(Modifier.width(12.dp))
            Section(title, Modifier.weight(1f))
            Switch(automatic, { if (it) enable() else NightSounds.stop(context) },
                Modifier.semantics { contentDescription = toggle },
                enabled = automatic || (ready && plan.valid))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Clock(Modifier.weight(1f), R.string.sound_auto_from, plan.from, ready && !automatic) {
                setTime(plan.copy(from = it))
            }
            Clock(Modifier.weight(1f), R.string.sound_auto_to, plan.until, ready && !automatic) {
                setTime(plan.copy(until = it))
            }
        }
        when {
            !plan.valid -> Hint(stringResource(R.string.sound_auto_range), color = Red)
            capture.waiting -> Hint(stringResource(R.string.sound_waiting, clockLabel(capture.nextMinute)), color = Violet)
            automatic && capture.start != 0L -> Hint(stringResource(R.string.sound_auto_stop), color = Violet)
            automatic && capture.message != null -> Hint(stringResource(R.string.sound_auto_denied), color = Red)
        }
        Hint(stringResource(R.string.sound_auto_note))
    }
}

@Composable
private fun Clock(modifier: Modifier, label: Int, minutes: Int, editable: Boolean, select: (Int) -> Unit) {
    val context = LocalContext.current
    val name = stringResource(label)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Hint(name)
        val text = clockLabel(minutes)
        OutlinedButton({
            TimePickerDialog(context, { _, h, m -> select(h * 60 + m) },
                minutes / 60, minutes % 60, true).apply {
                setTitle(name)
                show()
            }
        }, Modifier.fillMaxWidth().semantics { contentDescription = "$name $text" },
            enabled = editable, shape = ButtonShape, contentPadding = PaddingValues(6.dp)) {
            Text(text, color = Violet)
        }
    }
}
