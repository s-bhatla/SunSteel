package com.sunsteel.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Bundle
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import java.util.Calendar
import kotlin.math.roundToInt

/** One calendar day: work sets logged, cardio minutes, protein shakes taken and whether body weight was logged. */
internal data class DayActivity(val sets: Int, val cardioMinutes: Double, val shakes: Int = 0, val weighed: Boolean = false) {
    val workout get() = sets > 0
    val cardio get() = cardioMinutes > 0
    val any get() = workout || cardio || shakes > 0 || weighed
}

/** Shared geometry so the fixed day labels line up with the scrolling grid. */
internal class ConsistencyMetrics(context: Context) {
    val cell = context.dp(13f)
    val gap = context.dp(3f)
    val step = cell + gap
    /** Space between month blocks; the only month separator. */
    val monthGap = context.dp(10f)
    val header = context.dp(20f)
    val height = (header + step * 7).roundToInt()
}

/** Mixes [color] into [base] by [share]; the calendar uses it for three readable intensities, the chart for its axis rule. */
internal fun blend(base: Int, color: Int, share: Float): Int {
    fun mix(a: Int, b: Int) = (a + (b - a) * share).roundToInt()
    return Color.rgb(mix(Color.red(base), Color.red(color)), mix(Color.green(base), Color.green(color)), mix(Color.blue(base), Color.blue(color)))
}

internal fun workoutShade(palette: Palette, sets: Int) = blend(palette.raised, palette.primary, when {
    sets >= 16 -> 1f
    sets >= 6 -> .86f
    else -> .72f
})

internal fun cardioShade(palette: Palette, minutes: Double) = blend(palette.raised, palette.cardio, when {
    minutes >= 45 -> 1f
    minutes >= 20 -> .82f
    else -> .64f
})

/** Shake outline: two or more shakes draw a full-strength ring, one shake a thinner, dimmer ring. */
internal fun shakeColor(palette: Palette, shakes: Int) = if (shakes >= 2) palette.shake else blend(palette.surface, palette.shake, .72f)
internal fun Context.shakeStroke(shakes: Int) = dp(if (shakes >= 2) 2f else 1.1f)

/**
 * Rings the inside edge of a day square, so rings on neighbouring days never touch. A hairline of the panel colour
 * runs just inside the ring, keeping the light ring legible against the amber and red fills alike.
 */
internal fun Context.drawShakeRing(canvas: Canvas, paint: Paint, palette: Palette, rect: RectF, shakes: Int, radius: Float) {
    if (shakes <= 0) return
    val stroke = shakeStroke(shakes)
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = stroke
    paint.color = shakeColor(palette, shakes)
    val ring = RectF(rect).apply { inset(stroke / 2, stroke / 2) }
    canvas.drawRoundRect(ring, radius - stroke / 2, radius - stroke / 2, paint)
    val keyline = dp(.8f)
    paint.strokeWidth = keyline
    paint.color = palette.surface
    val inner = RectF(rect).apply { inset(stroke + keyline / 2, stroke + keyline / 2) }
    canvas.drawRoundRect(inner, radius - stroke, radius - stroke, paint)
    paint.style = Paint.Style.FILL
}

/** Draws one day square: empty, workout, cardio, or both split along the diagonal. */
internal fun drawDay(canvas: Canvas, paint: Paint, palette: Palette, rect: RectF, activity: DayActivity?, radius: Float) {
    paint.style = Paint.Style.FILL
    when {
        activity == null || (!activity.workout && !activity.cardio) -> {
            paint.color = palette.raised
            canvas.drawRoundRect(rect, radius, radius, paint)
        }
        activity.workout && activity.cardio -> {
            canvas.save()
            canvas.clipPath(Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) })
            paint.color = workoutShade(palette, activity.sets)
            canvas.drawPath(Path().apply {
                moveTo(rect.left, rect.top); lineTo(rect.right, rect.top); lineTo(rect.left, rect.bottom); close()
            }, paint)
            paint.color = cardioShade(palette, activity.cardioMinutes)
            canvas.drawPath(Path().apply {
                moveTo(rect.right, rect.top); lineTo(rect.right, rect.bottom); lineTo(rect.left, rect.bottom); close()
            }, paint)
            canvas.restore()
        }
        else -> {
            paint.color = if (activity.workout) workoutShade(palette, activity.sets) else cardioShade(palette, activity.cardioMinutes)
            canvas.drawRoundRect(rect, radius, radius, paint)
        }
    }
}

/** Weekday names beside the grid, one per row in a small monospace; stays fixed while the weeks scroll. */
internal class DayLabels(context: Context, private val palette: Palette, private val metrics: ConsistencyMetrics) : View(context) {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val firstDay = Calendar.getInstance().firstDayOfWeek

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        ink.textSize = context.dp(9f) * context.resources.configuration.fontScale.coerceAtMost(1.3f)
        ink.typeface = Typeface.MONOSPACE
        val names = (0 until 7).map { label(it) }
        setMeasuredDimension((names.maxOf { ink.measureText(it) } + context.dp(4f)).roundToInt(), metrics.height)
    }

    private fun label(row: Int): String {
        val day = Calendar.getInstance().apply { set(Calendar.DAY_OF_WEEK, (firstDay - 1 + row) % 7 + 1) }
        return day.getDisplayName(Calendar.DAY_OF_WEEK, Calendar.SHORT, java.util.Locale.getDefault()).orEmpty()
    }

    override fun onDraw(canvas: Canvas) {
        ink.color = palette.secondary
        for (row in 0 until 7) {
            val center = metrics.header + row * metrics.step + metrics.cell / 2
            canvas.drawText(label(row), 0f, center - (ink.descent() + ink.ascent()) / 2, ink)
        }
    }
}

/**
 * A year of training days, one column per week, newest week on the right. Tapping any day reports it;
 * each day is also a TalkBack virtual view.
 */
internal class ConsistencyGrid(
    context: Context,
    private val palette: Palette,
    private val metrics: ConsistencyMetrics,
    private val days: Map<String, DayActivity>,
    private val describe: (Long) -> String,
    private val onPick: (day: Long, anchor: View) -> Unit,
) : View(context) {
    private data class Cell(val at: Long, val rect: RectF)

    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cells: List<Cell>
    private val months: List<Pair<Float, String>>
    private val todayCell: Cell?
    private val contentWidth: Float

    /** Each month is its own block of week columns, so months read as separate groups without rules. */
    init {
        val today = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 12); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        val cursor = (today.clone() as Calendar).apply {
            add(Calendar.MONTH, -12)
            set(Calendar.DAY_OF_MONTH, 1)
        }
        val firstDay = today.firstDayOfWeek
        val built = mutableListOf<Cell>()
        val labels = mutableListOf<Pair<Float, String>>()
        var blockLeft = 0f
        var column = 0
        while (!cursor.after(today)) {
            val row = (cursor.get(Calendar.DAY_OF_WEEK) - firstDay + 7) % 7
            if (cursor.get(Calendar.DAY_OF_MONTH) == 1) {
                if (built.isNotEmpty()) blockLeft += (column + 1) * metrics.step - metrics.gap + metrics.monthGap
                column = 0
                labels.add(blockLeft to cursor.getDisplayName(Calendar.MONTH, Calendar.SHORT, java.util.Locale.getDefault()).orEmpty())
            } else if (row == 0) {
                column++
            }
            val left = blockLeft + column * metrics.step
            val top = metrics.header + row * metrics.step
            built.add(Cell(cursor.timeInMillis, RectF(left, top, left + metrics.cell, top + metrics.cell)))
            cursor.add(Calendar.DAY_OF_MONTH, 1)
        }
        cells = built
        months = labels
        todayCell = built.lastOrNull()
        contentWidth = built.maxOf { it.rect.right }
        val trained = cells.count { days[dayKey(it.at)]?.let { day -> day.workout || day.cardio } == true }
        contentDescription = "Training calendar for the past year, $trained training days. Outlined days had protein shakes. Tap a day to open it."
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        isFocusable = true
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension(contentWidth.roundToInt() + context.dp(2), metrics.height)

    override fun onDraw(canvas: Canvas) {
        ink.textSize = context.dp(11f) * context.resources.configuration.fontScale.coerceAtMost(1.3f)
        ink.typeface = context.barlow()
        ink.color = palette.secondary
        ink.style = Paint.Style.FILL
        months.forEach { (x, label) -> canvas.drawText(label, x, metrics.header - context.dp(7f), ink) }
        val radius = context.dp(3f)
        cells.forEach { cell ->
            val day = days[dayKey(cell.at)]
            drawDay(canvas, ink, palette, cell.rect, day, radius)
            if (day != null) context.drawShakeRing(canvas, ink, palette, cell.rect, day.shakes, radius)
        }
        // Today's ring is coral so it never reads as a light-steel shake ring.
        todayCell?.let { cell ->
            ink.style = Paint.Style.STROKE
            ink.strokeWidth = context.dp(1.5f)
            ink.color = palette.accent
            val ring = RectF(cell.rect).apply { inset(-context.dp(1.5f), -context.dp(1.5f)) }
            canvas.drawRoundRect(ring, radius + context.dp(1.5f), radius + context.dp(1.5f), ink)
            ink.style = Paint.Style.FILL
        }
    }

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(event: MotionEvent) = true

        override fun onSingleTapUp(event: MotionEvent): Boolean {
            // Half the gap on each side, so neighbouring touch targets tile without overlapping.
            val slop = metrics.gap / 2
            val hit = cells.firstOrNull { RectF(it.rect).apply { inset(-slop, -slop) }.contains(event.x, event.y) } ?: return false
            playSoundEffect(android.view.SoundEffectConstants.CLICK)
            onPick(hit.at, this@ConsistencyGrid)
            return true
        }
    })

    @Suppress("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent) = gestures.onTouchEvent(event) || super.onTouchEvent(event)

    // Accessibility: one virtual view per day.

    private val accessibility = context.getSystemService(AccessibilityManager::class.java)
    private var focused = -1
    private var hovered = -1

    private val provider = object : AccessibilityNodeProvider() {
        override fun createAccessibilityNodeInfo(virtualViewId: Int): AccessibilityNodeInfo? {
            if (virtualViewId == HOST_VIEW_ID) return AccessibilityNodeInfo.obtain(this@ConsistencyGrid).also { info ->
                onInitializeAccessibilityNodeInfo(info)
                cells.indices.forEach { info.addChild(this@ConsistencyGrid, it) }
            }
            val cell = cells.getOrNull(virtualViewId) ?: return null
            return AccessibilityNodeInfo.obtain(this@ConsistencyGrid, virtualViewId).apply {
                setParent(this@ConsistencyGrid)
                packageName = context.packageName
                className = "android.widget.Button"
                contentDescription = describe(cell.at)
                isEnabled = true
                isFocusable = true
                isClickable = true
                isVisibleToUser = true
                isAccessibilityFocused = focused == virtualViewId
                addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
                addAction(if (focused == virtualViewId) AccessibilityNodeInfo.AccessibilityAction.ACTION_CLEAR_ACCESSIBILITY_FOCUS
                    else AccessibilityNodeInfo.AccessibilityAction.ACTION_ACCESSIBILITY_FOCUS)
                val bounds = Rect()
                cell.rect.roundOut(bounds)
                @Suppress("DEPRECATION") setBoundsInParent(bounds)
                val origin = IntArray(2)
                getLocationOnScreen(origin)
                bounds.offset(origin[0], origin[1])
                setBoundsInScreen(bounds)
            }
        }

        override fun performAction(virtualViewId: Int, action: Int, arguments: Bundle?): Boolean {
            if (virtualViewId == HOST_VIEW_ID) return performAccessibilityAction(action, arguments)
            val cell = cells.getOrNull(virtualViewId) ?: return false
            return when (action) {
                AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS -> {
                    focused = virtualViewId
                    requestRectangleOnScreen(Rect().also { cell.rect.roundOut(it) })
                    send(virtualViewId, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
                    true
                }
                AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS -> {
                    if (focused == virtualViewId) focused = -1
                    send(virtualViewId, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED)
                    true
                }
                AccessibilityNodeInfo.ACTION_CLICK -> {
                    onPick(cell.at, this@ConsistencyGrid)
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
        val hit = if (event.actionMasked == MotionEvent.ACTION_HOVER_EXIT) -1
            else cells.indexOfFirst { it.rect.contains(event.x, event.y) }
        if (hit != hovered) {
            val previous = hovered
            hovered = hit
            if (hit >= 0) send(hit, AccessibilityEvent.TYPE_VIEW_HOVER_ENTER)
            if (previous >= 0) send(previous, AccessibilityEvent.TYPE_VIEW_HOVER_EXIT)
        }
        return hit >= 0 || super.dispatchHoverEvent(event)
    }

    private fun send(virtualViewId: Int, type: Int) {
        val cell = cells.getOrNull(virtualViewId) ?: return
        @Suppress("DEPRECATION")
        val event = AccessibilityEvent.obtain(type).apply {
            packageName = context.packageName
            className = "android.widget.Button"
            contentDescription = describe(cell.at)
            setSource(this@ConsistencyGrid, virtualViewId)
        }
        parent?.requestSendAccessibilityEvent(this, event)
    }
}
