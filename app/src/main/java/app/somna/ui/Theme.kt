package app.somna.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color

private val daylight = lightColorScheme(
    primary = Color(0xFF6051BD), onPrimary = Color.White,
    primaryContainer = Color(0xFFEBE8FC), onPrimaryContainer = Color(0xFF5746AC),
    secondary = Color(0xFF635792), onSecondary = Color.White,
    secondaryContainer = Color(0xFFE8E4FA), onSecondaryContainer = Color(0xFF43386A),
    tertiary = Color(0xFF217A62), error = Color(0xFFB94451),
    background = Color(0xFFF7F6FC), onBackground = Color(0xFF25233D),
    surface = Color.White, onSurface = Color(0xFF25233D),
    surfaceContainerHigh = Color(0xFFF6F4FF), surfaceVariant = Color(0xFFEFECF9),
    onSurfaceVariant = Color(0xFF68667D), outline = Color(0xFF77748C),
    outlineVariant = Color(0xFFE8E6F2)
)
private val midnight = darkColorScheme(
    primary = Color(0xFFC1B7FF), onPrimary = Color(0xFF302364),
    primaryContainer = Color(0xFF3D3562), onPrimaryContainer = Color(0xFFE8E0FF),
    secondary = Color(0xFFC6BBEF), onSecondary = Color(0xFF30284C),
    secondaryContainer = Color(0xFF423862), onSecondaryContainer = Color(0xFFEAE3FF),
    tertiary = Color(0xFF6DDBB7), error = Color(0xFFFF929B),
    background = Color(0xFF141320), onBackground = Color(0xFFF2EFFC),
    surface = Color(0xFF211F30), onSurface = Color(0xFFF2EFFC),
    surfaceContainer = Color(0xFF282538), surfaceContainerHigh = Color(0xFF302C43),
    surfaceContainerHighest = Color(0xFF39354C), surfaceVariant = Color(0xFF343048),
    onSurfaceVariant = Color(0xFFC1BDD4), outline = Color(0xFF9994AF),
    outlineVariant = Color(0xFF403D54)
)

val Dark: Boolean @Composable @ReadOnlyComposable get() = isSystemInDarkTheme()
val Ink: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.onSurface
val Muted: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.onSurfaceVariant
val Violet: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.primary
val OnViolet: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.onPrimary
val Mist: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.primaryContainer
val Paper: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.background
val Soft: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.outlineVariant
val Green: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.tertiary
val Red: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.error
val PanelColor: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.surface

@Composable
fun SomnaTheme(content: @Composable () -> Unit) {
    val colors = if (isSystemInDarkTheme()) midnight else daylight
    MaterialTheme(colorScheme = colors) {
        CompositionLocalProvider(LocalContentColor provides colors.onBackground, content = content)
    }
}
