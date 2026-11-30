package com.sunsteel.app

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.ScrollView
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Press-and-hold reordering for the direct children of [list], which sits inside [scroll].
 * A long press on an item's handle lifts the item; dragging moves it among its siblings with
 * translations only, so the touch target stays attached. Releasing calls [commit] once when the
 * position changed; cancelling restores the original order.
 */
internal class DragReorder(
    private val list: LinearLayout,
    private val scroll: ScrollView,
    private val lift: (View, Boolean) -> Unit,
    private val commit: (from: Int, to: Int) -> Unit
) {
    private var item: View? = null
    private var touching = false
    private var rawY = 0f
    private var grab = 0f
    private var start = 0
    private var target = 0
    private var tops = IntArray(0)
    private var heights = IntArray(0)
    private val edge = list.context.dp(64)
    private val step = list.context.dp(16f)
    private val autoScroll = object : Runnable {
        override fun run() {
            if (item == null) return
            val top = IntArray(2).also(scroll::getLocationOnScreen)[1]
            val near = when {
                rawY < top + edge -> -min(1f, (top + edge - rawY) / edge)
                rawY > top + scroll.height - edge -> min(1f, (rawY - (top + scroll.height - edge)) / edge)
                else -> 0f
            }
            val direction = if (near < 0) -1 else 1
            if (near != 0f && scroll.canScrollVertically(direction)) {
                scroll.scrollBy(0, direction * (step * abs(near)).roundToInt().coerceAtLeast(1))
                follow()
            }
            scroll.postOnAnimation(this)
        }
    }

    /** [fallback] runs for long presses that do not come from touch, such as accessibility actions. */
    @SuppressLint("ClickableViewAccessibility")
    fun attach(handle: View, entry: View, fallback: () -> Unit) {
        handle.setOnTouchListener { _, event ->
            val dragging = item === entry
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    touching = true
                    rawY = event.rawY
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    rawY = event.rawY
                    if (dragging) follow()
                    dragging
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    touching = false
                    if (dragging) finish(event.actionMasked == MotionEvent.ACTION_UP)
                    dragging
                }
                else -> dragging
            }
        }
        handle.setOnLongClickListener {
            if (touching && item == null) begin(handle, entry) else fallback()
            true
        }
        handle.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.addAction(AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_LONG_CLICK, "Reorder"))
            }
        }
    }

    private fun listY() = rawY - IntArray(2).also(list::getLocationOnScreen)[1]

    private fun begin(handle: View, entry: View) {
        val count = list.childCount
        tops = IntArray(count) { list.getChildAt(it).top }
        heights = IntArray(count) { list.getChildAt(it).height }
        start = list.indexOfChild(entry)
        target = start
        grab = listY() - tops[start]
        item = entry
        handle.isPressed = false
        handle.parent.requestDisallowInterceptTouchEvent(true)
        lift(entry, true)
        scroll.postOnAnimation(autoScroll)
    }

    private fun follow() {
        val dragged = item ?: return
        val last = tops.lastIndex
        val lowest = (tops[last] + heights[last] - heights[start]).toFloat()
        val top = (listY() - grab).coerceIn(tops[0].toFloat(), lowest)
        dragged.translationY = top - tops[start]
        val center = top + heights[start] / 2f
        val next = when (top) {
            tops[0].toFloat() -> 0
            lowest -> last
            else -> tops.indices.count { it != start && tops[it] + heights[it] / 2f < center }
        }
        if (next == target) return
        target = next
        for (index in tops.indices) {
            if (index == start) continue
            val shift = when (index) {
                in start + 1..target -> -heights[start]
                in target until start -> heights[start]
                else -> 0
            }
            list.getChildAt(index).animate().translationY(shift.toFloat()).setDuration(140).start()
        }
    }

    private fun finish(save: Boolean) {
        val dragged = item ?: return
        item = null
        scroll.removeCallbacks(autoScroll)
        if (save && target != start) {
            val from = start
            val to = target
            list.post { commit(from, to) }
            return
        }
        lift(dragged, false)
        for (index in 0 until list.childCount) list.getChildAt(index).apply {
            animate().cancel()
            translationY = 0f
        }
    }
}
