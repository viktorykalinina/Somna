package app.somna.ui

import android.appwidget.AppWidgetManager
import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.somna.R
import app.somna.data.Diary
import app.somna.data.Journal
import app.somna.widget.*
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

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
    val art by produceState<WidgetArt?>(null, diary, today, zone, context, dark) {
        value = withContext(Dispatchers.Default) {
            WidgetArt(context, Journal(diary, zone).widgetSummary(today), dark)
        }
    }
    val host = remember(context) { AppWidgetManager.getInstance(context) }
    var canPin by remember(host) { mutableStateOf<Boolean?>(null) }
    var pin by rememberSaveable { mutableStateOf<WidgetPin?>(null) }
    val receipt by WidgetPins.acknowledged.collectAsState()
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner, host, pin?.token, receipt) {
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            canPin = runCatching { host?.isRequestPinAppWidgetSupported == true }.getOrDefault(false)
            val request = pin ?: return@repeatOnLifecycle
            // Some launchers never send callbacks, including on cancellation.
            // Recheck after their dialog closes. No continuous polling.
            suspend fun checkBinding() = withContext(Dispatchers.IO) {
                val provider = SleepWidgets.provider(context, request.kind)
                request.checked(runCatching { host?.getAppWidgetIds(provider) }.getOrNull())
            }
            if (request.status == PinStatus.WAITING && receipt != request.token) delay(1800)
            var result = checkBinding()
            if (receipt == request.token && result.status == PinStatus.UNCONFIRMED) {
                delay(800)
                result = checkBinding()
            }
            if (pin?.token == request.token) pin = result
        }
    }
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
                    if (canPin == false) Panel {
                        Hint(stringResource(R.string.widget_unsupported))
                        HomeScreenButton()
                    }
                    for (kind in WidgetKind.entries) Panel {
                        Section(stringResource(kind.title))
                        WidgetPreview(art, kind, shape)
                        Hint(stringResource(kind.description))
                        val status = pin?.takeIf { it.kind == kind }?.status
                        if (canPin == true && host != null) FilledTonalButton({
                            pin = runCatching { WidgetPins.request(context, host, kind) }.getOrNull()
                            if (pin == null) {
                                canPin = false
                                context.tell(context.getString(R.string.widget_pin_error))
                            }
                        }, Modifier.fillMaxWidth(), enabled = pin?.status != PinStatus.WAITING, shape = ButtonShape) {
                            Icon(Icons.Rounded.Add, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.widget_add))
                        }
                        if (status != null && canPin == true) {
                            val message = when (status) {
                                PinStatus.WAITING -> R.string.widget_waiting
                                PinStatus.ADDED -> R.string.widget_placed
                                PinStatus.UNCONFIRMED -> R.string.widget_unconfirmed
                            }
                            val feedback = remember { BringIntoViewRequester() }
                            Column(Modifier.bringIntoViewRequester(feedback), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Hint(stringResource(message), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                                if (status != PinStatus.WAITING) HomeScreenButton()
                            }
                            LaunchedEffect(status) {
                                withFrameNanos { }
                                feedback.bringIntoView()
                            }
                        }
                    }
                    Hint(stringResource(R.string.widget_hint))
                }
            }
        }
    }
}

@Composable
private fun HomeScreenButton() {
    val context = LocalContext.current
    OutlinedButton({
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(home) }
            .onFailure { context.tell(context.getString(R.string.widget_pin_error)) }
    }, Modifier.fillMaxWidth(), shape = ButtonShape) {
        Icon(Icons.Rounded.Home, null, Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(stringResource(R.string.widget_home))
    }
}

@Composable
private fun WidgetPreview(art: WidgetArt?, kind: WidgetKind, shape: Int) {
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
        val image by produceState<ImageBitmap?>(null, art, kind, size, density) {
            value = withContext(Dispatchers.Default) {
                val pixels = widgetPixels(size.width, size.height, density, budget = 420_000)
                art?.render(kind, size, pixels)?.asImageBitmap()
            }
        }
        Box(Modifier.size(size.width.dp, size.height.dp)) {
            image?.let { Image(it, art?.description(kind), Modifier.fillMaxSize()) }
        }
    }
}
