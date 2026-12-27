package dev.skyline.weather

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Widgets are drawn as one picture, because Android's widget layouts can't do this design.
 * The words in the picture are repeated by [describeWidget] for screen readers.
 */
fun drawWidget(context: Context, kind: WidgetKind, data: WidgetData, widthDp: Int, heightDp: Int): Bitmap {
    // Android refuses very large widget pictures.
    val density = minOf(context.resources.displayMetrics.density, sqrt(3_000_000f / (widthDp * heightDp)))
    val bitmap = Bitmap.createBitmap((widthDp * density).roundToInt().coerceAtLeast(1), (heightDp * density).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    val unit = density * minOf(widthDp.toFloat() / kind.w, heightDp.toFloat() / kind.h)
    val size = Size(bitmap.width.toFloat(), bitmap.height.toFloat())
    CanvasDrawScope().draw(Density(unit), LayoutDirection.Ltr, Canvas(bitmap.asImageBitmap()), size) {
        clipPath(Path().apply { addRoundRect(RoundRect(Rect(Offset.Zero, size), CornerRadius(24 * unit))) }) { Art(context, this, data).paint(kind) }
    }
    return bitmap
}

private val black: Typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
private val bold: Typeface = Typeface.create("sans-serif", Typeface.BOLD)
private val plain: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)

/** Positions are in units of the widget's smallest layout; [w] and [h] are at least that big. */
private class Art(private val context: Context, private val on: DrawScope, private val d: WidgetData) {
    private val u = on.density
    private val w = on.size.width / u
    private val h = on.size.height / u
    private val f = d.forecast
    private val warning = d.warnings.firstOrNull()

    fun paint(kind: WidgetKind) = when {
        kind == WidgetKind.STRIP && (warning != null || f != null) -> strip()
        kind.showsWarnings && warning != null -> warned(warning, wide = kind == WidgetKind.KEITH)
        kind == WidgetKind.AIR && d.air != null -> air(d.air)
        kind == WidgetKind.AIR || f == null -> empty(kind)
        kind == WidgetKind.KEITH -> keith(f)
        kind == WidgetKind.WEEK -> week(f)
        kind == WidgetKind.RAIN -> rain(f)
        else -> bird(f)
    }

    private fun fill(c: Color) = on.drawRect(c)
    private fun box(c: Color, x: Float, y: Float, bw: Float, bh: Float, r: Float = 0f) = on.drawRoundRect(c, Offset(x * u, y * u), Size(bw * u, bh * u), CornerRadius(r * u))
    private fun picture(id: Int, x: Float, y: Float, s: Float) = context.getDrawable(id)!!.run {
        setBounds((x * u).roundToInt(), (y * u).roundToInt(), ((x + s) * u).roundToInt(), ((y + s) * u).roundToInt())
        draw(on.drawContext.canvas.nativeCanvas)
    }

    private fun layout(t: String, width: Float, height: Float, size: Float, face: Typeface, c: Color, lines: Int, centred: Boolean): StaticLayout {
        var s = size
        while (true) {
            val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply { textSize = s * u; typeface = face; color = c.toArgb() }
            val made = StaticLayout.Builder.obtain(t, 0, t.length, paint, (width * u).roundToInt()).setIncludePad(false).setMaxLines(lines).setEllipsize(TextUtils.TruncateAt.END)
                .setAlignment(if (centred) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL).build()
            // Shrink a little before cutting anything short.
            val cut = made.lineCount > 0 && made.getEllipsisCount(made.lineCount - 1) > 0
            if (s <= size * 0.72f || !cut && made.height <= height * u) return made
            s -= 0.5f
        }
    }

    private fun place(made: StaticLayout, x: Float, y: Float) = on.drawContext.canvas.nativeCanvas.run { save(); translate(x * u, y * u); made.draw(this); restore() }
    private fun text(t: String, x: Float, y: Float, width: Float, size: Float, face: Typeface = plain, c: Color = Ink, lines: Int = 1, height: Float = 999f, centred: Boolean = false) =
        place(layout(t, width, height, size, face, c, lines, centred), x, y)

    private fun harbour(wall: Float) {
        fill(skyColour(f?.code ?: 3, f?.hours?.first()?.isDay ?: true))
        on.wave((h - 58) * u, u, Sea); on.wave((h - 30) * u, u, Deep)
        box(Ink, wall, h - 26, w - wall, 26f)
    }

    private fun keith(f: Forecast) {
        harbour(w - 152)
        text(f.degrees(), 16f, 4f, 104f, 66f, black)
        val today = f.days.firstOrNull()?.takeIf { it.date == f.now.toLocalDate() }
        val last = if (d.old) "Updated ${f.updated.format(clock)}" else today?.let { "${it.low.roundToInt()}° to ${it.high.roundToInt()}°" }.orEmpty()
        text(d.place!!.label, 122f, 12f, w - 122 - 110, 15f, bold)
        text(describe(f.code, f.hours.first().isDay), 122f, 31f, w - 122 - 110, 14f)
        text(last, 122f, 49f, w - 122 - 110, 14f)
        keithSays(d)?.let {
            val made = layout(it, 152f, h - 12 - 80 - 18, 15f, bold, Ink, 5, false)
            val tall = made.height / u
            box(Color.White, 14f, h - 12 - tall - 18, 178f, tall + 18, 15f)
            place(made, 27f, h - 12 - tall - 9)
        }
        picture(R.drawable.gull, w - 136, h - 147, 128f)
    }

    private fun bird(f: Forecast) {
        harbour(30f)
        text(f.degrees(), 14f, 5f, 110f, 48f, black)
        picture(R.drawable.gull, w - 120, h - 137, 118f)
    }

    /** Amber and red send Keith inside; for yellow he stays out but says nothing. */
    private fun warned(top: Warning, wide: Boolean) {
        harbour(if (wide) w - 152 else 30f)
        val inner = w - 28 - 28
        val made = layout(top.title, inner, 48f, if (wide) 18f else 16f, bold, Ink, if (wide) 1 else 2, false)
        val when_ = layout(d.period(top), inner, 40f, if (wide) 14f else 13f, plain, Ink, if (wide) 1 else 2, false)
        val tall = (made.height + when_.height) / u
        box(levelColour(top.level), 14f, 14f, w - 28, tall + 22, 14f)
        place(made, 28f, 24f); place(when_, 28f, 24f + made.height / u + 2)
        val s = if (wide) 92f else 74f
        // On a small widget the warning needs the room more than he does.
        if (top.level < 3 && (wide || h - 23 - s > tall + 40)) picture(R.drawable.gull, w - s - 6, h - 23 - s * 0.95f, s)
        f?.let { text(if (wide) "${it.degrees()} in ${d.place!!.label}" else it.degrees(), 16f, h - 25, if (wide) w - 180 else 60f, 15f, bold, Color.White) }
    }

    private fun strip() {
        val mid = h / 2
        fill(if (warning != null) levelColour(warning.level) else Ink)
        val c = if (warning != null) Ink else Color.White
        if (warning == null) {
            val circle = Path().apply { addOval(Rect(Offset(40 * u, mid * u), 28 * u)) }
            // The icon's picture is 108 units across, of which launchers show the middle 72.
            on.clipPath(circle) { box(Overcast, 12f, mid - 28, 56f, 56f); picture(R.drawable.ic_foreground, 40f - 42, mid - 42, 84f) }
        } else picture(R.drawable.ic_warning_ink, 20f, mid - 20, 40f)
        var x = 80f
        if (f != null) { text(f.degrees(), x, mid - 23, 84f, 38f, black, c); x += 88 }
        val first = warning?.title ?: f!!.rainLine() ?: describe(f!!.code, f.hours.first().isDay)
        val second = if (warning != null) d.period(warning) else d.place!!.label + if (d.old) ", updated ${f!!.updated.format(clock)}" else ", gusts ${f!!.gust.roundToInt()} mph"
        val a = layout(first, w - x - 14, 40f, 15f, bold, c, 2, false)
        val b = layout(second, w - x - 14, 34f, 14f, plain, if (warning != null) Ink else Color(0xFFC4D5DB), if (a.lineCount > 1) 1 else 2, false)
        val top = mid - (a.height + b.height) / u / 2
        place(a, x, top); place(b, x, top + a.height / u)
    }

    private fun week(f: Forecast) {
        fill(Color.White)
        val y = (h - 84) / 2
        val each = (w - 20) / f.days.size
        f.days.forEachIndexed { i, day ->
            val x = 10 + i * each
            text(day.date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.UK).take(3), x, y + 7, each, 14f, bold, centred = true)
            text("${day.high.roundToInt()}°", x, y + 23, each, 20f, black, centred = true)
            text("${day.low.roundToInt()}°", x, y + 47, each, 14f, c = Muted, centred = true)
            box(if (day.rainMm >= 1) Sea else Color(0xFFD5E2E6), x + each / 2 - 12, y + 69, 24f, 6f, 3f)
        }
    }

    private fun rain(f: Forecast) {
        fill(Color.White)
        val (label, big) = f.rainFigure()
        text(d.place!!.label, 14f, 10f, w - 28, 14f, bold)
        text(label, 14f, 28f, w - 28, 14f, c = Muted)
        text(big, 14f, 44f, w - 28, 34f, black)
        if (f.rain.size < 8) return
        val base = h - 30
        val room = base - 92
        val most = maxOf(f.rain.maxOf { it.mm }, 1.0)
        val step = (w - 28 + 4) / 8
        f.rain.forEachIndexed { i, r -> val b = (r.mm / most * room).toFloat().coerceAtLeast(2f); box(if (r.mm > 0) Sea else Line, 14 + i * step, base - b, step - 4, b, 2f) }
        box(Ink, 14f, base, w - 28, 2f)
        text(f.rain.first().start.format(clock), 14f, base + 5, 60f, 13f, c = Muted)
        text(f.rain.last().start.plusMinutes(15).format(clock), w - 14 - 38, base + 5, 40f, 13f, c = Muted)
    }

    private fun air(a: Air) {
        val now = band(a.index)
        fill(now.wash())
        text("Air in ${d.place!!.label}", 14f, 11f, w - 28, 14f)
        text("${a.index}", 14f, 24f, 130f, 78f, black)
        text(now.label.replaceFirstChar { it.uppercase() }, 14f, h - 37, if (a.index < SERIOUS_AIR) 82f else w - 28, 18f, black)
        if (a.index < SERIOUS_AIR) picture(R.drawable.gull, w - 86, h - 86, 90f)
    }

    private fun empty(kind: WidgetKind) {
        fill(Mist)
        text(nothing(kind, d), 16f, 14f, w - 32, 15f, bold, lines = 3, height = h - 24)
        if (h > 120) picture(R.drawable.gull, w - 100, h - 100, 96f)
    }
}

private fun Forecast.degrees() = "${temp.roundToInt()}°"
private fun Forecast.snowing() = isSnow(code) || hours.take(2).any { isSnow(it.code) }

/** An old forecast can run out part-way through the two hours, and then there's no saying what follows. */
private fun Forecast.rainLine() = if (rain.size < 8) null else rainHeadline(rain, snowing())

fun Forecast.rainFigure(): Pair<String, String> {
    val word = if (snowing()) "Snow" else "Rain"
    if (rain.size < 8) return "Next 2 hours" to "No data"
    val change = rainChange(rain)
    val wet = rain.first().isWet
    return when {
        change != null -> (if (wet) "$word easing around" else "$word likely around") to change.format(clock)
        wet -> "Next 2 hours" to word
        else -> "Next 2 hours" to "Dry"
    }
}

/** Null when he should keep quiet. He never jokes when a warning could be out that this phone hasn't heard about. */
fun keithSays(d: WidgetData): String? {
    val f = d.forecast ?: return null
    if (d.warnings.isNotEmpty()) return null
    return todayLines(f).say(if (d.warningsKnown || d.mood == Mood.SILENT) d.mood else Mood.POLITE, f.now.dayOfYear + f.now.hour)
}

private fun WidgetData.period(top: Warning) = top.period(nowMs) + if (warnings.size > 1) ", ${warnings.size - 1} more" else ""

private fun nothing(kind: WidgetKind, d: WidgetData) = when {
    d.place == null -> "Tap to choose a place"
    kind == WidgetKind.AIR -> "No air reading for ${d.place.label}"
    else -> "No forecast for ${d.place.label}"
}

fun describeWidget(kind: WidgetKind, d: WidgetData): String {
    val f = d.forecast
    val now = f?.let { "${d.place!!.label}, ${it.temp.roundToInt()} degrees, ${describe(it.code, it.hours.first().isDay).lowercase()}" + if (d.old) ", updated ${it.updated.format(clock)}" else "" }
    val top = d.warnings.firstOrNull()
    return when {
        kind.showsWarnings && top != null -> listOfNotNull("${top.title}. ${d.period(top)}", now).joinToString(". ")
        kind == WidgetKind.AIR && d.air != null -> "Air in ${d.place!!.label}: pollution is ${band(d.air.index).label}, level ${d.air.index} out of 10"
        kind == WidgetKind.AIR || f == null -> nothing(kind, d)
        kind == WidgetKind.WEEK -> d.place!!.label + ". " + f.days.joinToString("; ") {
            "${it.date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.UK)}, ${describe(it.code).lowercase()}, high ${it.high.roundToInt()}, low ${it.low.roundToInt()}, rain %.0f millimetres".format(it.rainMm)
        }
        kind == WidgetKind.RAIN -> "${d.place!!.label}. " + (f.rainLine() ?: "No short-term rain data")
        kind == WidgetKind.STRIP -> listOfNotNull(now, f.rainLine(), "gusts ${f.gust.roundToInt()} miles per hour").joinToString(". ")
        kind == WidgetKind.KEITH -> listOfNotNull(now, keithSays(d)?.let { "Keith says: $it" }).joinToString(". ")
        else -> now!!
    }
}
