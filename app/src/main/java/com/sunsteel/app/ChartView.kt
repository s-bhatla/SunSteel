package com.sunsteel.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Bundle
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import java.util.Calendar

/**
 * Visible time span after a pinch by [factor]: no narrower than three days (or 1/60 of the history), no wider than the
 * whole history. A short history, such as a single point padded to two days, is already narrower than that floor.
 */
internal fun zoomedSpan(current: Double, factor: Float, full: Double, day: Double): Double {
    val minSpan = max(day * 3, full / 60).coerceAtMost(full)
    return (current / factor).coerceIn(minSpan, full)
}

/** Second-based gridline steps for hold times and pace. */
private val TIME_STEPS = listOf(1.0, 2.0, 5.0, 10.0, 15.0, 30.0, 60.0, 120.0, 300.0, 600.0, 900.0, 1800.0, 3600.0)

/**
 * Value axis as (low, high, step): 4–6 readable lines in 1, 2, 2.5 or 5 × 10ⁿ steps. Times step in whole seconds or
 * minutes; counts (reps, effort, index) never step below 1. The ends snap to gridlines at least half a step beyond the
 * data, so the lowest and highest points never sit on the plot's edges. An axis of non-negative data never goes below 0.
 */
internal fun valueAxis(minValue: Double, maxValue: Double, unit: String): Triple<Double, Double, Double> {
    val whole = unit in listOf("reps", "/10", "index")
    // A single value (or a flat line) gets a band around it, so it sits mid-plot between labelled lines.
    val flat = maxValue - minValue <= 0
    val spread = if (flat) max(if (whole) 4.0 else 1.0, abs(maxValue) * .2) else maxValue - minValue
    val roughStep = spread / 4
    val step = when (unit) {
        "sec", "s" -> TIME_STEPS.firstOrNull { it >= roughStep } ?: (ceil(roughStep / 3600) * 3600)
        "min/km" -> TIME_STEPS.map { it / 60 }.firstOrNull { it >= roughStep } ?: ceil(roughStep)
        else -> {
            val magnitude = 10.0.pow(floor(log10(roughStep)))
            val nice = (if (whole) listOf(1.0, 2.0, 5.0, 10.0) else listOf(1.0, 2.0, 2.5, 5.0, 10.0)).map { it * magnitude }.first { it >= roughStep }
            if (whole) max(1.0, nice) else nice
        }
    }
    val room = if (flat) spread / 2 else step / 2
    var low = floor((minValue - room) / step) * step
    val high = ceil((maxValue + room) / step) * step
    if (minValue >= 0 && low < 0) low = 0.0
    return Triple(low, high, step)
}

/** Text shown when a point is selected. [action] labels the tap target that opens the source record. */
internal data class Callout(val title: String, val lines: List<String>, val action: String?)

/**
 * Line chart with tap-to-inspect points, pinch zoom and pan on the time axis, and double-tap reset.
 * Each visible point is also exposed to TalkBack as a virtual view.
 */
internal class TrainingChart(
    context: Context,
    private val palette: Palette,
    private val progress: Progress,
    private val seriesColors: List<Int>,
    private val describe: (Series, Point) -> Callout,
    private val onOpen: (Series, Point) -> Unit,
) : View(context) {
    private data class Target(val series: Int, val point: Point, val x: Float, val y: Float)

    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hidden = mutableSetOf<String>()
    private val day = 86_400_000.0
    private val fullStart: Double
    private val fullEnd: Double
    private var viewStart: Double
    private var viewEnd: Double
    private var selected: Pair<Int, Point>? = null
    private var calloutBox: RectF? = null
    private var targets = emptyList<Target>()
    private var focusedTarget = NO_TARGET
    private var hoveredTarget = NO_TARGET
    private val invertY = progress.metric == "pace"
    /** Unit that picks the axis steps and label format; a health metric's free-text unit ("s", "reps") must not switch to times or counts. */
    private val scaleUnit = if (progress.metric == METRIC) "" else progress.unit

    /** Called when gestures change the visible range, so range controls can drop their selection. */
    var onViewportChanged: (() -> Unit)? = null

    /** Called when a double-tap restores the full range. */
    var onReset: (() -> Unit)? = null

    init {
        val times = progress.series.flatMap { it.points }.map { it.at.toDouble() }
        val first = times.minOrNull() ?: 0.0
        val last = times.maxOrNull() ?: 0.0
        val pad = if (last - first < day) day else (last - first) * .04
        fullStart = first - pad
        fullEnd = last + pad
        viewStart = fullStart
        viewEnd = fullEnd
        isFocusable = true
        contentDescription = "Progress chart. Tap a point for details. Pinch to zoom, double-tap to reset."
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun changeVisibility(id: String, isVisible: Boolean) {
        if (isVisible) hidden.remove(id) else hidden.add(id)
        val current = selected
        if (current != null && progress.series[current.first].id in hidden) selected = null
        invalidate()
    }

    /** Shows the last [days] days, or everything when null. */
    fun showRange(days: Int?) {
        viewEnd = fullEnd
        viewStart = if (days == null) fullStart else max(fullStart, fullEnd - days * day)
        invalidate()
    }

    fun select(series: Series, point: Point) {
        val index = progress.series.indexOf(series)
        if (index < 0) return
        if (point.at < viewStart || point.at > viewEnd) {
            val span = viewEnd - viewStart
            viewStart = max(fullStart, point.at - span / 2)
            viewEnd = min(fullEnd, viewStart + span)
            viewStart = viewEnd - span
            onViewportChanged?.invoke()
        }
        selected = index to point
        announceForAccessibility(describe(series, point).let { (listOf(it.title) + it.lines).joinToString(", ") })
        invalidate()
    }

    private val scaler = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val factor = if (detector.previousSpanX > 0) detector.currentSpanX / detector.previousSpanX else detector.scaleFactor
            if (factor <= 0f || !factor.isFinite()) return true
            val span = zoomedSpan(viewEnd - viewStart, factor, fullEnd - fullStart, day)
            val focus = timeAt(detector.focusX)
            val ratio = (focus - viewStart) / (viewEnd - viewStart)
            setViewport(focus - span * ratio, span)
            return true
        }
    })

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(event: MotionEvent) = true

        override fun onSingleTapConfirmed(event: MotionEvent): Boolean {
            val box = calloutBox
            val current = selected
            if (box != null && current != null && box.contains(event.x, event.y)) {
                if (describe(progress.series[current.first], current.second).action != null) {
                    playSoundEffect(android.view.SoundEffectConstants.CLICK)
                    onOpen(progress.series[current.first], current.second)
                }
                return true
            }
            val hit = targets.minByOrNull { hypot(it.x - event.x, it.y - event.y) }
                ?.takeIf { hypot(it.x - event.x, it.y - event.y) <= context.dp(28f) }
            selected = hit?.let { it.series to it.point }
            hit?.let { announceForAccessibility(describeTarget(it)) }
            invalidate()
            return true
        }

        override fun onDoubleTap(event: MotionEvent): Boolean {
            if (viewStart == fullStart && viewEnd == fullEnd) return false
            showRange(null)
            onReset?.invoke()
            return true
        }

        override fun onScroll(start: MotionEvent?, event: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            val zoomed = viewEnd - viewStart < fullEnd - fullStart - 1
            if (!zoomed || abs(distanceX) < abs(distanceY)) return false
            parent?.requestDisallowInterceptTouchEvent(true)
            val perPixel = (viewEnd - viewStart) / plotWidth()
            setViewport(viewStart + distanceX * perPixel, viewEnd - viewStart)
            return true
        }
    })

    @Suppress("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_POINTER_DOWN -> parent?.requestDisallowInterceptTouchEvent(true)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> parent?.requestDisallowInterceptTouchEvent(false)
        }
        scaler.onTouchEvent(event)
        if (!scaler.isInProgress) gestures.onTouchEvent(event)
        return true
    }

    private fun setViewport(start: Double, span: Double) {
        viewStart = start.coerceIn(fullStart, fullEnd - span)
        viewEnd = viewStart + span
        onViewportChanged?.invoke()
        invalidate()
    }

    private var plotLeft = 0f
    private var plotRight = 0f

    private fun plotWidth() = max(1f, plotRight - plotLeft)
    private fun timeAt(x: Float) = viewStart + (x - plotLeft) / plotWidth() * (viewEnd - viewStart)

    override fun onDraw(canvas: Canvas) {
        val active = progress.series.withIndex().filterNot { it.value.id in hidden }
        val all = active.flatMap { it.value.points }
        if (all.isEmpty()) {
            targets = emptyList()
            textStyle(13f, palette.secondary)
            ink.textAlign = Paint.Align.CENTER
            canvas.drawText("Turn on a line below to see its points.", width / 2f, height / 2f, ink)
            return
        }
        val visible = all.filter { it.at >= viewStart && it.at <= viewEnd }.ifEmpty { all }
        val (low, high, step) = valueAxis(visible.minOf { it.value }, visible.maxOf { it.value }, scaleUnit)
        val ticks = generateSequence(low) { it + step }.takeWhile { it <= high + step / 2 }.toList()
        textStyle(AXIS_TEXT, palette.secondary)
        val labels = ticks.map { axisLabel(it, step) }
        plotLeft = labels.maxOf { ink.measureText(it) } + context.dp(10f)
        plotRight = width - context.dp(14f)
        val top = context.dp(30f)
        val bottom = height - context.dp(30f)
        fun x(at: Long) = (plotLeft + (at - viewStart) / (viewEnd - viewStart) * plotWidth()).toFloat()
        fun y(value: Double): Float {
            val share = ((value - low) / (high - low)).toFloat()
            return if (invertY) top + share * (bottom - top) else bottom - share * (bottom - top)
        }

        unitLabel()?.let { label ->
            textStyle(AXIS_TEXT, palette.secondary)
            ink.textAlign = Paint.Align.LEFT
            canvas.drawText(label, context.dp(4f), context.dp(14f), ink)
        }
        // Light hairline grid on both axes; the value axis' base (bottom, or top when flipped) is a stronger rule.
        val hairline = max(1f, context.dp(.75f))
        val dates = dateTicks()
        ink.style = Paint.Style.STROKE
        ink.strokeWidth = hairline
        ink.color = palette.divider
        dates.forEach { (at, _) -> canvas.drawLine(x(at), top, x(at), bottom, ink) }
        ticks.forEachIndexed { index, value ->
            ink.color = if (index == (if (invertY) ticks.lastIndex else 0)) axis else palette.divider
            canvas.drawLine(plotLeft, y(value), plotRight, y(value), ink)
        }
        textStyle(AXIS_TEXT, palette.secondary)
        ink.textAlign = Paint.Align.RIGHT
        val middle = (ink.descent() + ink.ascent()) / 2
        ticks.forEachIndexed { index, value -> canvas.drawText(labels[index], plotLeft - context.dp(6f), y(value) - middle, ink) }
        ink.textAlign = Paint.Align.CENTER
        dates.forEach { (at, label) ->
            val half = ink.measureText(label) / 2
            val px = x(at)
            if (px - half >= 0 && px + half <= width) canvas.drawText(label, px, bottom + context.dp(18f), ink)
        }

        val nextTargets = mutableListOf<Target>()
        val crowded = visible.size / active.size.coerceAtLeast(1) > plotWidth() / context.dp(14f)
        val markerRadius = context.dp(if (crowded) 2.5f else 4.5f)
        canvas.save()
        canvas.clipRect(plotLeft - context.dp(6f), top - context.dp(8f), plotRight + context.dp(8f), bottom + context.dp(8f))
        active.forEach { (index, series) ->
            val color = seriesColors[index % seriesColors.size]
            val sorted = series.points.sortedBy { it.at }
            val path = Path()
            sorted.forEachIndexed { position, point ->
                if (position == 0) path.moveTo(x(point.at), y(point.value)) else path.lineTo(x(point.at), y(point.value))
            }
            ink.color = color
            ink.strokeWidth = context.dp(2.25f)
            ink.style = Paint.Style.STROKE
            canvas.drawPath(path, ink)
            ink.style = Paint.Style.FILL
            sorted.forEach { point ->
                val px = x(point.at)
                val py = y(point.value)
                drawMarker(canvas, ink, index, px, py, markerRadius)
                if (px >= plotLeft - 1 && px <= plotRight + 1) nextTargets.add(Target(index, point, px, py))
            }
        }
        canvas.restore()
        targets = nextTargets

        val current = selected?.let { (series, point) -> targets.find { it.series == series && it.point == point } }
        calloutBox = null
        if (current != null) {
            ink.style = Paint.Style.STROKE
            ink.color = palette.outline
            ink.strokeWidth = context.dp(1f)
            canvas.drawLine(current.x, top, current.x, bottom, ink)
            ink.color = seriesColors[current.series % seriesColors.size]
            ink.strokeWidth = context.dp(2f)
            canvas.drawCircle(current.x, current.y, context.dp(9f), ink)
            drawCallout(canvas, current, top, bottom)
        }
        focusedTarget = focusedTarget.takeIf { it < targets.size } ?: NO_TARGET
    }

    private fun unitLabel() = when (progress.unit) {
        "kg" -> "kg"
        "km" -> "km"
        "reps" -> "reps"
        "min/km" -> if (invertY) "min/km · faster at top" else "min/km"
        "/10" -> "effort"
        "index" -> "first = 100"
        else -> progress.unit.takeIf { progress.metric == METRIC && it.isNotEmpty() }
    }

    private val dayFormat = java.text.SimpleDateFormat(
        android.text.format.DateFormat.getBestDateTimePattern(java.util.Locale.getDefault(), "dMMM"), java.util.Locale.getDefault())
    private val monthFormat = java.text.SimpleDateFormat(
        android.text.format.DateFormat.getBestDateTimePattern(java.util.Locale.getDefault(), "MMM"), java.util.Locale.getDefault())
    private val yearFormat = java.text.SimpleDateFormat("yyyy", java.util.Locale.getDefault())
    /** A two-digit day in a long month name sets the width each date label needs. */
    private val widestDate = dayFormat.format(Calendar.getInstance().apply { set(2026, Calendar.SEPTEMBER, 28) }.time)

    /** One label step on the time axis: [field] advanced by [count], about [approxDays] long. */
    private data class DateStep(val field: Int, val count: Int, val approxDays: Double)

    /**
     * Gridline times for the visible range, on whole calendar units (days, week starts, month starts, years),
     * using the finest step whose labels still fit side by side.
     */
    private fun dateTicks(): List<Pair<Long, String>> {
        textStyle(AXIS_TEXT, palette.secondary)
        val slot = ink.measureText(widestDate) + context.dp(18f)
        val room = max(2f, plotWidth() / slot)
        val span = (viewEnd - viewStart) / day
        val steps = listOf(
            DateStep(Calendar.DAY_OF_MONTH, 1, 1.0), DateStep(Calendar.DAY_OF_MONTH, 2, 2.0),
            DateStep(Calendar.WEEK_OF_YEAR, 1, 7.0), DateStep(Calendar.WEEK_OF_YEAR, 2, 14.0),
            DateStep(Calendar.MONTH, 1, 30.4), DateStep(Calendar.MONTH, 2, 60.9), DateStep(Calendar.MONTH, 3, 91.3),
            DateStep(Calendar.MONTH, 6, 182.6), DateStep(Calendar.YEAR, 1, 365.2), DateStep(Calendar.YEAR, 5, 1826.0),
        )
        val step = steps.firstOrNull { span / it.approxDays <= room } ?: steps.last()
        val cursor = Calendar.getInstance().apply {
            timeInMillis = viewStart.toLong()
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            when (step.field) {
                Calendar.WEEK_OF_YEAR -> while (get(Calendar.DAY_OF_WEEK) != firstDayOfWeek) add(Calendar.DAY_OF_MONTH, -1)
                Calendar.MONTH -> {
                    set(Calendar.DAY_OF_MONTH, 1)
                    add(Calendar.MONTH, -(get(Calendar.MONTH) % step.count))
                }
                Calendar.YEAR -> {
                    set(Calendar.DAY_OF_YEAR, 1)
                    add(Calendar.YEAR, -(get(Calendar.YEAR) % step.count))
                }
            }
        }
        val ticks = mutableListOf<Pair<Long, String>>()
        while (cursor.timeInMillis <= viewEnd) {
            val at = cursor.timeInMillis
            if (at >= viewStart) {
                val date = java.util.Date(at)
                // Month ticks name the year on January, so a multi-year range still reads without a year on every label.
                val label = when (step.field) {
                    Calendar.MONTH -> if (cursor.get(Calendar.MONTH) == Calendar.JANUARY) yearFormat.format(date) else monthFormat.format(date)
                    Calendar.YEAR -> yearFormat.format(date)
                    else -> dayFormat.format(date)
                }
                ticks.add(at to label)
            }
            cursor.add(step.field, step.count)
        }
        return ticks
    }

    private fun drawCallout(canvas: Canvas, target: Target, top: Float, bottom: Float) {
        val callout = describe(progress.series[target.series], target.point)
        val padding = context.dp(10f)
        val rows = mutableListOf<Triple<String, Float, Int>>()
        rows.add(Triple(callout.title, 15f, palette.text))
        callout.lines.forEach { rows.add(Triple(it, 12.5f, palette.secondary)) }
        callout.action?.let { rows.add(Triple("$it  ›", 13f, palette.accent)) }
        var boxWidth = 0f
        var boxHeight = padding * 2
        rows.forEachIndexed { index, (text, size, _) ->
            textStyle(size, 0, strong = index == 0)
            boxWidth = max(boxWidth, ink.measureText(text))
            boxHeight += lineHeight(size) + if (index > 0) context.dp(2f) else 0f
        }
        boxWidth = min(boxWidth + padding * 2, width - context.dp(8f))
        val above = target.y - boxHeight - context.dp(14f) >= top - context.dp(16f)
        val boxTop = if (above) target.y - boxHeight - context.dp(14f) else min(target.y + context.dp(14f), bottom - boxHeight)
        val boxLeft = (target.x - boxWidth / 2).coerceIn(context.dp(4f), width - boxWidth - context.dp(4f))
        val box = RectF(boxLeft, boxTop, boxLeft + boxWidth, boxTop + boxHeight)
        ink.style = Paint.Style.FILL
        ink.color = palette.raised
        canvas.drawRoundRect(box, context.dp(10f), context.dp(10f), ink)
        ink.style = Paint.Style.STROKE
        ink.color = palette.outline
        ink.strokeWidth = context.dp(1f)
        canvas.drawRoundRect(box, context.dp(10f), context.dp(10f), ink)
        var baseline = box.top + padding
        rows.forEachIndexed { index, (text, size, color) ->
            if (index > 0) baseline += context.dp(2f)
            baseline += lineHeight(size)
            textStyle(size, color, strong = index == 0)
            ink.textAlign = Paint.Align.LEFT
            canvas.drawText(text, box.left + padding, baseline - context.dp(size) * .22f, ink)
        }
        calloutBox = box.apply { inset(-context.dp(6f), -context.dp(6f)) }
    }

    private fun lineHeight(size: Float) = context.dp(size) * fontScale() * 1.3f
    private fun fontScale() = context.resources.configuration.fontScale.coerceAtMost(1.5f)

    private fun textStyle(size: Float, color: Int, strong: Boolean = false) {
        ink.color = color
        ink.style = Paint.Style.FILL
        ink.typeface = context.barlow(if (strong) 600 else 400)
        ink.fontFeatureSettings = "tnum"
        ink.textSize = context.dp(size) * fontScale()
    }

    /** The value axis' base rule, halfway between the row divider and the input outline. */
    private val axis = blend(palette.divider, palette.outline, .5f)

    /** Value-axis label at the precision the step needs: "112.5" beside "115.0", pace and holds as minutes and seconds. */
    private fun axisLabel(value: Double, step: Double): String = when (scaleUnit) {
        "min/km" -> elapsed(value * 60)
        "sec", "s" -> elapsed(value)
        else -> {
            val digits = (0..2).firstOrNull { abs(step * 10.0.pow(it) - Math.round(step * 10.0.pow(it))) < 1e-6 } ?: 2
            java.text.NumberFormat.getNumberInstance().apply { minimumFractionDigits = digits; maximumFractionDigits = digits }.format(value)
        }
    }

    private fun describeTarget(target: Target): String =
        describe(progress.series[target.series], target.point).let { (listOf(it.title) + it.lines).joinToString(", ") }

    // Accessibility: every visible point is a virtual view; activating one opens its record.

    private val accessibility = context.getSystemService(AccessibilityManager::class.java)

    private val provider = object : AccessibilityNodeProvider() {
        override fun createAccessibilityNodeInfo(virtualViewId: Int): AccessibilityNodeInfo? {
            if (virtualViewId == HOST_VIEW_ID) {
                return AccessibilityNodeInfo.obtain(this@TrainingChart).also { info ->
                    onInitializeAccessibilityNodeInfo(info)
                    targets.indices.forEach { info.addChild(this@TrainingChart, it) }
                }
            }
            val target = targets.getOrNull(virtualViewId) ?: return null
            return AccessibilityNodeInfo.obtain(this@TrainingChart, virtualViewId).apply {
                setParent(this@TrainingChart)
                packageName = context.packageName
                className = "android.widget.Button"
                contentDescription = describeTarget(target)
                isEnabled = true
                isFocusable = true
                isClickable = true
                isVisibleToUser = true
                isAccessibilityFocused = focusedTarget == virtualViewId
                addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
                addAction(if (focusedTarget == virtualViewId) AccessibilityNodeInfo.AccessibilityAction.ACTION_CLEAR_ACCESSIBILITY_FOCUS
                    else AccessibilityNodeInfo.AccessibilityAction.ACTION_ACCESSIBILITY_FOCUS)
                val radius = context.dp(24)
                val bounds = Rect(target.x.toInt() - radius, target.y.toInt() - radius, target.x.toInt() + radius, target.y.toInt() + radius)
                @Suppress("DEPRECATION") setBoundsInParent(bounds)
                val origin = IntArray(2)
                getLocationOnScreen(origin)
                bounds.offset(origin[0], origin[1])
                setBoundsInScreen(bounds)
            }
        }

        override fun performAction(virtualViewId: Int, action: Int, arguments: Bundle?): Boolean {
            if (virtualViewId == HOST_VIEW_ID) return performAccessibilityAction(action, arguments)
            val target = targets.getOrNull(virtualViewId) ?: return false
            return when (action) {
                AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS -> {
                    focusedTarget = virtualViewId
                    selected = target.series to target.point
                    invalidate()
                    send(virtualViewId, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
                    true
                }
                AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS -> {
                    if (focusedTarget == virtualViewId) focusedTarget = NO_TARGET
                    send(virtualViewId, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED)
                    true
                }
                AccessibilityNodeInfo.ACTION_CLICK -> {
                    if (target.point.workoutId != null || target.point.cardioId != null || target.point.logDay != null) onOpen(progress.series[target.series], target.point)
                    send(virtualViewId, AccessibilityEvent.TYPE_VIEW_CLICKED)
                    true
                }
                else -> false
            }
        }
    }

    override fun getAccessibilityNodeProvider(): AccessibilityNodeProvider = provider

    override fun dispatchHoverEvent(event: MotionEvent): Boolean {
        if (accessibility?.isTouchExplorationEnabled != true) return super.dispatchHoverEvent(event)
        val hit = if (event.actionMasked == MotionEvent.ACTION_HOVER_EXIT) NO_TARGET
            else targets.indices.minByOrNull { hypot(targets[it].x - event.x, targets[it].y - event.y) }
                ?.takeIf { hypot(targets[it].x - event.x, targets[it].y - event.y) <= context.dp(28f) } ?: NO_TARGET
        if (hit != hoveredTarget) {
            val previous = hoveredTarget
            hoveredTarget = hit
            if (hit != NO_TARGET) send(hit, AccessibilityEvent.TYPE_VIEW_HOVER_ENTER)
            if (previous != NO_TARGET) send(previous, AccessibilityEvent.TYPE_VIEW_HOVER_EXIT)
        }
        return hit != NO_TARGET || super.dispatchHoverEvent(event)
    }

    private fun send(virtualViewId: Int, type: Int) {
        val target = targets.getOrNull(virtualViewId) ?: return
        @Suppress("DEPRECATION")
        val event = AccessibilityEvent.obtain(type).apply {
            packageName = context.packageName
            className = "android.widget.Button"
            contentDescription = describeTarget(target)
            setSource(this@TrainingChart, virtualViewId)
        }
        parent?.requestSendAccessibilityEvent(this, event)
    }

    private companion object {
        const val NO_TARGET = -1
        /** Axis numbers at the caption step below the 13 sp caption role: readable, yet clear of the data. */
        const val AXIS_TEXT = 12f
    }
}
