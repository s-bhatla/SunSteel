package com.sunsteel.app

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ReplacementSpan
import android.view.View
import android.widget.FrameLayout
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * [outline] bounds controls and meets 3:1 against ground, surface and raised fills.
 * [divider] separates list rows and stays quiet. [accent] is the action hue tuned for small text.
 * [cardio] is a solar amber that marks cardio in the consistency calendar, beside the red-orange of workouts.
 * [shake] outlines protein shake days there: the light steel of the brand mark in Ember Steel, a pale rose steel in
 * Red Oxide, so it sits in each palette's own neutral family instead of adding a hue.
 */
internal data class Palette(
    val ground: Int,
    val surface: Int,
    val raised: Int,
    val outline: Int,
    val divider: Int,
    val text: Int,
    val secondary: Int,
    val primary: Int,
    val onPrimary: Int,
    val accent: Int,
    val error: Int,
    val cardio: Int,
    val shake: Int,
) {
    fun shape(color: Int, radius: Float, stroke: Int = Color.TRANSPARENT, strokeWidth: Int = 1) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius
            if (stroke != Color.TRANSPARENT) setStroke(strokeWidth, stroke)
        }

    fun touch(color: Int, radius: Float, stroke: Int = Color.TRANSPARENT, strokeWidth: Int = 1) =
        RippleDrawable(
            ColorStateList.valueOf(Color.argb(48, 255, 244, 234)),
            shape(color, radius, stroke, strokeWidth),
            shape(Color.WHITE, radius)
        )

    /** Primary at low alpha over the ground: selected states and active indicators. */
    val tint get() = (primary and 0xffffff) or 0x33000000

    companion object {
        private fun hex(value: String) = Color.parseColor(value)
        val ember = Palette(hex("#141619"), hex("#1C2024"), hex("#282D33"), hex("#707881"), hex("#3A4047"),
            hex("#F8F1EC"), hex("#C6C7C9"), hex("#E34F44"), hex("#25110D"), hex("#F0776C"), hex("#FFB4A6"), hex("#E9A84B"), hex("#BCC4CC"))
        val oxide = Palette(hex("#171313"), hex("#241B1A"), hex("#332322"), hex("#92695F"), hex("#4A3532"),
            hex("#FFF1EC"), hex("#D6B7B1"), hex("#FF796C"), hex("#280E0B"), hex("#FF796C"), hex("#FFB5AD"), hex("#F0B866"), hex("#D9C0B8"))
    }
}

internal fun Context.dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
internal fun Context.dp(value: Float) = value * resources.displayMetrics.density

/** Barlow weights: 400 body, 500 labels and controls, 600 headings. The resources cache loaded fonts. */
internal fun Context.barlow(weight: Int = 400): android.graphics.Typeface = resources.getFont(when {
    weight >= 600 -> R.font.barlow_semibold
    weight >= 500 -> R.font.barlow_medium
    else -> R.font.barlow_regular
})
internal fun quantity(count: Int, noun: String) = "$count $noun" + if (count == 1) "" else "s"
internal fun decimal(value: Double): String = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2 }.format(value)
/** Body weight as a scale reads it, always with a decimal: "77.0 kg", "76.85 kg". */
internal fun bodyWeight(kg: Double): String =
    NumberFormat.getNumberInstance().apply { minimumFractionDigits = 1; maximumFractionDigits = 2 }.format(kg) + " kg"
internal fun day(value: Long): String = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(value))
internal fun shortDay(value: Long): String = DateFormat.getDateInstance(DateFormat.SHORT).format(Date(value))
internal fun clock(value: Long): String = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(value))
internal fun dayMonth(value: Long, withYear: Boolean = false): String {
    val skeleton = if (withYear) "MMMyyyy" else "dMMM"
    val pattern = android.text.format.DateFormat.getBestDateTimePattern(Locale.getDefault(), skeleton)
    return java.text.SimpleDateFormat(pattern, Locale.getDefault()).format(Date(value))
}
/** "21 Nov" this year, "21 Nov 2025" otherwise, in the locale's order. */
internal fun calendarDay(value: Long): String {
    val year = { at: Long -> java.util.Calendar.getInstance().apply { timeInMillis = at }.get(java.util.Calendar.YEAR) }
    val skeleton = if (year(value) == year(System.currentTimeMillis())) "dMMM" else "dMMMyyyy"
    val pattern = android.text.format.DateFormat.getBestDateTimePattern(Locale.getDefault(), skeleton)
    return java.text.SimpleDateFormat(pattern, Locale.getDefault()).format(Date(value))
}
internal fun elapsed(value: Double): String {
    val seconds = value.roundToInt().coerceAtLeast(0)
    val rest = (seconds % 60).toString().padStart(2, '0')
    val minutes = seconds / 60
    return if (minutes > 59) "${minutes / 60}:${(minutes % 60).toString().padStart(2, '0')}:$rest"
    else "$minutes:$rest"
}

/** Set as performed: "40 kg × 8", "40 kg · 1:30", "12 reps", "1:30". */
internal fun setLabel(weightKg: Double?, reps: Int?, seconds: Double?): String {
    val weight = weightKg?.takeIf { it > 0 }
    return when {
        seconds != null && weight != null -> "${decimal(weight)} kg · ${elapsed(seconds)}"
        seconds != null -> elapsed(seconds)
        weight != null -> "${decimal(weight)} kg × ${reps ?: 0}"
        else -> quantity(reps ?: 0, "rep")
    }
}

internal fun valueLabel(value: Double, unit: String) = when (unit) {
    "min/km" -> elapsed(value * 60)
    "sec", "s" -> elapsed(value)
    else -> decimal(value)
}

/** Draws a drawable centered on the text's x-height band, independent of API-level ImageSpan alignment. */
private class CenteredIcon(private val drawable: Drawable, private val gap: Int) : ReplacementSpan() {
    override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
        if (fm != null) {
            val metrics = paint.fontMetricsInt
            fm.ascent = metrics.ascent
            fm.descent = metrics.descent
            fm.top = metrics.top
            fm.bottom = metrics.bottom
        }
        return drawable.bounds.width() + gap * 2
    }

    override fun draw(canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
        val metrics = paint.fontMetricsInt
        val center = y + (metrics.descent + metrics.ascent) / 2f
        canvas.save()
        canvas.translate(x + gap, center - drawable.bounds.height() / 2f)
        drawable.draw(canvas)
        canvas.restore()
    }
}

private fun SpannableStringBuilder.icon(drawable: Drawable, gap: Int) {
    val start = length
    append("\u200B")
    setSpan(CenteredIcon(drawable, gap), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
}

/**
 * Exercise order drawn as a sequence: "Squat → Deadlift → ●". The dot stands for the current exercise.
 * Long chains keep the last three steps.
 */
internal fun Context.orderText(order: List<String>, colors: Palette, textSizeSp: Float, withCurrent: Boolean = true): CharSequence {
    val builder = SpannableStringBuilder()
    if (order.isEmpty()) return builder.append("First exercise")
    val size = dp(textSizeSp).roundToInt()
    val gap = dp(3)
    fun arrow() = getDrawable(R.drawable.ic_order_next)!!.mutate().apply {
        setTint(colors.secondary)
        setBounds(0, 0, size, size)
    }
    val shown = order.takeLast(3)
    if (shown.size < order.size) {
        builder.append("…")
        builder.icon(arrow(), gap)
    }
    shown.forEachIndexed { index, name ->
        if (index > 0) builder.icon(arrow(), gap)
        builder.append(name)
    }
    if (withCurrent) {
        builder.icon(arrow(), gap)
        val dot = (size * .5f).roundToInt()
        builder.icon(GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(colors.accent)
            setBounds(0, 0, dot, dot)
        }, gap)
    }
    return builder
}

internal fun orderDescription(order: List<String>) =
    if (order.isEmpty()) "First exercise" else "After " + order.joinToString(", then ")

/** Series marker shapes, so lines stay distinguishable without color. */
internal class MarkerDrawable(private val color: Int, private val shape: Int, private val sizePx: Int) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    override fun draw(canvas: Canvas) {
        paint.color = color
        drawMarker(canvas, paint, shape, bounds.exactCenterX(), bounds.exactCenterY(), bounds.width() / 2f)
    }

    override fun getIntrinsicWidth() = sizePx
    override fun getIntrinsicHeight() = sizePx
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

internal fun drawMarker(canvas: Canvas, paint: Paint, shape: Int, x: Float, y: Float, radius: Float) {
    when (shape % 4) {
        0 -> canvas.drawCircle(x, y, radius, paint)
        1 -> canvas.drawRect(x - radius * .85f, y - radius * .85f, x + radius * .85f, y + radius * .85f, paint)
        2 -> canvas.drawPath(Path().apply {
            moveTo(x, y - radius * 1.1f)
            lineTo(x + radius, y + radius * .8f)
            lineTo(x - radius, y + radius * .8f)
            close()
        }, paint)
        else -> canvas.drawPath(Path().apply {
            moveTo(x, y - radius * 1.15f)
            lineTo(x + radius, y)
            lineTo(x, y + radius * 1.15f)
            lineTo(x - radius, y)
            close()
        }, paint)
    }
}

internal class SolarMark(context: Context, private val colors: Palette) : View(context) {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sun = RectF(7f, 5f, 21f, 19f)

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onDraw(canvas: Canvas) {
        canvas.save()
        canvas.scale(width / 28f, height / 28f)
        ink.color = colors.primary
        ink.style = Paint.Style.FILL
        canvas.drawArc(sun, 180f, 180f, true, ink)
        ink.color = Color.rgb(188, 196, 204)
        canvas.drawRoundRect(2f, 12f, 26f, 14.5f, 1.25f, 1.25f, ink)
        canvas.drawRoundRect(4.5f, 8.5f, 7.75f, 18f, 1.2f, 1.2f, ink)
        canvas.drawRoundRect(20.25f, 8.5f, 23.5f, 18f, 1.2f, 1.2f, ink)
        canvas.restore()
    }
}

internal class SolarDial(context: Context, private val colors: Palette) : FrameLayout(context) {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)

    init { setWillNotDraw(false) }

    override fun onDraw(canvas: Canvas) {
        val centerX = width * .82f
        val centerY = height * .93f
        val radius = max(height * .9f, width * .26f)
        ink.style = Paint.Style.FILL
        ink.shader = RadialGradient(centerX, centerY, radius * 1.25f,
            intArrayOf((colors.primary and 0xffffff) or 0x38000000, Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), ink)
        ink.shader = null
        ink.color = (colors.primary and 0xffffff) or 0x57000000
        ink.strokeWidth = context.dp(1f)
        ink.style = Paint.Style.STROKE
        for (ring in 2..7) canvas.drawCircle(centerX, centerY, radius * ring / 8, ink)
        canvas.save()
        canvas.rotate(-12f, centerX, centerY)
        for (mark in 0 until 48) {
            val markLength = context.dp(if (mark % 6 == 0) 10f else 5f)
            canvas.drawLine(centerX, centerY - radius, centerX, centerY - radius + markLength, ink)
            canvas.rotate(7.5f, centerX, centerY)
        }
        canvas.restore()
    }
}
