package app.somna.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.somna.R

@Composable
internal fun SkyDialog(sky: SkyPosition, lunar: MoonPicture) {
    if (!sky.visible) return
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission(), sky::permission)
    Dialog(onDismissRequest = sky::dismiss) {
        Surface(shape = RoundedCornerShape(26.dp), color = PanelColor) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Box(Modifier.fillMaxWidth().background(Brush.linearGradient(
                    listOf(Color(0xFF292551), Color(0xFF65559F))))) {
                    Column(Modifier.fillMaxWidth().padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Canvas(Modifier.size(110.dp)) {
                            drawMoon(center, size.minDimension * .35f, lunar)
                        }
                        Text(lunar.description(), color = Color.White, textAlign = TextAlign.Center,
                            fontSize = 19.sp, lineHeight = 25.sp, fontWeight = FontWeight.SemiBold)
                    }
                    IconButton(sky::dismiss, Modifier.align(Alignment.TopEnd)) {
                        Icon(Icons.Rounded.Close, stringResource(R.string.journal_close), tint = Color.White)
                    }
                }
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val located = sky.location != null
                    Hint(stringResource(if (located) R.string.sky_local else R.string.sky_north), color = Ink)
                    Hint(stringResource(R.string.sky_privacy))
                    if (sky.notice != 0) Hint(stringResource(sky.notice), color = Violet)
                    if (!located) {
                        Action(stringResource(if (sky.requested) R.string.sky_wait else R.string.sky_use),
                            Icons.Rounded.LocationOn, enabled = !sky.requested) {
                            if (context.skyAllowed()) sky.permission(true)
                            else permission.launch(SKY_PERMISSION)
                        }
                    }
                    if (located || sky.notice != 0) {
                        TextButton({
                            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:" + context.packageName))
                            runCatching { context.startActivity(intent) }
                                .onFailure { context.tell(context.getString(R.string.sky_unavailable)) }
                        }, Modifier.align(Alignment.CenterHorizontally)) {
                            Text(stringResource(R.string.sky_settings))
                        }
                    }
                }
            }
        }
    }
}
