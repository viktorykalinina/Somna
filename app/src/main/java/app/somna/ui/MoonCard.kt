package app.somna.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import app.somna.R
import java.text.NumberFormat
import java.time.LocalDate
import java.time.ZoneId

@Composable
internal fun rememberMoon(day: LocalDate, zone: ZoneId, location: MoonLocation?, now: Long): MoonPicture {
    // Reuse the screen's clock. No worker, sensor listener or animation.
    return remember(day, zone, location, now / 900_000L) {
        moonAt(moonTime(day, zone, now), location)
    }
}

@Composable
internal fun MoonPicture.description(): String {
    val id = when (phase) {
        MoonPhase.NEW -> R.string.moon_new
        MoonPhase.WAXING_CRESCENT -> R.string.moon_waxing_crescent
        MoonPhase.FIRST_QUARTER -> R.string.moon_first_quarter
        MoonPhase.WAXING_GIBBOUS -> R.string.moon_waxing_gibbous
        MoonPhase.FULL -> R.string.moon_full
        MoonPhase.WANING_GIBBOUS -> R.string.moon_waning_gibbous
        MoonPhase.LAST_QUARTER -> R.string.moon_last_quarter
        MoonPhase.WANING_CRESCENT -> R.string.moon_waning_crescent
    }
    val locale = LocalConfiguration.current.locales[0]
    val percent = remember(lit, locale) { NumberFormat.getPercentInstance(locale).format(lit) }
    return stringResource(R.string.moon_illumination, stringResource(id), percent)
}

// Each half ellipse uses two cubic Bezier quarters. Moving the second
// horizontal radius from +r to -r sweeps the terminator across the whole disk.
private fun litPath(moon: Offset, r: Float, fraction: Float): Path = Path().apply {
    val x = moon.x
    val y = moon.y
    val k = .552285f
    val a = r * (1f - 2f * fraction)
    moveTo(x, y - r)
    cubicTo(x + k * r, y - r, x + r, y - k * r, x + r, y)
    cubicTo(x + r, y + k * r, x + k * r, y + r, x, y + r)
    cubicTo(x + k * a, y + r, x + a, y + k * r, x + a, y)
    cubicTo(x + a, y - k * r, x + k * a, y - r, x, y - r)
    close()
}

internal fun DrawScope.drawMoon(moon: Offset, radius: Float, lunar: MoonPicture) {
    if (radius <= 0f) return
    val fraction = lunar.lit.toFloat()
    val halo = radius * 2.2f
    drawCircle(Brush.radialGradient(listOf(Color(0xFFFFDFA0).copy(alpha = .08f + fraction * .37f),
        Color.Transparent), moon, halo), halo, moon)
    // Opaque earthshine masks the background stars even at new moon.
    drawCircle(Brush.radialGradient(listOf(Color(0xFF786DAE), Color(0xFF443C78)),
        moon - Offset(radius * .4f, radius * .45f), radius * 1.7f), radius, moon)
    if (fraction > .001f) {
        rotate(lunar.rotation, moon) {
            drawPath(litPath(moon, radius, fraction), Brush.radialGradient(
                listOf(Color(0xFFFFF8D8), Color(0xFFFFDF96)),
                moon + Offset(radius * .33f, 0f), radius * 1.3f))
        }
    }
    fun crater(x: Float, y: Float, r: Float) {
        val center = moon + Offset(x * radius, y * radius)
        drawCircle(Color(0x20FFF6DC), r * radius, center + Offset(0f, .03f * radius))
        drawCircle(Color(0x23946159), r * radius, center)
    }
    crater(-.41f, .27f, .17f)
    crater(-.14f, .53f, .09f)
    crater(.28f, -.44f, .13f)
    crater(.56f, -.24f, .065f)
    drawCircle(Color(0x66FFF3D1), radius, moon, style = Stroke(radius * .022f))
}
