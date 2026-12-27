package app.somna.widget

import android.content.Context
import android.graphics.*
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withSave
import app.somna.R
import app.somna.data.HOUR
import app.somna.data.MINUTE
import app.somna.ui.SleepColors
import app.somna.ui.label
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

// One renderer for the in-app previews and the home screen. No files or
// account identifiers are sent to the launcher. Coordinates below are in dp.
internal class WidgetArt(
    private val context: Context,
    data: WidgetSummary,
    private val dark: Boolean,
) {
    private val locale = Locale.forLanguageTag(context.getString(R.string.format_language))
    private val normal = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val bold = Typeface.create("sans-serif", Typeface.BOLD)
    private val fontScale = context.resources.configuration.fontScale.coerceIn(.95f, 1.35f)
    private val ink = if (dark) 0xfff5f1ff else 0xff292244
    private val muted = if (dark) 0xffc8c2e4 else 0xff635c80
    private val gold = 0xffffdfa0
    private val white = 0xffffffff
    private val missing = context.getString(R.string.widget_pending)
    private val today = data.today
    private val week = data.week
    private val total = if (today.recorded) duration(today.total) else missing
    private val totalColor = today.rating?.let { SleepColors.night[it] } ?: white
    private val goal = context.getString(R.string.widget_goal, duration(today.goal))
    private val mean = if (week.count > 0) duration(week.average) else missing

    private fun duration(ms: Long): String {
        val m = ms / MINUTE
        return when {
            ms in 1 until MINUTE -> context.getString(R.string.duration_seconds)
            m % 60 == 0L -> context.getString(R.string.duration_hours, m / 60)
            m < 60 -> context.getString(R.string.duration_minutes, m)
            else -> context.getString(R.string.duration_both, m / 60, m % 60)
        }
    }

    fun description(kind: WidgetKind): String {
        val name = context.getString(kind.title)
        if (kind.history) return listOfNotNull(name, total, today.rating?.let { context.getString(it.label) }, goal)
            .joinToString(", ")
        val date = app.somna.i18n.displayDateFormatter("d MMMM", locale)
        val rows = week.days.filter { it.recorded }.map {
            it.day.format(date) + " " + duration(it.total) +
                it.rating?.let { rating -> ", " + context.getString(rating.label) }.orEmpty()
        }
        return (listOf(name, context.getString(R.string.widget_mean), mean) + rows).joinToString(", ")
    }

    fun render(kind: WidgetKind, size: WidgetSize, pixels: Pair<Int, Int>): Bitmap {
        val (x, y) = pixels
        val (width, height) = size
        val image = createBitmap(x, y)
        val canvas = Canvas(image)
        canvas.scale(x / width, y / height)
        val corner = minOf(26f, height * .26f, width * .23f)
        canvas.clipPath(Path().apply { addRoundRect(0f, 0f, width, height, corner, corner, Path.Direction.CW) })
        when (kind) {
            WidgetKind.TODAY -> canvas.night(width, height)
            WidgetKind.WEEK -> canvas.weekly(width, height)
        }
        return image
    }

    private fun paint(color: Long) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color.toInt() }
    private fun gradient(w: Float, h: Float, vararg colors: Long) = paint(white).apply {
        shader = LinearGradient(0f, 0f, w, h, colors.map { it.toInt() }.toIntArray(), null, Shader.TileMode.CLAMP)
    }

    private fun Canvas.label(value: String, x: Float, y: Float, size: Float, maxWidth: Float,
                             color: Long, strong: Boolean = false, align: Paint.Align = Paint.Align.CENTER) {
        val p = paint(color).apply {
            typeface = if (strong) bold else normal
            textSize = size * fontScale
            textAlign = align
            if (strong) letterSpacing = -.025f
        }
        p.textSize *= minOf(1f, maxWidth / p.measureText(value))
        drawText(value, x, y - (p.ascent() + p.descent()) / 2, p)
    }

    private fun Canvas.spark(x: Float, y: Float, r: Float, color: Long) {
        drawPath(Path().apply {
            moveTo(x, y-r)
            quadTo(x+r*.08f, y-r*.1f, x+r*.78f, y)
            quadTo(x+r*.08f, y+r*.1f, x, y+r)
            quadTo(x-r*.08f, y+r*.1f, x-r*.78f, y)
            quadTo(x-r*.08f, y-r*.1f, x, y-r)
        }, paint(color))
    }

    private fun Canvas.moon(x: Float, y: Float, r: Float) {
        val halo = paint(gold).apply {
            shader = RadialGradient(x, y, r*1.55f, 0x47ffcb92, 0x00ffcb92, Shader.TileMode.CLAMP)
        }
        drawCircle(x, y, r*1.55f, halo)
        val track = paint(0x42ffffff).apply {
            style = Paint.Style.STROKE
            strokeWidth = r*.1f
            strokeCap = Paint.Cap.ROUND
        }
        drawCircle(x, y, r, track)
        track.color = totalColor.toInt()
        val progress = today.progress ?: 0f
        if (progress > 0) drawArc(x-r, y-r, x+r, y+r, -90f, 360 * progress, false, track)
        withSave {
            translate(x, y)
            scale(r, r)
            drawPath(Path().apply {
                moveTo(.01f, -.58f)
                cubicTo(-.8f, -.53f, -.8f, .61f, .01f, .61f)
                quadTo(.46f, .6f, .58f, .12f)
                cubicTo(.12f, .34f, -.29f, -.14f, .01f, -.58f)
            }, paint(gold))
            spark(.34f, -.32f, .22f, 0xfffff6d8)
        }
    }

    private fun Canvas.night(w: Float, h: Float) {
        val wide = w > h * 1.48f
        val tall = h > w * 1.22f
        val unit = min(w / if (wide) 2f else 1f, h)
        val sky = if (dark) gradient(.32f*w, h, 0xff1c1a44, 0xff3f387d, 0xff695c9d)
            else gradient(.32f*w, h, 0xff342768, 0xff6552b6, 0xffaa8cda)
        drawRect(0f, 0f, w, h, sky)
        val random = Random(47)
        repeat(56) {
            val x = random.nextFloat() * w
            val y = random.nextFloat() * h * .84f
            if ((wide && x > w*.6f) || (!wide && y < h*.46f) || x > w*.91f)
                drawCircle(x, y, .3f + random.nextFloat()*.65f, paint(0x9adddcff))
        }
        val cx = if (wide) w*.77f else w*.5f
        val cy = h * when { wide -> .41f; tall -> .255f; else -> .258f }
        val r = unit * when { wide -> .265f; tall -> .246f; else -> .174f }
        moon(cx, cy, r)
        spark(cx-r*1.52f, cy-r*.29f, unit*.041f, gold)
        spark(cx+r*1.45f, cy+r*.47f, unit*.035f, white)
        spark(cx+r*1.24f, cy-r*.84f, unit*.026f, gold)
        // Distant ridges and a pine silhouette frame the lower edge.
        fun ridge(left: Float, valley: Float, right: Float, color: Long) {
            drawPath(Path().apply {
                moveTo(0f, h*left)
                cubicTo(.3f*w, h*(left+.07f), .38f*w, h*valley, .6f*w, h*(valley-.03f))
                cubicTo(.8f*w, h*(valley-.1f), .93f*w, h*right, w, h*(right-.06f))
                lineTo(w, h)
                lineTo(0f, h)
                close()
            }, paint(color))
        }
        ridge(.80f, .99f, if (wide) .65f else .80f, 0x888c7ed2)
        ridge(.88f, 1.02f, if (wide) .78f else .85f, 0xff52468e)
        ridge(.92f, 1.08f, if (wide) .86f else .91f, 0xff2d275b)
        repeat(28) { i ->
            val t = i / 27f
            val x = w*(1f - t * if (wide) .42f else .33f)
            val y = h*((if (wide) .827f else .87f) + t*.23f)
            val s = unit * (.038f + .12f*random.nextFloat()) * (1f-t*.6f)
            drawPath(Path().apply {
                moveTo(x, y-s)
                lineTo(x-s*.32f, y+s*.1f)
                lineTo(x+s*.32f, y+s*.1f)
                close()
            }, paint(0xff2d275b))
        }
        if (wide && h < 94f) {
            val x = w*.08f
            label(total, x, h*.33f, h*.31f, w*.50f, totalColor, true, Paint.Align.LEFT)
            label(goal, x, h*.66f, h*.18f, w*.50f, white, align = Paint.Align.LEFT)
        } else if (wide) {
            val x = minOf(w*.085f, 24f)
            label(context.getString(R.string.widget_today), x, h*.235f, unit*.102f, w*.52f, 0xffefeaff, align = Paint.Align.LEFT)
            label(total, x, h*.482f, unit*.218f, w*.52f, totalColor, true, Paint.Align.LEFT)
            label(goal, x, h*.71f, unit*.101f, w*.52f, white, align = Paint.Align.LEFT)
        } else if (tall) {
            label(context.getString(R.string.widget_today), w*.5f, h*.495f, unit*.105f, w*.86f, 0xffeeeaff)
            label(total, w*.5f, h*.616f, unit*.18f, w*.88f, totalColor, true)
            label(goal, w*.5f, h*.74f, unit*.101f, w*.8f, white)
        } else {
            label(total, w*.5f, h*.576f, unit*.171f, w*.86f, totalColor, true)
            label(goal, w*.5f, h*.766f, unit*.09f, w*.82f, white)
        }
    }

    private fun Canvas.weekly(w: Float, h: Float) {
        val bg = if (dark) gradient(w, h, 0xff29233f, 0xff201e38)
            else gradient(w, h, 0xfffcfaff, 0xffeae5ff)
        drawRect(0f, 0f, w, h, bg)
        val unit = minOf(h, w*.58f, 190f)
        val edge = minOf(w*.067f, 22f)
        val accent = if (dark) 0xffcabaff else 0xff6151b1
        val header = h*.17f
        if (w < 200f) {
            label(mean, w*.5f, header, unit*.185f, w*.86f, ink, true)
        } else {
            spark(edge+unit*.046f, header, unit*.074f, accent)
            label(context.getString(R.string.widget_mean), edge+unit*.145f, header,
                maxOf(10f, unit*.102f), w*.33f, muted, align = Paint.Align.LEFT)
            label(mean, w-edge, header, unit*.17f, w*.43f, ink, true, Paint.Align.RIGHT)
        }
        val peak = week.days.filter { it.recorded }.maxOfOrNull { max(it.total, it.goal) } ?: 8 * HOUR
        val stride = (w-edge*1.55f)/7
        val top = h*.34f
        val base = h*.757f
        val bw = minOf(unit*.118f, stride*.49f)
        week.days.forEachIndexed { index, item ->
            val x = .775f*edge + (index+.5f)*stride
            val isToday = item.day == today.day
            val text = item.day.dayOfWeek.getDisplayName(if (w < 218f) TextStyle.NARROW else TextStyle.SHORT, locale).trimEnd('.')
                .replaceFirstChar { it.titlecase(locale) }
            val track = if (dark) 0xff443c61 else 0xffdcd6f1
            drawRoundRect(x-bw/2, top, x+bw/2, base, bw/2, bw/2, paint(track))
            item.rating?.let { rating ->
                val fill = SleepColors.chart(dark)[rating]
                val height = maxOf(3f, (base-top)*item.total/peak)
                drawRoundRect(x-bw/2, base-height, x+bw/2, base, bw/2, bw/2, paint(fill))
                val y = base - (base-top)*item.goal/peak
                val dash = paint(if (dark) 0xffeee8ff else 0xff655e79).apply {
                    strokeWidth = 1.5f
                    pathEffect = DashPathEffect(floatArrayOf(bw*.22f, bw*.17f), 0f)
                }
                drawLine(x-bw*.7f, y, x+bw*.7f, y, dash)
            }
            if (isToday) drawRoundRect(x-stride*.42f, h*.806f, x+stride*.42f, h*.954f, 24f, 24f, paint(accent))
            val color = if (isToday) (if (dark) 0xff25213e else white) else muted
            label(text, x, h*.878f, maxOf(minOf(10f, h*.12f), unit*.084f), stride*.72f, color, isToday)
        }
    }
}
