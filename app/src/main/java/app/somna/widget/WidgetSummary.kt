package app.somna.widget

import androidx.annotation.StringRes
import app.somna.R
import app.somna.data.Daily
import app.somna.data.Journal
import app.somna.data.Period
import app.somna.ui.chartPeriods
import java.time.LocalDate
import kotlin.math.sqrt

internal data class WidgetSummary(val today: Daily, val week: Period)

internal fun Journal.widgetSummary(today: LocalDate): WidgetSummary {
    val days = chartPeriods(0, today, today).map { it.days.single() }
    return WidgetSummary(days.first { it.day == today }, Period(days))
}

internal val Daily.progress: Float?
    get() = if (recorded && goal > 0) (total.toFloat() / goal).coerceIn(0f, 1f) else null

internal data class WidgetSize(val width: Float, val height: Float)

internal enum class WidgetKind(
    @param:StringRes val title: Int, @param:StringRes val description: Int,
    val defaultSize: WidgetSize, val history: Boolean
) {
    TODAY(R.string.widget_today, R.string.widget_today_description, WidgetSize(148f, 148f), true),
    WEEK(R.string.widget_week, R.string.widget_week_description, WidgetSize(300f, 148f), false)
}

internal class WidgetSizes(val exact: Boolean, val items: List<WidgetSize>) {
    // Android limits the sum of all bitmap variants to 1.5 screenfuls. Leave
    // headroom for host rounding and keep native density whenever possible.
    fun pixels(index: Int, density: Float, screenWidth: Int, screenHeight: Int): Pair<Int, Int> {
        val budget = if (screenWidth > 0 && screenHeight > 0)
            minOf(5_000_000.0, screenWidth.toDouble() * screenHeight * 1.3)
        else 800_000.0
        val area = items.sumOf { it.width.toDouble() * it.height }
        val size = items[index]
        val share = (budget * size.width * size.height / area).toInt().coerceAtLeast(1)
        return widgetPixels(size.width, size.height, density, share)
    }
}

// Android 12+ can supply exact dimensions for more than two states on foldables.
// Older hosts give the opposite corners of the portrait/landscape size range.
internal fun widgetSizes(reported: List<WidgetSize>, fallback: WidgetSize,
                         minWidth: Int = 0, maxWidth: Int = 0, minHeight: Int = 0, maxHeight: Int = 0): WidgetSizes {
    val sizes = reported.filter { it.width in 28f..2400f && it.height in 28f..2400f }.distinct().take(16)
    if (sizes.isNotEmpty()) return WidgetSizes(true, sizes)
    fun bound(main: Int, other: Int, default: Float) = when {
        main in 28..2400 -> main.toFloat()
        other in 28..2400 -> other.toFloat()
        else -> default
    }
    val portrait = WidgetSize(bound(minWidth, maxWidth, fallback.width), bound(maxHeight, minHeight, fallback.height))
    val landscape = WidgetSize(bound(maxWidth, minWidth, fallback.width), bound(minHeight, maxHeight, fallback.height))
    return WidgetSizes(false, listOf(portrait, landscape).distinct())
}

internal fun widgetPixels(width: Float, height: Float, density: Float, budget: Int = 400_000): Pair<Int, Int> {
    val scale = minOf(density, sqrt(budget / (width * height)))
    return (width * scale).toInt().coerceAtLeast(1) to (height * scale).toInt().coerceAtLeast(1)
}
