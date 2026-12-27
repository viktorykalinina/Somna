package app.somna.ui

import android.appwidget.AppWidgetManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.somna.R
import app.somna.data.Diary
import app.somna.data.Journal
import app.somna.widget.*
import java.time.LocalDate
import java.time.ZoneId

@Composable
internal fun WidgetsPanel(diary: Diary, today: LocalDate) {
    var visible by rememberSaveable { mutableStateOf(false) }
    Panel {
        Row(Modifier.fillMaxWidth().clickable { visible = true }, verticalAlignment = Alignment.CenterVertically) {
            Token(Icons.Rounded.Widgets)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Section(stringResource(R.string.widgets_title))
                Hint(stringResource(R.string.widget_catalog))
            }
            Icon(Icons.Rounded.ChevronRight, null, tint = Violet)
        }
    }
    if (!visible) return
    val context = LocalContext.current
    val dark = Dark
    val zone = ZoneId.systemDefault()
    val art = remember(diary, today, zone, context, dark) {
        WidgetArt(context, Journal(diary, zone).widgetSummary(today), dark)
    }
    val host = remember(context) { AppWidgetManager.getInstance(context) }
    val canPin = remember(host) { runCatching { host?.isRequestPinAppWidgetSupported == true }.getOrDefault(false) }
    var shape by rememberSaveable { mutableIntStateOf(0) }
    Dialog(onDismissRequest = { visible = false },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = Paper) {
            Column(Modifier.safeDrawingPadding().padding(horizontal = 18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ visible = false }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.journal_close))
                    }
                    Section(stringResource(R.string.widgets_title))
                }
                Hint(stringResource(R.string.widget_shape))
                Spacer(Modifier.height(6.dp))
                Switcher(listOf(R.string.widget_default, R.string.widget_square, R.string.widget_wide, R.string.widget_tall)
                    .map { stringResource(it) }, shape) { shape = it }
                Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Hint(stringResource(R.string.widget_resize))
                    Hint(stringResource(R.string.widget_privacy))
                    for (kind in WidgetKind.entries) Panel {
                        Section(stringResource(kind.title))
                        WidgetPreview(art, kind, shape)
                        Hint(stringResource(kind.description))
                        if (canPin) FilledTonalButton({
                            val sent = runCatching {
                                host.requestPinAppWidget(SleepWidgets.provider(context, kind), null, null)
                            }.getOrDefault(false)
                            if (!sent) context.tell(context.getString(R.string.widget_pin_error))
                        }, Modifier.fillMaxWidth(), shape = ButtonShape) {
                            Icon(Icons.Rounded.Add, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.widget_add))
                        }
                    }
                    Hint(stringResource(R.string.widget_hint))
                }
            }
        }
    }
}

@Composable
private fun WidgetPreview(art: WidgetArt, kind: WidgetKind, shape: Int) {
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val preferred = when (shape) {
            1 -> WidgetSize(170f, 170f)
            2 -> WidgetSize(330f, 104f)
            3 -> WidgetSize(126f, 218f)
            else -> kind.defaultSize
        }
        val fit = minOf(1f, maxWidth.value / preferred.width)
        val size = WidgetSize(preferred.width * fit, preferred.height * fit)
        val density = LocalDensity.current.density
        val image = remember(art, kind, size, density) {
            val pixels = widgetPixels(size.width, size.height, density, budget = 1_200_000)
            art.render(kind, size, pixels).asImageBitmap()
        }
        Image(image, art.description(kind), Modifier.size(size.width.dp, size.height.dp))
    }
}
