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
            val focus = timeAt(detector.focusX)
            val minSpan = max(day * 3, (fullEnd - fullStart) / 60)
            val span = ((viewEnd - viewStart) / factor).coerceIn(minSpan, fullEnd - fullStart)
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
        val (low, high, step) = niceRange(visible.minOf { it.value }, visible.maxOf { it.value })
        val ticks = generateSequence(low) { it + step }.takeWhile { it <= high + step / 2 }.toList()
        textStyle(12f, palette.secondary)
        val labels = ticks.map { valueLabel(it, progress.unit) }
        plotLeft = labels.maxOf { ink.measureText(it) } + context.dp(12f)
        plotRight = width - context.dp(12f)
        val top = context.dp(34f)
        val bottom = height - context.dp(30f)
        fun x(at: Long) = (plotLeft + (at - viewStart) / (viewEnd - viewStart) * plotWidth()).toFloat()
        fun y(value: Double): Float {
            val share = ((value - low) / (high - low)).toFloat()
            return if (invertY) top + share * (bottom - top) else bottom - share * (bottom - top)
        }

        unitLabel()?.let { label ->
            textStyle(12f, palette.secondary)
            ink.textAlign = Paint.Align.LEFT
            canvas.drawText(label, context.dp(4f), context.dp(12f), ink)
        }
        ticks.forEachIndexed { index, value ->
            ink.style = Paint.Style.STROKE
            ink.color = palette.divider
            ink.strokeWidth = context.dp(1f)
            canvas.drawLine(plotLeft, y(value), plotRight, y(value), ink)
            textStyle(12f, palette.secondary)
            ink.textAlign = Paint.Align.RIGHT
            canvas.drawText(labels[index], plotLeft - context.dp(6f), y(value) + context.dp(4f), ink)
        }
        drawDateTicks(canvas, height - context.dp(10f))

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
            ink.color = palette.divider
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
        else -> null
    }

    private fun drawDateTicks(canvas: Canvas, baseline: Float) {
        textStyle(12f, palette.secondary)
        val withYear = viewEnd - viewStart > day * 300
        val sample = dayMonth(System.currentTimeMillis(), withYear)
        val slot = ink.measureText(sample) + context.dp(24f)
        val count = max(2, min(6, (plotWidth() / slot).toInt()))
        for (tick in 0 until count) {
            val share = tick / (count - 1f)
            val at = viewStart + share * (viewEnd - viewStart)
            ink.textAlign = when (tick) {
                0 -> Paint.Align.LEFT
                count - 1 -> Paint.Align.RIGHT
                else -> Paint.Align.CENTER
            }
            canvas.drawText(dayMonth(at.toLong(), withYear), plotLeft + share * plotWidth(), baseline, ink)
        }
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

    /** Rounds the value axis to 3–5 readable steps. */
    private fun niceRange(minValue: Double, maxValue: Double): Triple<Double, Double, Double> {
        val raw = (maxValue - minValue).takeIf { it > 0 } ?: max(1.0, abs(maxValue) * .1)
        val roughStep = raw / 3
        val magnitude = 10.0.pow(floor(log10(roughStep)))
        val step = listOf(1.0, 2.0, 2.5, 5.0, 10.0).map { it * magnitude }.first { it >= roughStep }
        var low = floor(minValue / step) * step
        var high = ceil(maxValue / step) * step
        if (low == high) { low -= step; high += step }
        if (minValue >= 0 && low < 0) low = 0.0
        return Triple(low, high, step)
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
    }
}
