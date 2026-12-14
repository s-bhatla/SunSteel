package com.sunsteel.app

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.text.Editable
import android.text.Html
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import java.io.ByteArrayOutputStream
import java.util.Calendar
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

class MainActivity : Activity() {
    private data class Screen(val name: String, val workout: String? = null, val item: String? = null)
    private data class SetForm(
        val weight: EditText?,
        val reps: EditText?,
        val seconds: EditText?,
        val easy: CheckBox,
        val lostForm: CheckBox?
    )

    /** A validation failure that belongs to one input; shown under that input. */
    private class FieldError(val field: EditText, message: String) : IllegalArgumentException(message)

    private val stack = mutableListOf(Screen("home"))
    private lateinit var store: Store
    private lateinit var colors: Palette
    private var themeChoice = "ember"
    private lateinit var root: FrameLayout
    private lateinit var scroll: ScrollView
    private lateinit var content: LinearLayout
    private lateinit var page: FrameLayout
    private lateinit var message: LinearLayout
    private lateinit var messageText: TextView
    private lateinit var messageAction: Button
    private var shakeBadge: View? = null
    private lateinit var barTitle: TextView
    private lateinit var barSubtitle: TextView
    private lateinit var barActions: LinearLayout
    private var selectedPhoto: Uri? = null
    private var photoStatus: TextView? = null
    private var backCallback: Any? = null
    private var dismissMessage: Runnable? = null
    private var graphActivity = "run"
    private var graphMetric = "pace"
    private val exerciseMetrics = mutableMapOf<String, String>()

    /** Unsaved form values by "<stack depth>:<screen>/<field>". Survives re-render, rotation and process death. */
    private val drafts = mutableMapOf<String, String>()
    private val dirty = mutableSetOf<Int>()
    private val scrollMemory = mutableMapOf<Int, Int>()
    private val helpers = mutableMapOf<EditText, TextView>()
    private var direction = 0

    private val activities = linkedMapOf("run" to "Run", "walk" to "Walk", "cycling" to "Cycling",
        "rowing" to "Rowing", "swimming" to "Swimming", "other" to "Other cardio")
    private val editors = setOf("new-workout", "edit-workout", "edit-set", "new-class", "edit-class", "new-cardio", "edit-cardio",
        "new-folder", "edit-folder", "new-metric", "edit-metric")
    /** Units offered in the metric unit dropdown, after No unit and before Custom. */
    private val metricUnits = listOf("kg", "lb", "cm", "in", "%", "bpm", "mmHg", "mg/dL", "mmol/L", "ng/mL")
    private val seriesColors get() = listOf(colors.primary, 0xff8ecae2.toInt(), 0xffecce83.toInt(),
        0xffbba8ee.toInt(), 0xff8ed4a4.toInt(), 0xffeca5c4.toInt())
    private val decimalInput = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL

    /** Entry to scroll to and highlight on the next render, e.g. a history day chosen from a graph point. */
    private var pendingFocus: String? = null
    private val anchors = mutableMapOf<String, View>()

    override fun onCreate(savedInstanceState: Bundle?) {
        themeChoice = getPreferences(MODE_PRIVATE).getString("theme", "ember") ?: "ember"
        if (themeChoice == "oxide") setTheme(R.style.Theme_SunSteel_Oxide)
        super.onCreate(savedInstanceState)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        else @Suppress("DEPRECATION") run {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        store = Store(this)
        savedInstanceState?.let { saved ->
            selectedPhoto = saved.getString("photo")?.let(Uri::parse)
            graphActivity = saved.getString("activity") ?: "run"
            graphMetric = saved.getString("metric") ?: "pace"
            saved.getBundle("stack")?.let { entries ->
                val restored = (0 until entries.getInt("count")).mapNotNull { index ->
                    entries.getBundle(index.toString())?.let { Screen(it.getString("name") ?: "home", it.getString("workout"), it.getString("item")) }
                }
                if (restored.isNotEmpty()) {
                    stack.clear()
                    stack.addAll(restored)
                }
            }
            saved.getBundle("drafts")?.let { values -> values.keySet().forEach { key -> values.getString(key)?.let { drafts[key] = it } } }
            saved.getIntArray("dirty")?.let { dirty.addAll(it.toList()) }
            saved.getIntArray("scroll")?.let { values -> values.toList().chunked(2).forEach { (depth, y) -> scrollMemory[depth] = y } }
            pendingFocus = saved.getString("focus")
        }
        val filter = IntentFilter(Updates.INSTALL_STATUS)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(installStatus, filter, RECEIVER_NOT_EXPORTED)
        else @Suppress("UnspecifiedRegisterReceiverFlag") registerReceiver(installStatus, filter)
        render(scrollMemory[stack.lastIndex] ?: 0)
    }

    override fun onResume() {
        super.onResume()
        val release = awaitingInstallPermission ?: return
        awaitingInstallPermission = null
        if (packageManager.canRequestPackageInstalls()) downloadUpdate(release)
        else announce("SunSteel needs permission to install the update. Check for updates again to allow it.", true)
    }

    override fun onDestroy() {
        unregisterReceiver(installStatus)
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::scroll.isInitialized) scrollMemory[stack.lastIndex] = scroll.scrollY
        outState.putString("photo", selectedPhoto?.toString())
        outState.putString("activity", graphActivity)
        outState.putString("metric", graphMetric)
        outState.putString("focus", pendingFocus)
        outState.putBundle("stack", Bundle().apply {
            putInt("count", stack.size)
            stack.forEachIndexed { index, screen ->
                putBundle(index.toString(), Bundle().apply {
                    putString("name", screen.name)
                    putString("workout", screen.workout)
                    putString("item", screen.item)
                })
            }
        })
        outState.putBundle("drafts", Bundle().apply { drafts.forEach { (key, value) -> putString(key, value) } })
        outState.putIntArray("dirty", dirty.toIntArray())
        outState.putIntArray("scroll", scrollMemory.flatMap { listOf(it.key, it.value) }.toIntArray())
    }

    // Android 12 and earlier dispatch Back here. Newer versions use predictiveBack().
    @SuppressLint("GestureBackNavigation")
    @Deprecated("Back gestures on Android 13 and higher use OnBackInvokedDispatcher")
    override fun onBackPressed() {
        if (Build.VERSION.SDK_INT < 33 && stack.size > 1) pop() else super.onBackPressed()
    }

    private fun predictiveBack() {
        if (Build.VERSION.SDK_INT < 33) return
        (backCallback as? OnBackInvokedCallback)?.let(onBackInvokedDispatcher::unregisterOnBackInvokedCallback)
        backCallback = null
        if (stack.size > 1) {
            val callback = OnBackInvokedCallback { pop() }
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
            backCallback = callback
        }
    }

    // Navigation

    private fun go(screen: Screen) {
        hideKeyboard()
        scrollMemory[stack.lastIndex] = scroll.scrollY
        stack.add(screen)
        direction = 1
        render()
    }

    /** Replaces the top screen, discarding its drafts; used after an editor or picker completes. */
    private fun replaceTop(screen: Screen, dropBelow: String? = null) {
        hideKeyboard()
        clearDepth(stack.lastIndex)
        stack.removeAt(stack.lastIndex)
        if (dropBelow != null && stack.lastOrNull()?.name == dropBelow) {
            clearDepth(stack.lastIndex)
            stack.removeAt(stack.lastIndex)
        }
        stack.add(screen)
        direction = 1
        render()
    }

    private fun pop() {
        if (stack.size <= 1) return
        if (stack.last().name in editors && stack.lastIndex in dirty) {
            AlertDialog.Builder(this).setTitle("Discard changes?")
                .setMessage("Your edits on this screen have not been saved.")
                .setNegativeButton("Keep editing", null)
                .setPositiveButton("Discard") { _, _ -> leave() }.show()
            return
        }
        leave()
    }

    private fun leave() {
        hideKeyboard()
        if (stack.last().name in listOf("new-class", "edit-class")) dropSelectedPhoto()
        clearDepth(stack.lastIndex)
        stack.removeAt(stack.lastIndex)
        direction = -1
        render(scrollMemory[stack.lastIndex] ?: 0)
    }

    private fun tab(name: String) {
        if (stack.size == 1 && stack.last().name == name) return
        hideKeyboard()
        dropSelectedPhoto()
        stack.clear()
        stack.add(Screen(name))
        drafts.clear()
        dirty.clear()
        scrollMemory.clear()
        render()
    }

    private fun clearDepth(depth: Int) {
        drafts.keys.removeAll { it.startsWith("$depth:") }
        dirty.remove(depth)
        scrollMemory.remove(depth)
    }

    private fun hideKeyboard() {
        currentFocus?.let { getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(it.windowToken, 0) }
    }

    // Drafts

    private fun draftKey(field: String) = "${stack.lastIndex}:${stack.last().name}/$field"
    private fun draft(field: String, initial: String) = drafts[draftKey(field)] ?: initial
    private fun remember(field: String, initial: String, value: String) {
        drafts[draftKey(field)] = value
        if (value != initial && stack.last().name in editors) dirty.add(stack.lastIndex)
    }
    private fun forget(vararg fields: String) = fields.forEach { drafts.remove(draftKey(it)) }

    // Feedback

    private fun transact(action: () -> Unit) {
        try {
            action()
        } catch (error: FieldError) {
            fieldError(error.field, error.message ?: "Check this value.")
        } catch (error: IllegalArgumentException) {
            announce(error.message ?: "Check the values and try again.", true)
        } catch (_: java.io.IOException) {
            announce("SunSteel could not save the change. Try again.", true)
        } catch (_: SecurityException) {
            announce("SunSteel could not open this image. Choose it again.", true)
        }
    }

    /** Success messages leave after a few seconds; errors stay until dismissed or replaced. */
    private fun announce(text: String, error: Boolean = false) {
        messageText.text = text
        messageText.setTextColor(if (error) colors.error else colors.text)
        message.visibility = View.VISIBLE
        message.contentDescription = null
        dismissMessage?.let(message::removeCallbacks)
        dismissMessage = null
        messageAction.visibility = if (error) View.VISIBLE else View.GONE
        if (!error) dismissMessage = Runnable { message.visibility = View.GONE }.also { message.postDelayed(it, 4200) }
    }

    private fun fieldError(input: EditText, text: String) {
        val helper = helpers[input]
        if (helper == null) {
            announce(text, true)
            return
        }
        helper.text = text
        helper.visibility = View.VISIBLE
        input.background = colors.shape(colors.ground, dp(8f), colors.error, dp(2))
        input.requestFocus()
        input.setSelection(input.text.length)
        getSystemService(InputMethodManager::class.java).showSoftInput(input, 0)
    }

    private fun clearFieldError(input: EditText) {
        val helper = helpers[input] ?: return
        if (helper.visibility != View.VISIBLE) return
        helper.visibility = View.GONE
        input.background = colors.shape(colors.ground, dp(8f), if (input.hasFocus()) colors.primary else colors.outline, dp(if (input.hasFocus()) 2 else 1))
    }

    // Shell

    private fun render(restoreScroll: Int = 0) {
        colors = if (themeChoice == "oxide") Palette.oxide else Palette.ember
        photoStatus = null
        shakeBadge = null
        helpers.clear()
        anchors.clear()
        val screen = stack.last()
        val compact = resources.configuration.screenWidthDp < 600
        root = FrameLayout(this).apply { setBackgroundColor(colors.ground) }
        val frame = column()
        root.addView(frame, FrameLayout.LayoutParams(-1, -1))
        root.setOnApplyWindowInsetsListener { _, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val safe = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                val keyboard = insets.getInsets(WindowInsets.Type.ime())
                root.setPadding(safe.left, safe.top, safe.right, max(safe.bottom, keyboard.bottom))
            } else {
                @Suppress("DEPRECATION")
                root.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            }
            insets
        }
        frame.addView(toolbar(), LinearLayout.LayoutParams(-1, -2))
        val body = LinearLayout(this).apply { orientation = if (compact) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL }
        frame.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        if (!compact) body.addView(navigation(false), LinearLayout.LayoutParams(dp(88), -1))
        val main = column()
        if (compact) body.addView(main, LinearLayout.LayoutParams(-1, 0, 1f))
        else body.addView(main, LinearLayout.LayoutParams(0, -1, 1f))
        scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            isVerticalScrollBarEnabled = false
        }
        main.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        page = FrameLayout(this)
        scroll.addView(page, FrameLayout.LayoutParams(-1, -2))
        val maxWidth = dp(760)
        val available = resources.displayMetrics.widthPixels - if (compact) 0 else dp(88)
        val side = if (compact) dp(18) else dp(28)
        content = column().apply { setPadding(side, dp(16), side, dp(40)) }
        page.addView(content, FrameLayout.LayoutParams(if (available > maxWidth) maxWidth else -1, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        message = messageBar()
        main.addView(message, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(12), dp(4), dp(12), dp(8)) })
        if (compact && screen.name in listOf("metrics", "home", "cardio")) main.addView(navigation(true))
        setContentView(root)
        root.requestApplyInsets()
        predictiveBack()
        when (screen.name) {
            "home" -> home()
            "new-workout", "edit-workout" -> workoutEditor(screen)
            "workout" -> workout(screen)
            "picker" -> picker(screen)
            "exercise" -> exercise(screen)
            "edit-set" -> editSet(screen)
            "new-class", "edit-class" -> classEditor(screen)
            "graph-workout", "graph-exercise", "graph-cardio" -> graphScreen(screen)
            "cardio" -> cardioHome()
            "new-cardio", "edit-cardio" -> cardioEditor(screen)
            "weight" -> weightScreen(screen)
            "metrics" -> metricsHome()
            "folder" -> folderScreen(screen)
            "new-folder", "edit-folder" -> folderEditor(screen)
            "metric" -> metricScreen(screen)
            "new-metric", "edit-metric" -> metricEditor(screen)
        }
        val focus = pendingFocus
        pendingFocus = null
        if (focus != null) focusOn(focus)
        else if (restoreScroll != 0) scroll.post { scroll.scrollTo(0, restoreScroll) }
        enter()
    }

    /** Short shared-axis entrance in the direction of travel; skipped when the system disables animation. */
    private fun enter() {
        val travel = direction
        direction = 0
        if (travel == 0 || !ValueAnimator.areAnimatorsEnabled()) return
        page.alpha = 0f
        page.translationX = dp(28f) * travel * if (page.layoutDirection == View.LAYOUT_DIRECTION_RTL) -1 else 1
        page.animate().alpha(1f).translationX(0f).setDuration(220).setInterpolator(DecelerateInterpolator(2f)).start()
    }

    /** Scrolls an anchored entry into view and highlights it briefly. */
    private fun focusOn(key: String) {
        val target = anchors[key] ?: return
        target.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                target.viewTreeObserver.removeOnPreDrawListener(this)
                target.scrollIntoView()
                val glow = colors.shape(colors.tint, dp(10f))
                target.background = glow
                if (ValueAnimator.areAnimatorsEnabled()) ValueAnimator.ofInt(255, 0).apply {
                    startDelay = 700
                    duration = 1400
                    addUpdateListener { glow.alpha = it.animatedValue as Int }
                }.start()
                else target.postDelayed({ target.background = null }, 2000)
                (target.tag as? String)?.let { target.announceForAccessibility("Showing $it") }
                return true
            }
        })
    }

    private fun messageBar(): LinearLayout = LinearLayout(this).apply {
        visibility = View.GONE
        gravity = Gravity.CENTER_VERTICAL
        background = colors.shape(colors.raised, dp(12f), colors.outline)
        setPadding(dp(16), dp(4), dp(4), dp(4))
        minimumHeight = dp(52)
        messageText = text("", LABEL).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        addView(messageText, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(0, dp(10), dp(8), dp(10)) })
        messageAction = Button(this@MainActivity).apply {
            text = "Dismiss"
            isAllCaps = false
            textSize = LABEL
            setTextColor(colors.accent)
            typeface = barlow(500)
            stateListAnimator = null
            minHeight = dp(48)
            minWidth = dp(48)
            setPadding(dp(12), 0, dp(12), 0)
            setOnClickListener { message.visibility = View.GONE }
            background = colors.touch(Color.TRANSPARENT, dp(10f))
        }
        addView(messageAction, LinearLayout.LayoutParams(-2, -2))
    }

    private fun toolbar(): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = colors.shape(colors.surface, 0f)
        }
        val isRoot = stack.size == 1
        if (!isRoot) row.addView(iconAction(R.drawable.ic_back, "Back") { pop() })
        else row.addView(SolarMark(this, colors), LinearLayout.LayoutParams(dp(28), dp(28)).apply { setMargins(dp(14), 0, dp(4), 0) })
        val titles = column().apply { setPadding(dp(if (isRoot) 6 else 4), 0, dp(4), 0) }
        barTitle = text("SunSteel", if (isRoot) 22f else HEADING, strong = true).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
        }
        barSubtitle = text("", CAPTION, muted = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
        }
        titles.addView(barTitle)
        titles.addView(barSubtitle, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(3) })
        row.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        barActions = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(barActions)
        return row
    }

    private fun appearance() {
        val names = arrayOf("Ember Steel", "Red Oxide")
        AlertDialog.Builder(this).setTitle("Appearance").setSingleChoiceItems(names, if (themeChoice == "oxide") 1 else 0) { dialog, index ->
            val next = if (index == 1) "oxide" else "ember"
            dialog.dismiss()
            if (next == themeChoice) return@setSingleChoiceItems
            getPreferences(MODE_PRIVATE).edit().putString("theme", next).apply()
            recreate()
        }.setNegativeButton("Cancel", null).show()
    }

    /**
     * Overflow menu on the app's own raised surface: 12 dp corners, elevation, 48 dp Barlow items, 8 dp clear of the
     * screen edges. It opens below its button, or above when there is no room. Delete and Remove items use the error color.
     */
    private fun menu(anchor: View, choices: List<Pair<String, () -> Unit>>) {
        val list = column().apply { setPadding(0, dp(6), 0, dp(6)) }
        val popup = android.widget.PopupWindow(list, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, true).apply {
            setBackgroundDrawable(colors.shape(colors.raised, dp(12f), colors.divider))
            elevation = dp(10f)
            isOutsideTouchable = true
            animationStyle = android.R.style.Animation_Dialog
        }
        choices.forEach { (label, act) ->
            val danger = label.startsWith("Delete") || label.startsWith("Remove")
            list.addView(TextView(this).apply {
                text = label
                textSize = BODY
                typeface = barlow(if (danger) 500 else 400)
                setTextColor(if (danger) colors.error else colors.text)
                gravity = Gravity.CENTER_VERTICAL
                minHeight = dp(48)
                minWidth = dp(196)
                setPadding(dp(20), 0, dp(28), 0)
                background = colors.touch(Color.TRANSPARENT, 0f)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    popup.dismiss()
                    act()
                }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        list.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val width = list.measuredWidth
        val height = list.measuredHeight
        val origin = IntArray(2)
        anchor.getLocationInWindow(origin)
        val margin = dp(8)
        val x = (origin[0] + anchor.width - width).coerceIn(margin, max(margin, root.width - width - margin))
        val below = origin[1] + anchor.height - dp(6)
        val y = if (below + height <= root.height - root.paddingBottom - margin) below else max(root.paddingTop + margin, origin[1] - height + dp(6))
        popup.showAtLocation(anchor, Gravity.TOP or Gravity.START, x, y)
    }

    /** App bar overflow: infrequent actions such as editing, deleting and appearance. */
    private fun overflow(label: String, vararg choices: Pair<String, () -> Unit>) =
        barAction(R.drawable.ic_more, label) { anchor -> menu(anchor, choices.toList()) }

    /** Sets the app bar title for a secondary screen; the content below does not repeat it. */
    private fun bar(title: String, subtitle: String? = null) {
        barTitle.text = title
        setTitle(title)
        barSubtitle.text = subtitle.orEmpty()
        barSubtitle.visibility = if (subtitle.isNullOrBlank()) View.GONE else View.VISIBLE
    }

    private fun barAction(icon: Int, label: String, handler: (View) -> Unit) {
        barActions.addView(iconAction(icon, label, handler = handler))
    }

    private fun navigation(compact: Boolean): LinearLayout {
        val route = stack.first().name
        return LinearLayout(this).apply {
            orientation = if (compact) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            background = colors.shape(colors.surface, 0f)
            gravity = if (compact) Gravity.CENTER else Gravity.TOP or Gravity.CENTER_HORIZONTAL
            setPadding(dp(8), dp(if (compact) 8 else 16), dp(8), dp(if (compact) 10 else 16))
            listOf(
                Triple("metrics", "Metrics", R.drawable.ic_metrics),
                Triple("home", "Workouts", R.drawable.ic_workouts),
                Triple("cardio", "Cardio", R.drawable.ic_cardio),
            ).forEachIndexed { index, (key, label, icon) ->
                val item = navItem(label, icon, key == route) { tab(key) }
                val params = if (compact) LinearLayout.LayoutParams(0, -2, 1f)
                    else LinearLayout.LayoutParams(-1, -2).apply { if (index > 0) topMargin = dp(12) }
                addView(item, params)
            }
        }
    }

    private fun navItem(label: String, icon: Int, selected: Boolean, handler: () -> Unit): LinearLayout = column().apply {
        gravity = Gravity.CENTER_HORIZONTAL
        minimumHeight = dp(56)
        setPadding(0, dp(2), 0, dp(2))
        isSelected = selected
        isClickable = true
        isFocusable = true
        background = colors.touch(Color.TRANSPARENT, dp(16f))
        contentDescription = label
        if (Build.VERSION.SDK_INT >= 30) stateDescription = if (selected) "Selected" else null
        val indicator = FrameLayout(this@MainActivity).apply {
            background = colors.shape(if (selected) colors.tint else Color.TRANSPARENT, dp(16f))
            addView(ImageView(this@MainActivity).apply {
                setImageResource(icon)
                imageTintList = ColorStateList.valueOf(if (selected) colors.text else colors.secondary)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
        }
        addView(indicator, LinearLayout.LayoutParams(dp(60), dp(32)))
        addView(text(label, 13f, strong = selected, muted = !selected).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4) })
        setOnClickListener { handler() }
    }

    // Widgets

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun text(value: CharSequence, size: Float = BODY, strong: Boolean = false, muted: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(if (muted) colors.secondary else colors.text)
            includeFontPadding = false
            setLineSpacing(dp(3f), 1f)
            typeface = barlow(if (!strong) 400 else if (size >= HEADING) 600 else 500)
            fontFeatureSettings = "tnum"
            letterSpacing = when {
                size >= 22 -> -.01f
                size < 15 -> .01f
                else -> 0f
            }
        }

    private fun heading(label: String, size: Float = HEADING): TextView = text(label, size, strong = true).apply {
        if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
    }

    private fun section(parent: LinearLayout, label: String) = parent.block(heading(label), 30, 10)

    private fun LinearLayout.block(view: View, top: Int = 0, bottom: Int = 0) {
        addView(view, LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(top), 0, dp(bottom)) })
    }

    private fun rule(parent: LinearLayout) {
        parent.addView(View(this).apply { setBackgroundColor(colors.divider); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO },
            LinearLayout.LayoutParams(-1, dp(1)))
    }

    private fun panel(): LinearLayout = column().apply {
        setPadding(dp(16), dp(16), dp(16), dp(16))
        background = colors.shape(colors.surface, dp(16f), colors.divider)
    }

    private fun action(
        label: String, primary: Boolean = false, tonal: Boolean = false, compact: Boolean = false,
        danger: Boolean = false, handler: () -> Unit
    ): Button = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = if (compact) 15f else 16f
        setTextColor(if (danger) colors.error else if (primary) colors.onPrimary else colors.text)
        typeface = barlow(600)
        stateListAnimator = null
        minHeight = dp(48)
        minWidth = dp(48)
        setPadding(dp(if (compact) 12 else 16), dp(8), dp(if (compact) 12 else 16), dp(8))
        background = colors.touch(
            if (primary) colors.primary else if (tonal) colors.raised else colors.surface,
            dp(12f), if (primary || tonal) Color.TRANSPARENT else colors.outline
        )
        setOnClickListener { handler() }
    }

    /** Quiet text-style action for low-stakes, rarely used commands. */
    private fun quiet(label: String, danger: Boolean = false, handler: () -> Unit): Button = action(label, compact = true, danger = danger, handler = handler).apply {
        background = colors.touch(Color.TRANSPARENT, dp(12f))
        setTextColor(if (danger) colors.error else colors.accent)
        setPadding(dp(8), dp(8), dp(8), dp(8))
    }

    private fun actions(vararg actions: View): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        actions.forEachIndexed { index, button ->
            addView(button, LinearLayout.LayoutParams(0, -2, 1f).apply { if (index > 0) marginStart = dp(8) })
        }
    }

    private fun iconAction(icon: Int, label: String, tint: Int = colors.text, handler: (View) -> Unit): ImageButton =
        ImageButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            scaleType = ImageView.ScaleType.CENTER
            setPadding(0, 0, 0, 0)
            setImageResource(icon)
            imageTintList = ColorStateList.valueOf(tint)
            background = colors.touch(Color.TRANSPARENT, dp(12f))
            contentDescription = label
            tooltipText = label
            setOnClickListener(handler)
        }

    private fun row(
        title: CharSequence, subtitle: CharSequence? = null, detail: CharSequence? = null, tag: String? = null,
        leading: Drawable? = null, description: String? = null, onClick: (() -> Unit)? = null
    ): LinearLayout = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(56)
        setPadding(dp(4), dp(12), dp(4), dp(12))
        if (leading != null) addView(ImageView(this@MainActivity).apply {
            setImageDrawable(leading)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(12), dp(12)).apply { marginEnd = dp(12) })
        val lines = column()
        val head = LinearLayout(this@MainActivity).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(text(title, ROW, strong = true), if (tag != null) LinearLayout.LayoutParams(-2, -2) else LinearLayout.LayoutParams(0, -2, 1f))
        if (tag != null) {
            head.addView(text(tag, 12f, strong = true).apply {
                setTextColor(colors.accent)
                background = colors.shape(colors.tint, dp(6f))
                setPadding(dp(7), dp(3), dp(7), dp(3))
            }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) })
        }
        lines.addView(head)
        if (!subtitle.isNullOrEmpty()) lines.block(text(subtitle, CAPTION, muted = true), 5)
        if (!detail.isNullOrEmpty()) lines.block(text(detail, CAPTION, muted = true), 5)
        addView(lines, LinearLayout.LayoutParams(0, -2, 1f))
        if (description != null) contentDescription = description
        if (onClick != null) {
            background = colors.touch(colors.ground, dp(8f))
            isFocusable = true
            isClickable = true
            setOnClickListener { onClick() }
        }
    }

    private fun titled(parent: LinearLayout, title: String) = parent.block(heading(title, TITLE), 0, 16)

    private fun empty(parent: LinearLayout, note: String) {
        rule(parent)
        parent.block(text(note, 15f, muted = true), 14, 4)
    }

    private fun inputBox(type: Int, size: Float = 17f): EditText = EditText(this).apply {
        id = View.generateViewId()
        isSaveEnabled = false
        textSize = size
        inputType = type
        typeface = barlow(400)
        fontFeatureSettings = "tnum"
        setTextColor(colors.text)
        setHintTextColor(colors.secondary)
        setPadding(dp(13), dp(11), dp(13), dp(11))
        minHeight = dp(48)
        background = colors.shape(colors.ground, dp(8f), colors.outline)
        if (Build.VERSION.SDK_INT >= 29) textCursorDrawable = colors.shape(colors.primary, 0f).apply { setSize(dp(2), dp(20)) }
        setOnFocusChangeListener { _, focus ->
            if (helpers[this]?.visibility == View.VISIBLE) return@setOnFocusChangeListener
            background = colors.shape(colors.ground, dp(8f), if (focus) colors.primary else colors.outline, dp(if (focus) 2 else 1))
        }
    }

    private fun helperFor(input: EditText): TextView = text("", CAPTION).apply {
        setTextColor(colors.error)
        visibility = View.GONE
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_ASSERTIVE
    }.also { helpers[input] = it }

    private fun field(
        parent: LinearLayout, title: String, key: String, initial: String = "", type: Int = InputType.TYPE_CLASS_TEXT,
        multiline: Boolean = false, hint: String? = null
    ): EditText {
        val input = inputBox(if (multiline) type or InputType.TYPE_TEXT_FLAG_MULTI_LINE else type).apply {
            setText(draft(key, initial))
            if (!multiline) setSingleLine(true) else { minLines = 3; gravity = Gravity.TOP or Gravity.START }
            this.hint = hint
        }
        input.onText { remember(key, initial, it); clearFieldError(input) }
        parent.block(text(title, LABEL, muted = true).apply { labelFor = input.id }, 10, 6)
        parent.block(input)
        parent.block(helperFor(input), 6)
        return input
    }

    /** Number input flanked by decrease and increase buttons, for one-handed adjustments between sets. [floor] limits the buttons, null for none. */
    private fun stepper(
        parent: LinearLayout, title: String, unit: String?, key: String, initial: String, step: Double, type: Int, floor: Double? = 0.0,
    ): EditText {
        val input = inputBox(type, 20f).apply {
            setText(draft(key, initial))
            setSingleLine(true)
            typeface = barlow(500)
            gravity = Gravity.CENTER
            setSelectAllOnFocus(true)
            hint = "0"
        }
        input.onText { remember(key, initial, it); clearFieldError(input) }
        fun nudge(sign: Int) {
            val current = input.numeric() ?: 0.0
            val next = (current + sign * step).let { if (floor != null) max(floor, it) else it }
            input.setText(inputNumber(next))
            input.setSelection(input.text.length)
        }
        val label = column().apply {
            addView(text(title, LABEL, strong = true).apply { labelFor = input.id })
            if (unit != null) addView(text(unit, 12f, muted = true), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(3) })
        }
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(label, LinearLayout.LayoutParams(dp(72), -2))
        val stepColors = colors.touch(colors.raised, dp(12f))
        row.addView(iconAction(R.drawable.ic_minus, "Decrease ${title.lowercase(Locale.getDefault())}") { nudge(-1) }.apply { background = stepColors })
        row.addView(input, LinearLayout.LayoutParams(0, dp(48), 1f).apply { setMargins(dp(8), 0, dp(8), 0) })
        row.addView(iconAction(R.drawable.ic_plus, "Increase ${title.lowercase(Locale.getDefault())}") { nudge(1) }.apply {
            background = colors.touch(colors.raised, dp(12f))
        })
        parent.block(row, 8)
        parent.block(helperFor(input).apply { setPadding(dp(72 + 56), 0, 0, 0) }, 4)
        return input
    }

    /** Filter chip: a toggle that reads as a compact tag rather than a full-width checkbox row. */
    private fun chip(label: String, key: String, initial: Boolean, description: String = label): CheckBox = CheckBox(this).apply {
        isSaveEnabled = false
        text = label
        contentDescription = description
        isChecked = draft(key, initial.toString()).toBoolean()
        buttonDrawable = null
        textSize = LABEL
        typeface = barlow(500)
        setTextColor(colors.text)
        minHeight = dp(48)
        gravity = Gravity.CENTER
        compoundDrawablePadding = dp(6)
        setPadding(dp(14), 0, dp(16), 0)
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_checked), colors.shape(colors.tint, dp(12f), colors.primary))
            addState(intArrayOf(), colors.shape(Color.TRANSPARENT, dp(12f), colors.outline))
        }
        fun mark() {
            val check = if (isChecked) getDrawable(R.drawable.ic_check)!!.mutate().apply { setTint(colors.text); setBounds(0, 0, dp(18), dp(18)) } else null
            setCompoundDrawablesRelative(check, null, null, null)
            setPadding(dp(if (isChecked) 10 else 14), 0, dp(16), 0)
        }
        mark()
        setOnCheckedChangeListener { _, checked ->
            remember(key, initial.toString(), checked.toString())
            mark()
        }
    }

    private fun chips(vararg items: View): LinearLayout = LinearLayout(this).apply {
        items.forEachIndexed { index, item ->
            addView(item, LinearLayout.LayoutParams(-2, -2).apply { if (index > 0) marginStart = dp(8) })
        }
    }

    /** Dropdown-style button that opens a single-choice dialog. Calls [update] once with the resolved value. */
    private fun dropdown(
        label: String, key: String, options: Map<String, String>, initial: String,
        display: (String) -> String = { options[it] ?: "Select" }, update: (String) -> Unit
    ): Button {
        var current = draft(key, initial).takeIf { it in options } ?: initial
        val button = action(display(current)) {}.apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setTextColor(colors.text)
            val chevron = getDrawable(R.drawable.ic_expand)!!.mutate().apply { setTint(colors.secondary); setBounds(0, 0, dp(20), dp(20)) }
            setCompoundDrawablesRelative(null, null, chevron, null)
            compoundDrawablePadding = dp(8)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            contentDescription = "$label, ${display(current)}"
        }
        button.setOnClickListener {
            val entries = options.entries.toList()
            AlertDialog.Builder(this).setTitle(label)
                .setSingleChoiceItems(entries.map { it.value }.toTypedArray(), entries.indexOfFirst { it.key == current }) { dialog, index ->
                    current = entries[index].key
                    remember(key, initial, current)
                    button.text = display(current)
                    button.contentDescription = "$label, ${display(current)}"
                    dialog.dismiss()
                    update(current)
                }.setNegativeButton("Cancel", null).show()
        }
        update(current)
        return button
    }

    private fun choose(parent: LinearLayout, label: String, key: String, options: Map<String, String>, initial: String, update: (String) -> Unit): Button {
        val button = dropdown(label, key, options, initial, update = update)
        parent.block(text(label, LABEL, muted = true), 10, 6)
        parent.block(button, 0, 8)
        return button
    }

    /** Two or three mutually exclusive options shown side by side. */
    private fun segmented(parent: LinearLayout, label: String, key: String, options: Map<String, String>, initial: String, update: (String) -> Unit) {
        var current = draft(key, initial)
        val buttons = mutableListOf<Pair<String, Button>>()
        fun paint() = buttons.forEach { (value, button) ->
            val on = value == current
            button.isSelected = on
            button.background = colors.touch(if (on) colors.tint else colors.surface, dp(12f), if (on) colors.primary else colors.outline)
            button.setTextColor(if (on) colors.text else colors.secondary)
            if (Build.VERSION.SDK_INT >= 30) button.stateDescription = if (on) "Selected" else "Not selected"
        }
        options.forEach { (value, name) ->
            buttons.add(value to action(name, compact = true) {
                current = value
                remember(key, initial, value)
                paint()
                update(value)
            })
        }
        paint()
        update(current)
        parent.block(text(label, LABEL, muted = true), 10, 6)
        val row = actions(*buttons.map { it.second }.toTypedArray()).apply { isBaselineAligned = false }
        buttons.forEach { (_, button) -> button.layoutParams.height = LinearLayout.LayoutParams.MATCH_PARENT }
        parent.block(row, 0, 8)
    }

    private fun confirm(title: String, body: String, verb: String = "Delete", action: () -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setMessage(body).setNegativeButton("Cancel", null)
            .setPositiveButton(verb) { _, _ -> transact(action) }.show()
    }

    private fun EditText.onText(action: (String) -> Unit) {
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(value: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(value: CharSequence?, start: Int, before: Int, count: Int) { action(value.toString()) }
            override fun afterTextChanged(value: Editable?) = Unit
        })
    }

    private fun EditText.numeric() = text.toString().trim().replace(',', '.').toDoubleOrNull()

    private fun inputNumber(value: Double): String = if (value % 1 == 0.0) value.toLong().toString() else decimal(value).replace(',', '.')

    private fun View.scrollIntoView() {
        var y = 0
        var view: View = this
        while (view !== scroll) {
            y += view.top
            view = view.parent as? View ?: return
        }
        scroll.smoothScrollTo(0, max(0, y - dp(12)))
    }

    private fun findWorkout(screen: Screen) = store.workouts.find { it.id == screen.workout }
    private fun findClass(id: String?) = store.exerciseClasses.find { it.id == id }
    private fun findExercise(screen: Screen, workout: Workout) = workout.exercises.find { it.id == screen.item }

    private fun unavailable() {
        bar("Not found")
        content.block(text("This entry was deleted or could not be loaded.", BODY, muted = true))
    }

    // Training helpers

    /**
     * Exercises with work sets before this one in the workout on [day], by first work set; mirrors Progress.sessionsFor.
     * With no sets on that day yet, everything already done that day counts as earlier. Stretches never count, and a
     * stretch has no earlier exercises.
     */
    private fun priorExercises(workout: Workout, exercise: Exercise, day: String): List<Exercise> {
        if (isStretch(exercise)) return emptyList()
        val workSets = workout.exercises.filterNot(::isStretch).flatMap { entry ->
            entry.sets.filter { !it.isWarmup && dayKey(it.loggedAt) == day }.map { entry to it.loggedAt }
        }.sortedBy { it.second }
        val latest = workSets.indexOfLast { it.first.id == exercise.id }
        return workSets.take(if (latest < 0) workSets.size else latest).map { it.first }
            .filter { it.id != exercise.id }.distinctBy { it.id }
    }

    private fun isStretch(exercise: Exercise) = findClass(exercise.exerciseId)?.stretch == true

    private fun orderOf(workout: Workout, exercise: Exercise, day: String) =
        priorExercises(workout, exercise, day).map { findClass(it.exerciseId)?.name ?: it.exerciseId }

    private fun today() = dayKey(System.currentTimeMillis())

    /** Anchor key for one exercise's sets in one workout on one day; shared by history rows, records and graph points. */
    private fun visitKey(workoutId: String, at: Long) = "visit:$workoutId:${dayKey(at)}"

    /** Last day this workout was trained, from its latest set. */
    private fun lastTrained(workout: Workout) = workout.endAt?.let { "Last trained ${calendarDay(it)}" } ?: "Not started"

    private fun orderLine(order: List<String>, size: Float = CAPTION, withCurrent: Boolean = true): TextView =
        text(orderText(order, colors, size, withCurrent), size, muted = true).apply { contentDescription = orderDescription(order) }

    private fun setLabel(set: SetEntry) = setLabel(set.weightKg, set.reps, set.seconds)

    private fun flags(set: SetEntry) = listOfNotNull("Easy set".takeIf { set.isWarmup }, "Lost form".takeIf { set.dirtyLastRep })

    private fun topSet(sets: List<SetEntry>): SetEntry? = sets.filterNot { it.isWarmup }.ifEmpty { sets }.maxWithOrNull(
        compareBy<SetEntry> { it.seconds ?: if (it.weightKg > 0 && it.reps != null) estimatedMax(it.weightKg, it.reps) else 0.0 }
            .thenBy { it.reps ?: 0 }
    )

    private fun isRecord(records: List<Record>, set: SetEntry) =
        records.any { it.at == set.loggedAt && it.weightKg == set.weightKg && it.reps == set.reps && it.seconds == set.seconds }

    // Screens

    /**
     * The banner holds only today's controls: the app bar, the selected tab and each workout row already say where you
     * are and when you last trained, so the banner repeats none of it. With no workouts yet it adds New workout.
     */
    private fun home() {
        overflow("More options", "New workout" to { go(Screen("new-workout")) }, "Sort workouts" to { workoutOrder() },
            "Export history" to { exportHistory() }, "Appearance" to { appearance() }, "Check for updates" to { checkForUpdates() })
        val sortRecent = getPreferences(MODE_PRIVATE).getBoolean("sortRecent", true)
        val workouts = if (sortRecent) store.workouts.sortedByDescending { it.endAt ?: it.createdAt } else store.workouts
        val banner = SolarDial(this, colors).apply {
            background = colors.shape(colors.surface, dp(16f), colors.divider)
            clipToOutline = true
        }
        val launch = column().apply { setPadding(dp(12), dp(12), dp(12), dp(12)) }
        banner.addView(launch, FrameLayout.LayoutParams(-1, -2))
        launch.block(dailyControls())
        if (workouts.isEmpty()) launch.block(action("New workout", primary = true) { go(Screen("new-workout")) }, 12)
        content.block(banner, bottom = 16)
        content.block(consistency(), bottom = 16)
        val list = column()
        content.block(list)
        val reorder = DragReorder(list, scroll, ::liftRow) { from, to -> moveWorkout(workouts, from, to) }
        workouts.forEachIndexed { index, workout ->
            val summary = listOf(lastTrained(workout), quantity(workout.exercises.size, "exercise")).joinToString(" · ")
            val holder = column()
            rule(holder)
            val open = row(workout.name, summary) { go(Screen("workout", workout.id)) }.apply {
                background = colors.touch(Color.TRANSPARENT, dp(8f))
            }
            holder.block(open)
            list.block(holder)
            reorder.attach(open, holder) { workoutMoves(workouts, index, open) }
        }
    }

    /** Move choices for long presses that are not drags, such as the TalkBack action. */
    private fun workoutMoves(shown: List<Workout>, index: Int, anchor: View) {
        val choices = moveChoices(index, shown.lastIndex) { moveWorkout(shown, index, it) }
        if (choices.isNotEmpty()) menu(anchor, choices)
    }

    /** Move to top, up, down and to bottom for the item at [index] of a list ending at [last]. */
    private fun moveChoices(index: Int, last: Int, move: (Int) -> Unit) = buildList<Pair<String, () -> Unit>> {
        if (index > 1) add("Move to top" to { move(0) })
        if (index > 0) add("Move up" to { move(index - 1) })
        if (index < last) add("Move down" to { move(index + 1) })
        if (index < last - 1) add("Move to bottom" to { move(last) })
    }

    /** Saves [shown] with one workout moved as your order; moving while sorted by recent activity switches to it. */
    private fun moveWorkout(shown: List<Workout>, from: Int, to: Int) {
        transact {
            val prefs = getPreferences(MODE_PRIVATE)
            val wasRecent = prefs.getBoolean("sortRecent", true)
            val order = shown.map { it.id }.toMutableList()
            order.add(to, order.removeAt(from))
            try {
                store.reorderWorkouts(order)
                prefs.edit().putBoolean("sortRecent", false).apply()
            } finally {
                render(scroll.scrollY)
            }
            announce(if (wasRecent) "Workout moved. Workouts now keep your order." else "Workout moved.")
        }
    }

    /** Recent activity lifts the last trained workout to the top; your order keeps every workout where you put it. */
    private fun workoutOrder() {
        val prefs = getPreferences(MODE_PRIVATE)
        val names = arrayOf("Most recently trained first", "Your order (press and hold to move)")
        val current = if (prefs.getBoolean("sortRecent", true)) 0 else 1
        AlertDialog.Builder(this).setTitle("Sort workouts").setSingleChoiceItems(names, current) { dialog, index ->
            dialog.dismiss()
            if (index == current) return@setSingleChoiceItems
            prefs.edit().putBoolean("sortRecent", index == 0).apply()
            render(scroll.scrollY)
            announce(if (index == 0) "Workouts sorted by recent activity." else "Workouts kept in your order.")
        }.setNegativeButton("Cancel", null).show()
    }

    /** The raised look of a row picked up by [DragReorder]. */
    private fun liftRow(item: View, lifted: Boolean) {
        item.background = if (lifted) colors.shape(colors.raised, dp(12f), colors.primary) else null
        item.translationZ = if (lifted) dp(8f) else 0f
    }

    /**
     * Today's shakes as a stepper (− count +) and the body weight tile, each an icon over a small caption. The count badge
     * is drawn like today's calendar square: plain for none, then the one- and two-shake outlines.
     */
    private fun dailyControls(): View {
        val log = store.days.find { it.day == today() }
        val shakes = log?.shakes ?: 0
        val weight = log?.weightKg
        fun icon(resource: Int) = ImageView(this).apply {
            setImageResource(resource)
            imageTintList = ColorStateList.valueOf(colors.text)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        fun caption(value: String, strong: Boolean) = text(value, CAPTION, strong = strong, muted = !strong).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        val badge = text(shakes.toString(), CAPTION, strong = true, muted = shakes == 0).apply {
            typeface = barlow(600)
            gravity = Gravity.CENTER
            minWidth = dp(24)
            minHeight = dp(24)
            setPadding(dp(6), 0, dp(6), 0)
            background = if (shakes == 0) colors.shape(colors.raised, dp(6f))
                else colors.shape(colors.raised, dp(6f), shakeColor(colors, shakes), shakeStroke(shakes).roundToInt().coerceAtLeast(1))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        shakeBadge = badge
        val reading = column().apply {
            gravity = Gravity.CENTER
            isFocusable = true
            contentDescription = "Protein shakes today: " + if (shakes == 0) "none" else shakes.toString()
            addView(LinearLayout(this@MainActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(icon(R.drawable.ic_shake), LinearLayout.LayoutParams(dp(22), dp(22)))
                addView(badge, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) })
            }, LinearLayout.LayoutParams(-2, -2))
            addView(caption(if (shakes == 1) "Shake" else "Shakes", false), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4) })
        }
        val stepper = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64)
            setPadding(dp(4), dp(6), dp(4), dp(6))
            background = colors.shape(colors.surface, dp(12f), colors.outline)
            addView(iconAction(R.drawable.ic_minus, "Remove a protein shake") { changeShakes(-1) }.apply {
                isEnabled = shakes > 0
                alpha = if (shakes > 0) 1f else .38f
            })
            addView(reading, LinearLayout.LayoutParams(-2, -2).apply { setMargins(dp(4), 0, dp(4), 0) })
            addView(iconAction(R.drawable.ic_plus, "Add a protein shake") { changeShakes(1) })
        }

        val scale = column().apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(64)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = colors.touch(colors.surface, dp(12f), colors.outline)
            isClickable = true
            isFocusable = true
            contentDescription = weight?.let { "Body weight, ${bodyWeight(it)} today. Opens your weight log." } ?: "Log body weight"
            addView(icon(R.drawable.ic_scale), LinearLayout.LayoutParams(dp(22), dp(22)))
            addView(caption(weight?.let(::bodyWeight) ?: "Weight", weight != null), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4) })
            setOnClickListener { go(Screen("weight")) }
        }

        // Both tiles wrap their content over a shared 64 dp minimum, so large text grows them instead of clipping.
        return LinearLayout(this).apply {
            isBaselineAligned = false
            gravity = Gravity.CENTER_VERTICAL
            addView(stepper, LinearLayout.LayoutParams(-2, -2))
            addView(scale, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
        }
    }

    /** Adds or removes one of today's shakes. The badge and calendar update in place, so no message is shown. */
    private fun changeShakes(delta: Int) = transact {
        val day = today()
        val count = (store.days.find { it.day == day }?.shakes ?: 0) + delta
        if (count < 0) return@transact
        if (delta > 0) store.addShake(day) else store.setShakes(day, count)
        if (Build.VERSION.SDK_INT >= 30) root.performHapticFeedback(
            if (delta > 0) android.view.HapticFeedbackConstants.CONFIRM else android.view.HapticFeedbackConstants.KEYBOARD_TAP
        )
        render(scroll.scrollY)
        if (delta > 0) shakeBadge?.takeIf { ValueAnimator.areAnimatorsEnabled() }?.apply {
            scaleX = .6f
            scaleY = .6f
            animate().scaleX(1f).scaleY(1f).setDuration(320).setInterpolator(android.view.animation.OvershootInterpolator(3f)).start()
        }
        @Suppress("DEPRECATION")
        root.announceForAccessibility(if (count == 0) "No shakes today" else "${quantity(count, "shake")} today")
    }

    /** Corrects the shake count of an earlier day, reached from the calendar. */
    private fun editShakes(day: String) {
        val current = store.days.find { it.day == day }?.shakes ?: 0
        val options = (0..max(3, current)).toList()
        val labels = options.map { if (it == 0) "None" else quantity(it, "shake") }.toTypedArray()
        val date = calendarDay(dayNoon(day))
        AlertDialog.Builder(this).setTitle("Protein shakes · $date")
            .setSingleChoiceItems(labels, options.indexOf(current)) { dialog, index ->
                dialog.dismiss()
                if (options[index] == current) return@setSingleChoiceItems
                transact {
                    store.setShakes(day, options[index])
                    render(scroll.scrollY)
                    announce("Shakes updated for $date.")
                }
            }.setNegativeButton("Cancel", null).show()
    }

    /** What happened on one day: workouts, cardio sessions, body weight and protein shakes, as tappable entries. */
    private fun dayEntries(at: Long): List<Pair<String, () -> Unit>> {
        val key = dayKey(at)
        val lifts = store.workouts.mapNotNull { workout ->
            val sets = workout.exercises.sumOf { entry -> entry.sets.count { dayKey(it.loggedAt) == key } }
            if (sets == 0) null else "${workout.name} · ${quantity(sets, "set")}" to { go(Screen("workout", workout.id)) }
        }
        val runs = store.cardio.filter { dayKey(it.at) == key }.sortedBy { it.at }.map { session ->
            val name = activities[session.activity] ?: session.activity.replace('-', ' ')
            val facts = listOfNotNull(name, session.distanceKm?.let { "${decimal(it)} km" }, elapsed(session.durationSeconds)).joinToString(" · ")
            facts to {
                pendingFocus = "cardio:${session.id}"
                tab("cardio")
            }
        }
        val body = store.days.find { it.day == key }?.let { log ->
            listOfNotNull(
                log.weightKg?.let { kg ->
                    "Body weight · ${bodyWeight(kg)}" to {
                        pendingFocus = "day:$key"
                        go(Screen("weight"))
                    }
                },
                log.shakes.takeIf { it > 0 }?.let { quantity(it, "protein shake") to { editShakes(key) } },
            )
        }.orEmpty()
        return lifts + runs + body
    }

    /** Calendar of the past year. Workouts are red-orange squares, cardio amber, both a split square; shake days are outlined. */
    private fun consistency(): LinearLayout {
        val days = mutableMapOf<String, DayActivity>()
        store.workouts.forEach { workout ->
            workout.exercises.forEach { entry ->
                entry.sets.forEach { set ->
                    val key = dayKey(set.loggedAt)
                    val day = days[key] ?: DayActivity(0, 0.0)
                    days[key] = day.copy(sets = day.sets + 1)
                }
            }
        }
        store.cardio.forEach { session ->
            val key = dayKey(session.at)
            val day = days[key] ?: DayActivity(0, 0.0)
            days[key] = day.copy(cardioMinutes = day.cardioMinutes + session.durationSeconds / 60)
        }
        store.days.forEach { log ->
            val day = days[log.day] ?: DayActivity(0, 0.0)
            days[log.day] = day.copy(shakes = log.shakes, weighed = log.weightKg != null)
        }
        val box = panel()
        val metrics = ConsistencyMetrics(this)
        val grid = ConsistencyGrid(this, colors, metrics, days, describe = { at ->
            val entries = dayEntries(at).joinToString("; ") { it.first }.ifEmpty { "nothing logged" }
            "${calendarDay(at)}: $entries"
        }) { at, _ ->
            val key = dayKey(at)
            // A day with nothing logged offers to backfill what can be logged for a past day.
            val entries = dayEntries(at).ifEmpty {
                listOf(
                    "Log protein shakes" to { editShakes(key) },
                    "Log body weight" to { go(Screen("weight", item = key)) },
                )
            }
            if (entries.size == 1) entries.single().second()
            else AlertDialog.Builder(this).setTitle(calendarDay(at))
                .setItems(entries.map { it.first }.toTypedArray()) { _, index -> entries[index].second() }
                .setNegativeButton("Cancel", null).show()
        }
        val weeks = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(grid)
            addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
                override fun onLayoutChange(view: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                    view.removeOnLayoutChangeListener(this)
                    (view as android.widget.HorizontalScrollView).scrollTo(grid.width, 0)
                }
            })
        }
        box.block(LinearLayout(this).apply {
            addView(DayLabels(this@MainActivity, colors, metrics), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
            addView(weeks, LinearLayout.LayoutParams(0, -2, 1f))
        })
        return box
    }

    private fun workoutEditor(screen: Screen) {
        val existing = findWorkout(screen)
        if (screen.name == "edit-workout" && existing == null) return unavailable()
        bar(if (existing != null) "Edit workout" else "New workout")
        var routineId = ""
        val name = field(content, "Workout name", "name", existing?.name.orEmpty(), hint = "e.g. Upper body")
        if (existing == null && store.routines.isNotEmpty()) {
            val choices = linkedMapOf("" to "Empty workout").apply { store.routines.forEach { put(it.id, it.name) } }
            choose(content, "Start from", "routine", choices, "") { next ->
                val previous = store.routines.find { it.id == routineId }
                if (name.text.isBlank() || name.text.toString() == previous?.name) name.setText(store.routines.find { it.id == next }?.name.orEmpty())
                routineId = next
            }
        }
        content.block(action(if (existing == null) "Create workout" else "Save name", primary = true) {
            transact {
                val value = name.text.toString().trim()
                if (existing != null) {
                    if (value.isEmpty()) throw FieldError(name, "Enter a name for the workout.")
                    store.renameWorkout(existing.id, value)
                    leave()
                    announce("Workout name updated.")
                } else {
                    val new = store.createWorkout(value.ifBlank { null }, routineId.ifBlank { null })
                    replaceTop(Screen("workout", new.id))
                    announce("Workout created.")
                }
            }
        }, 14)
        if (existing != null) content.addView(quiet("Delete workout", danger = true) {
            confirm("Delete workout?", "This removes the workout and every set in it.") {
                store.deleteWorkout(existing.id)
                tab("home")
                announce("Workout deleted.")
            }
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10) })
    }

    private fun workout(screen: Screen) {
        val workout = findWorkout(screen) ?: return unavailable()
        bar(workout.name, lastTrained(workout))
        barAction(R.drawable.ic_graph, "Workout progress") { go(Screen("graph-workout", workout.id)) }
        overflow("Workout options",
            "Add exercise" to { go(Screen("picker", workout.id)) },
            "Rename workout" to { go(Screen("edit-workout", workout.id)) },
            "Delete workout" to {
                confirm("Delete workout?", "This removes the workout and every set logged in it.") {
                    store.deleteWorkout(workout.id)
                    tab("home")
                    announce("Workout deleted.")
                }
            })
        if (workout.exercises.isEmpty()) empty(content, "No exercises yet. Add one from the ⋮ menu.")
        val list = column()
        content.block(list)
        val reorder = DragReorder(list, scroll, ::liftRow) { from, to ->
            transact {
                val order = workout.exercises.map { it.id }.toMutableList()
                order.add(to, order.removeAt(from))
                try {
                    store.reorderExercises(workout.id, order)
                } finally {
                    render(scroll.scrollY)
                }
                announce("Exercise moved.")
            }
        }
        workout.exercises.forEachIndexed { index, item ->
            val name = findClass(item.exerciseId)?.name ?: item.exerciseId
            val holder = column()
            rule(holder)
            val lastDay = item.sets.maxOfOrNull { it.loggedAt }?.let(::dayKey)
            val recent = item.sets.filter { dayKey(it.loggedAt) == lastDay }
            val label = if (recent.isEmpty()) "No sets yet"
                else listOfNotNull(calendarDay(recent.first().loggedAt), quantity(recent.size, "set"), topSet(recent)?.let { "top ${setLabel(it)}" }).joinToString(" · ")
            val entry = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            val open = row(name, label) { go(Screen("exercise", workout.id, item.id)) }.apply {
                background = colors.touch(Color.TRANSPARENT, dp(8f))
            }
            entry.addView(open, LinearLayout.LayoutParams(0, -2, 1f))
            val more = iconAction(R.drawable.ic_more, "Options for $name", colors.secondary) { anchor ->
                exerciseOptions(workout, item, index, anchor)
            }
            entry.addView(more, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(4) })
            holder.block(entry)
            list.block(holder)
            reorder.attach(open, holder) { exerciseOptions(workout, item, index, more) }
        }
    }

    private fun exerciseOptions(workout: Workout, item: Exercise, index: Int, anchor: View) {
        val choices = mutableListOf<Pair<String, () -> Unit>>()
        fun move(destination: Int) {
            transact {
                val order = workout.exercises.map { it.id }.toMutableList()
                order.add(destination, order.removeAt(index))
                store.reorderExercises(workout.id, order)
                render(scroll.scrollY)
                announce("Exercise moved.")
            }
        }
        choices.addAll(moveChoices(index, workout.exercises.lastIndex, ::move))
        choices.add("Remove exercise" to {
            confirm("Remove exercise?", "The sets for this exercise will be removed from this workout.", "Remove") {
                store.deleteExercise(workout.id, item.id)
                render(scroll.scrollY)
                announce("Exercise removed.")
            }
        })
        menu(anchor, choices)
    }

    private fun picker(screen: Screen) {
        val workout = findWorkout(screen) ?: return unavailable()
        bar("Add exercise", workout.name)
        val search = field(content, "Search", "query", hint = "Exercise name")
        content.addView(quiet("Create a new exercise") { go(Screen("new-class", workout.id)) },
            LinearLayout.LayoutParams(-2, -2).apply { setMargins(0, dp(2), 0, dp(12)) })
        val pickList = column()
        content.block(pickList)
        val sorted = store.exerciseClasses.sortedBy { it.name.lowercase(Locale.getDefault()) }
        val inWorkout = workout.exercises.mapTo(mutableSetOf()) { it.exerciseId }
        val recent = store.workouts.flatMap { entry -> entry.exercises.filter { it.sets.isNotEmpty() } }
            .sortedByDescending { it.sets.maxOf { set -> set.loggedAt } }
            .map { it.exerciseId }.distinct().filterNot { it in inWorkout }
            .mapNotNull(::findClass).take(5)
        fun add(item: ExerciseClass) = transact {
            val entry = store.addExercise(workout.id, item.id)
            replaceTop(Screen("exercise", workout.id, entry.id))
        }
        fun list(items: List<ExerciseClass>) = items.forEach { item ->
            rule(pickList)
            val tags = listOfNotNull("Stretch".takeIf { item.stretch }, "Timed".takeIf { item.type == "timed" })
            pickList.block(row(item.name, tags.joinToString(" · ").ifEmpty { null }) { add(item) })
        }
        fun filter(query: String) {
            pickList.removeAllViews()
            val trimmed = query.trim()
            if (trimmed.isEmpty() && recent.isNotEmpty()) {
                pickList.block(heading("Recent", 15f).apply { setTextColor(colors.secondary) }, 8, 8)
                list(recent)
                pickList.block(heading("All exercises", 15f).apply { setTextColor(colors.secondary) }, 24, 8)
            }
            val visible = sorted.filter { it.name.contains(trimmed, ignoreCase = true) }
            if (visible.isEmpty()) empty(pickList, "No exercise matches “$trimmed”.")
            list(visible)
        }
        filter(search.text.toString())
        search.onText { filter(it) }
    }

    /** One day's sets of an exercise within one workout. The history list shows these newest first. */
    private class Visit(val workout: Workout, val entries: List<Pair<Exercise, SetEntry>>) {
        val at = entries.maxOf { it.second.loggedAt }
        val sets get() = entries.map { it.second }
    }

    /**
     * The log page: today's logging panel and sets on top, then personal bests and a read-only history of
     * every earlier day this exercise was trained, in any workout. Records and graph points jump into the history.
     */
    private fun exercise(screen: Screen) {
        val workout = findWorkout(screen) ?: return unavailable()
        val exercise = findExercise(screen, workout) ?: return unavailable()
        val item = findClass(exercise.exerciseId) ?: return unavailable()
        bar(item.name, workout.name)
        barAction(R.drawable.ic_graph, "Exercise progress") { go(Screen("graph-exercise", workout.id, exercise.id)) }
        overflow("Exercise options", "Edit exercise details" to { go(Screen("edit-class", workout.id, exercise.id)) })

        val today = today()
        val todaySets = exercise.sets.filter { dayKey(it.loggedAt) == today }
        val order = orderOf(workout, exercise, today)
        val context = contextId(priorExercises(workout, exercise, today).map { it.exerciseId })
        val progress = store.exerciseProgress(item.id)
        val records = progress.best.filter { it.contextId == context }
        val visits = store.workouts.flatMap { past ->
            past.exercises.filter { it.exerciseId == item.id }
                .flatMap { entry -> entry.sets.map { entry to it } }
                .filterNot { (entry, set) -> entry.id == exercise.id && dayKey(set.loggedAt) == today }
                .groupBy { (_, set) -> dayKey(set.loggedAt) }
                .values.map { entries -> Visit(past, entries.sortedBy { it.second.loggedAt }) }
        }.sortedByDescending { it.at }

        if (!item.stretch) content.block(orderLine(order, LABEL), 0, 12)

        val log = panel()
        log.block(heading("Set ${todaySets.size + 1}"))
        val last = visits.firstOrNull()
        if (last != null) {
            val work = last.sets.filterNot { it.isWarmup }.ifEmpty { last.sets }
            val summary = SpannableStringBuilder().apply {
                append("Last time · ${calendarDay(last.at)}   ")
                setSpan(ForegroundColorSpan(colors.secondary), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                append(work.joinToString(" · ") { setLabel(it) })
            }
            log.block(text(summary, LABEL), 10)
            val previousOrder = orderOf(last.workout, last.entries.first().first, dayKey(last.at))
            if (previousOrder != order) log.block(text(SpannableStringBuilder("Different order: ").append(orderText(previousOrder, colors, CAPTION)), CAPTION, muted = true).apply {
                contentDescription = "Different order last time: ${orderDescription(previousOrder)}"
            }, 4)
        }
        // The steppers start from the very last set logged for this exercise, in any workout.
        val seed = store.workouts.flatMap { past -> past.exercises.filter { it.exerciseId == item.id }.flatMap { it.sets } }
            .maxByOrNull { it.loggedAt }
        val target = text("", CAPTION, muted = true)
        log.block(target, 4)
        val form = setFields(log, item.type, seed, false)
        fun updateTarget() {
            if (records.isEmpty()) {
                target.text = if (progress.best.isEmpty()) "" else "First time in this order."
                target.visibility = if (target.text.isEmpty()) View.GONE else View.VISIBLE
                return
            }
            val weight = form.weight?.numeric() ?: 0.0
            val heavier = records.filter { it.weightKg >= weight }
            val at = if (weight > 0) " at ${decimal(weight)} kg" else ""
            target.text = if (item.type == "timed") {
                heavier.maxOfOrNull { it.seconds ?: 0.0 }?.let { SpannableStringBuilder("Record to beat$at: ").append(elapsed(it), ForegroundColorSpan(colors.text), 0) }
                    ?: "Any hold$at is a new best."
            } else {
                heavier.maxOfOrNull { it.reps ?: 0 }?.let { SpannableStringBuilder("Record to beat$at: ").append(quantity(it, "rep"), ForegroundColorSpan(colors.text), 0) }
                    ?: "Any set$at is a new best."
            }
            target.visibility = View.VISIBLE
        }
        updateTarget()
        form.weight?.onText { updateTarget() }
        fun addSet() = transact {
            val set = saveSet(workout.id, exercise.id, form)
            val after = store.exerciseProgress(item.id).best.filter { it.contextId == context }
            val best = records.isNotEmpty() && !set.isWarmup && !set.dirtyLastRep && isRecord(after, set)
            forget("weight", "reps", "seconds", "easy", "form")
            hideKeyboard()
            render(scroll.scrollY)
            announce(if (best) "New best: ${setLabel(set)}" else "Set ${todaySets.size + 1} added.")
        }
        (form.seconds ?: form.reps)?.apply {
            imeOptions = EditorInfo.IME_ACTION_DONE
            setOnEditorActionListener { _, id, event ->
                val enter = event?.keyCode == android.view.KeyEvent.KEYCODE_ENTER
                if (enter && event?.action != android.view.KeyEvent.ACTION_DOWN) return@setOnEditorActionListener true
                if (id == EditorInfo.IME_ACTION_DONE || enter) { addSet(); true } else false
            }
        }
        log.block(action("Add set", primary = true) { addSet() }, 14)
        content.block(log)

        section(content, "Today")
        val todayGroup = column().apply { tag = "today's sets" }
        anchors[visitKey(workout.id, System.currentTimeMillis())] = todayGroup
        content.block(todayGroup)
        if (todaySets.isEmpty()) empty(todayGroup, "No sets logged today.")
        todaySets.forEach { set ->
            rule(todayGroup)
            todayGroup.block(setRow(workout, exercise, set, progress.best))
        }

        section(content, "Personal bests")
        if (progress.best.isEmpty()) empty(content, "Bests appear after your first work set without the Easy set or Lost form tag.")
        progress.best.groupBy { it.contextId }.entries.sortedByDescending { it.key == context }.forEach { (_, group) ->
            rule(content)
            group.first().order?.let { content.block(orderLine(it), 12, 2) }
            group.forEach { record ->
                val label = setLabel(record.weightKg, record.reps, record.seconds)
                content.block(row(label, calendarDay(record.at), description = "$label on ${calendarDay(record.at)}. Shows that day in history.") {
                    focusOn(visitKey(record.workoutId, record.at))
                })
            }
        }

        section(content, "History")
        if (visits.isEmpty()) empty(content, "Earlier days of this exercise appear here.")
        visits.forEach { visit ->
            rule(content)
            val title = "${calendarDay(visit.at)} · ${visit.workout.name}"
            val group = column().apply {
                tag = "sets from $title"
                setPadding(dp(4), 0, dp(4), dp(4))
            }
            group.block(text(title, 15f, strong = true).apply { if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true }, 14, 2)
            if (!item.stretch) group.block(orderLine(orderOf(visit.workout, visit.entries.first().first, dayKey(visit.at))), 4, 2)
            visit.entries.forEach { (entry, set) -> group.block(setRow(visit.workout, entry, set, progress.best)) }
            anchors[visitKey(visit.workout.id, visit.at)] = group
            content.block(group)
        }

        section(content, "Muscles")
        val muscles = item.muscles.map { id -> store.muscles.find { it.id == id }?.name ?: id }
        if (muscles.isEmpty()) empty(content, "None selected.")
        else content.block(text(muscles.joinToString(" · "), 15f))

        section(content, "Form")
        if (item.notes.isNotBlank()) content.block(text(markdown(item.notes), 15f), 0, 8)
        item.images.forEachIndexed { index, path ->
            val bitmap = decodeImage(path) ?: return@forEachIndexed
            content.block(ImageView(this).apply {
                adjustViewBounds = true
                setImageBitmap(bitmap)
                clipToOutline = true
                background = colors.shape(colors.surface, dp(12f))
                contentDescription = "${item.name} form reference ${index + 1}"
            }, 4, 8)
        }
        if (item.notes.isBlank() && item.images.isEmpty()) content.block(text("No form notes yet.", 15f, muted = true), 0, 4)
        val formAction = if (item.notes.isBlank() && item.images.isEmpty()) "Add form notes" else "Edit form notes"
        content.addView(quiet(formAction) { go(Screen("edit-class", workout.id, exercise.id)) }, LinearLayout.LayoutParams(-2, -2))
    }

    /** Read-only set row. Editing and deletion live behind its overflow button. */
    private fun setRow(workout: Workout, exercise: Exercise, set: SetEntry, records: List<Record>): LinearLayout {
        val label = setLabel(set)
        val details = (listOf(clock(set.loggedAt)) + flags(set)).joinToString(" · ")
        val record = !set.isWarmup && !set.dirtyLastRep && isRecord(records, set)
        return LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(row(label, details, tag = if (record) "Best" else null), LinearLayout.LayoutParams(0, -2, 1f))
            addView(iconAction(R.drawable.ic_more, "Options for $label at ${clock(set.loggedAt)}", colors.secondary) { anchor ->
                menu(anchor, listOf(
                    "Edit set" to { go(Screen("edit-set", workout.id, "${exercise.id}/${set.id}")) },
                    "Delete set" to {
                        confirm("Delete set?", "This removes $label from your history.") {
                            store.deleteSet(workout.id, exercise.id, set.id)
                            render(scroll.scrollY)
                            announce("Set deleted.")
                        }
                    },
                ))
            }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(4) })
        }
    }

    private fun setFields(container: LinearLayout, type: String, previous: SetEntry?, edit: Boolean): SetForm {
        val timed = type == "timed"
        val wide = resources.configuration.screenWidthDp >= 600
        val weightColumn = if (wide) column() else container
        val repsColumn = if (wide) column() else container
        val weight = if (timed) null else stepper(weightColumn, "Weight", "kg", "weight", previous?.weightKg?.takeIf { it > 0 }?.let(::inputNumber).orEmpty(), 2.5, decimalInput)
        val reps = if (timed) null else stepper(repsColumn, "Reps", null, "reps", previous?.reps?.toString().orEmpty(), 1.0, InputType.TYPE_CLASS_NUMBER)
        if (wide && !timed) container.block(LinearLayout(this).apply {
            addView(weightColumn, LinearLayout.LayoutParams(0, -2, 1f))
            addView(repsColumn, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(24) })
        })
        val seconds = if (timed) stepper(container, "Time", "seconds", "seconds", previous?.seconds?.let(::inputNumber).orEmpty(), 5.0, decimalInput) else null
        weight?.imeOptions = EditorInfo.IME_ACTION_NEXT
        val easy = chip("Easy set", "easy", edit && previous?.isWarmup == true, "Easy set, warm-up or light work")
        val lostForm = if (timed) null else chip("Lost form", "form", edit && previous?.dirtyLastRep == true, "Lost form on the last rep")
        container.block(if (lostForm != null) chips(easy, lostForm) else chips(easy), 10)
        return SetForm(weight, reps, seconds, easy, lostForm)
    }

    private fun saveSet(workout: String, exercise: String, form: SetForm, previous: SetEntry? = null, at: Long? = null): SetEntry {
        val weight = form.weight?.let {
            if (it.text.isBlank()) 0.0 else it.numeric()?.takeIf { value -> value in 0.0..10_000.0 } ?: throw FieldError(it, "Enter a weight in kg, such as 42.5.")
        } ?: previous?.weightKg ?: 0.0
        val reps = form.reps?.let {
            it.text.toString().trim().toIntOrNull()?.takeIf { value -> value in 1..10_000 } ?: throw FieldError(it, "Enter the number of reps, 1 or more.")
        }
        val seconds = form.seconds?.let {
            it.numeric()?.takeIf { value -> value > 0 && value <= 86_400 } ?: throw FieldError(it, "Enter the time in seconds, more than 0.")
        }
        return store.saveSet(workout, exercise, weight, reps, seconds, form.lostForm?.isChecked == true, form.easy.isChecked, previous?.id, at)
    }

    private fun editSet(screen: Screen) {
        val workout = findWorkout(screen) ?: return unavailable()
        val pair = screen.item.orEmpty().split("/", limit = 2)
        val exercise = workout.exercises.find { it.id == pair.firstOrNull() } ?: return unavailable()
        val set = exercise.sets.find { it.id == pair.getOrNull(1) } ?: return unavailable()
        val item = findClass(exercise.exerciseId) ?: return unavailable()
        bar("Edit set", item.name)
        val form = setFields(content, item.type, set, true)
        var at = set.loggedAt
        dateTime(content, set.loggedAt) { at = it }
        content.block(action("Save set", primary = true) {
            transact {
                saveSet(workout.id, exercise.id, form, set, at)
                leave()
                announce("Set updated.")
            }
        }, 16)
        content.addView(quiet("Delete set", danger = true) {
            confirm("Delete set?", "This removes the set from your history.") {
                store.deleteSet(workout.id, exercise.id, set.id)
                leave()
                announce("Set deleted.")
            }
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10) })
    }

    private fun dateTime(container: LinearLayout, initial: Long, change: (Long) -> Unit) {
        val value = draft("at", initial.toString()).toLongOrNull() ?: initial
        change(value)
        val instant = Calendar.getInstance().apply { timeInMillis = value }
        lateinit var dateButton: Button
        lateinit var timeButton: Button
        fun update() {
            dateButton.text = day(instant.timeInMillis)
            timeButton.text = clock(instant.timeInMillis)
            remember("at", initial.toString(), instant.timeInMillis.toString())
            change(instant.timeInMillis)
        }
        dateButton = action(day(value)) {
            DatePickerDialog(this, { _, year, month, date ->
                instant.set(year, month, date)
                update()
            }, instant.get(Calendar.YEAR), instant.get(Calendar.MONTH), instant.get(Calendar.DAY_OF_MONTH)).show()
        }
        timeButton = action(clock(value)) {
            TimePickerDialog(this, { _, hour, minute ->
                instant.set(Calendar.HOUR_OF_DAY, hour)
                instant.set(Calendar.MINUTE, minute)
                instant.set(Calendar.SECOND, 0)
                instant.set(Calendar.MILLISECOND, 0)
                update()
            }, instant.get(Calendar.HOUR_OF_DAY), instant.get(Calendar.MINUTE), android.text.format.DateFormat.is24HourFormat(this)).show()
        }
        dateButton.contentDescription = null
        container.block(text("Date and time", LABEL, muted = true), 12, 6)
        container.block(actions(dateButton, timeButton), 0, 8)
    }

    private fun classEditor(screen: Screen) {
        val workout = findWorkout(screen) ?: return unavailable()
        val exercise = findExercise(screen, workout)
        val item = exercise?.let { findClass(it.exerciseId) }
        if (screen.name == "edit-class" && item == null) return unavailable()
        bar(if (item == null) "Create exercise" else "Edit exercise", item?.name)
        val name = field(content, "Name", "name", item?.name.orEmpty())
        var type = "counted"
        segmented(content, "Track", "type", linkedMapOf("counted" to "Weight × reps", "timed" to "Time"), item?.type ?: "counted") { type = it }
        val stretch = chip("Stretch", "stretch", item?.stretch == true, "Stretch, left out of the exercise order")
        content.addView(stretch, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8) })
        content.block(text("Stretches are left out of the exercise order, so doing one never splits another exercise's graph.", CAPTION, muted = true), 6, 8)
        val notes = field(content, "Form notes", "notes", item?.notes.orEmpty(), multiline = true, hint = "A cue per line. **Bold** and *italic* work.")
        section(content, "Form images")
        val status = text(if (selectedPhoto != null) "New image selected." else quantity(item?.images?.size ?: 0, "reference image"), LABEL, muted = true)
        photoStatus = status
        content.block(status, 0, 8)
        content.block(action("Choose photo") { selectPhoto() })
        val clear = chip("Remove existing images", "clear-images", false)
        if (item?.images?.isNotEmpty() == true) content.addView(clear, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8) })
        section(content, "Muscles")
        val initialMuscles = item?.muscles.orEmpty().joinToString(",")
        val selected = draft("muscles", initialMuscles).split(",").filter { it.isNotEmpty() }.toMutableSet()
        lateinit var chooseMuscles: Button
        fun summary() = if (selected.isEmpty()) "Choose muscles" else store.muscles.filter { it.id in selected }.joinToString(", ") { it.name }
        chooseMuscles = action(summary()) {
            val muscles = store.muscles
            val pending = muscles.map { it.id in selected }.toBooleanArray()
            AlertDialog.Builder(this).setTitle("Muscles worked")
                .setMultiChoiceItems(muscles.map { it.name }.toTypedArray(), pending) { _, index, on -> pending[index] = on }
                .setNegativeButton("Cancel", null).setPositiveButton("Apply") { _, _ ->
                    selected.clear()
                    muscles.forEachIndexed { index, muscle -> if (pending[index]) selected.add(muscle.id) }
                    remember("muscles", initialMuscles, muscles.filter { it.id in selected }.joinToString(",") { it.id })
                    chooseMuscles.text = summary()
                }.show()
        }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }
        content.block(chooseMuscles)
        content.block(action(if (item == null) "Create and add" else "Save exercise", primary = true) {
            transact {
                if (name.text.isBlank()) throw FieldError(name, "Enter a name for the exercise.")
                val images = if (clear.isChecked) mutableListOf() else item?.images?.toMutableList() ?: mutableListOf()
                selectedPhoto?.let { images.add(readPhoto(it)) }
                val definition = store.saveExerciseClass(name.text.toString(), type, stretch.isChecked, selected.toList(), notes.text.toString(), images, item?.id)
                dropSelectedPhoto()
                if (item != null) {
                    leave()
                    announce("Exercise saved.")
                } else {
                    val new = store.addExercise(workout.id, definition.id)
                    replaceTop(Screen("exercise", workout.id, new.id), dropBelow = "picker")
                    announce("Exercise created and added.")
                }
            }
        }, 24)
    }

    private fun markdown(value: String): CharSequence {
        val html = value.lines().joinToString("<br>") { line ->
            val safe = line.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            val formatted = safe.replace(Regex("\\*\\*(.+?)\\*\\*"), "<b>$1</b>")
                .replace(Regex("\\*(.+?)\\*"), "<i>$1</i>")
                .replace(Regex("\\x60([^\\x60]+)\\x60"), "<tt>$1</tt>")
            when {
                formatted.startsWith("#") -> "<b>${formatted.trimStart('#').trim()}</b>"
                formatted.startsWith("- ") -> "• ${formatted.removePrefix("- ")}"
                else -> formatted
            }
        }
        return Html.fromHtml(html, Html.FROM_HTML_MODE_COMPACT)
    }

    @Suppress("DEPRECATION")
    private fun selectPhoto() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            type = "image/*"
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        try {
            startActivityForResult(intent, PHOTO_REQUEST)
        } catch (_: android.content.ActivityNotFoundException) {
            announce("A system photo picker is unavailable.", true)
        }
    }

    @Deprecated("Use the Activity Result API when migrating to AndroidX")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == PHOTO_REQUEST && resultCode == RESULT_OK) {
            dropSelectedPhoto()
            selectedPhoto = data?.data
            selectedPhoto?.let { uri ->
                try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: SecurityException) { }
                dirty.add(stack.lastIndex)
            }
            if (selectedPhoto != null) photoStatus?.text = "New image selected."
        }
        if (requestCode == EXPORT_REQUEST && resultCode == RESULT_OK) data?.data?.let(::writeExport)
    }

    private fun dropSelectedPhoto() {
        selectedPhoto?.let { uri ->
            try { contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: SecurityException) { }
        }
        selectedPhoto = null
    }

    private fun readPhoto(uri: Uri): String {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IllegalArgumentException("Choose a readable photo.")
        val decode = BitmapFactory.Options().apply {
            inSampleSize = 1
            while (max(bounds.outWidth, bounds.outHeight) / inSampleSize > 1600) inSampleSize *= 2
        }
        val bitmap = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decode) }
            ?: throw IllegalArgumentException("Choose a readable photo.")
        try {
            for (limit in listOf(1100, 800, 550, 350, 240)) {
                val scale = minOf(1f, limit.toFloat() / max(bitmap.width, bitmap.height))
                val resized = Bitmap.createScaledBitmap(bitmap, max(1, (bitmap.width * scale).roundToInt()), max(1, (bitmap.height * scale).roundToInt()), true)
                val bytes = ByteArrayOutputStream().use { output ->
                    resized.compress(Bitmap.CompressFormat.JPEG, 78, output)
                    output.toByteArray()
                }
                if (resized !== bitmap) resized.recycle()
                if (bytes.size <= 240 * 1024) return "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
            }
            throw IllegalArgumentException("This image is too large. Choose a smaller photo.")
        } finally {
            bitmap.recycle()
        }
    }

    private fun decodeImage(path: String): Bitmap? = try {
        if (path.startsWith("data:image/")) {
            val bytes = Base64.decode(path.substringAfter(','), Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } else {
            assets.open(path.trimStart('/')).use { BitmapFactory.decodeStream(it) }
        }
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: java.io.IOException) {
        null
    }

    private fun cardioHome() {
        overflow("More options", "Export history" to { exportHistory() }, "Appearance" to { appearance() }, "Check for updates" to { checkForUpdates() })
        titled(content, "Cardio")
        val log = action("Log cardio", primary = true) { go(Screen("new-cardio")) }
        val graph = iconAction(R.drawable.ic_graph, "Cardio progress") { go(Screen("graph-cardio")) }
        content.block(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(log, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
            addView(graph, LinearLayout.LayoutParams(dp(48), dp(48)))
        }, bottom = 16)
        if (store.cardio.isEmpty()) empty(content, "No sessions yet.")
        store.cardio.sortedByDescending { it.at }.forEach { session ->
            val name = activities[session.activity] ?: session.activity.replace('-', ' ')
            val title = listOfNotNull(name, session.distanceKm?.let { "${decimal(it)} km" }).joinToString(" · ")
            val facts = listOfNotNull(
                calendarDay(session.at),
                elapsed(session.durationSeconds),
                session.paceSecondsPerKm?.let { "${elapsed(it)} /km" },
                session.effort?.let { "effort $it" }
            ).joinToString(" · ")
            rule(content)
            val entry = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                tag = "$title on ${calendarDay(session.at)}"
                addView(row(title, facts), LinearLayout.LayoutParams(0, -2, 1f))
                addView(iconAction(R.drawable.ic_more, "Options for $title on ${calendarDay(session.at)}", colors.secondary) { anchor ->
                    menu(anchor, listOf(
                        "Edit session" to { go(Screen("edit-cardio", item = session.id)) },
                        "Delete session" to {
                            confirm("Delete session?", "This removes the cardio session and its graph point.") {
                                store.deleteCardio(session.id)
                                render(scroll.scrollY)
                                announce("Session deleted.")
                            }
                        },
                    ))
                }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(4) })
            }
            anchors["cardio:${session.id}"] = entry
            content.block(entry)
        }
    }

    private fun cardioEditor(screen: Screen) {
        val session = store.cardio.find { it.id == screen.item }
        if (screen.name == "edit-cardio" && session == null) return unavailable()
        bar(if (session == null) "Log cardio" else "Edit cardio")
        var activity = ""
        choose(content, "Activity", "activity", activities, session?.activity ?: graphActivity) { activity = it }
        var at = session?.at ?: System.currentTimeMillis()
        dateTime(content, at) { at = it }
        val distance = field(content, "Distance (km)", "distance", session?.distanceKm?.let(::inputNumber).orEmpty(), decimalInput, hint = "Optional except for runs")
        val minuteColumn = column()
        val secondColumn = column()
        val minutes = field(minuteColumn, "Minutes", "minutes", session?.let { (it.durationSeconds.toInt() / 60).toString() }.orEmpty(), InputType.TYPE_CLASS_NUMBER, hint = "0")
        val seconds = field(secondColumn, "Seconds", "seconds", session?.let { inputNumber(it.durationSeconds % 60.0) }.orEmpty(), decimalInput, hint = "0")
        distance.imeOptions = EditorInfo.IME_ACTION_NEXT
        minutes.imeOptions = EditorInfo.IME_ACTION_NEXT
        content.block(actions(minuteColumn, secondColumn))
        val pace = text("", 15f, muted = true).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        content.block(pace, 2, 8)
        fun duration() = (minutes.numeric() ?: 0.0) * 60 + (seconds.numeric() ?: 0.0)
        fun updatePace() {
            val km = distance.numeric()
            val time = duration()
            pace.text = if (km != null && km > 0 && time > 0) "Pace ${elapsed(time / km)} per km" else "Pace appears once distance and time are filled in."
        }
        distance.onText { updatePace() }
        minutes.onText { updatePace() }
        seconds.onText { updatePace() }
        updatePace()
        val effortOptions = linkedMapOf("" to "Not recorded").apply {
            (1..10).forEach { value ->
                val label = when (value) {
                    1 -> "Very easy"
                    5 -> "Moderate"
                    7 -> "Hard"
                    10 -> "Maximum effort"
                    else -> ""
                }
                put(value.toString(), "$value/10" + if (label.isEmpty()) "" else " · $label")
            }
        }
        var effort = ""
        choose(content, "Effort", "effort", effortOptions, session?.effort?.toString().orEmpty()) { effort = it }
        content.block(action(if (session == null) "Save session" else "Save changes", primary = true) {
            transact {
                val km = distance.numeric()
                if (distance.text.isNotBlank() && (km == null || km <= 0)) throw FieldError(distance, "Enter the distance in km, such as 5 or 5.2.")
                if (activity == "run" && distance.text.isBlank()) throw FieldError(distance, "Runs need a distance to work out pace.")
                if (minutes.text.isNotBlank() && minutes.numeric() == null) throw FieldError(minutes, "Enter whole minutes.")
                if (seconds.text.isNotBlank() && seconds.numeric() == null) throw FieldError(seconds, "Enter seconds as a number.")
                if ((seconds.numeric() ?: 0.0) >= 60) throw FieldError(seconds, "Enter 0–59 seconds; put whole minutes in Minutes.")
                if (duration() < 1) throw FieldError(minutes, "Enter how long the session took.")
                store.saveCardio(activity, km, duration(), effort.toIntOrNull(), at, session?.id)
                graphActivity = activity
                if (stack.first().name == "cardio") leave() else tab("cardio")
                announce("Session saved.")
            }
        }, 16)
        if (session != null) content.addView(quiet("Delete session", danger = true) {
            confirm("Delete session?", "This removes the cardio session and its graph point.") {
                store.deleteCardio(session.id)
                leave()
                announce("Session deleted.")
            }
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10) })
    }

    // Body weight

    /**
     * Body weight log: a logging panel for one day (the screen's day, else today, unless changed), the weight graph
     * and a dated history. One weight per day; logging a day again replaces it. The stepper starts from the latest weigh-in.
     */
    private fun weightScreen(screen: Screen) {
        val logs = store.days.filter { it.weightKg != null }.sortedByDescending { it.day }
        bar("Body weight", logs.firstOrNull()?.let { "Last logged ${calendarDay(dayNoon(it.day))}" })
        val today = today()
        val day = draft("day", screen.item ?: today).takeIf { it <= today } ?: today
        val dayLabel = if (day == today) "Today" else calendarDay(dayNoon(day))
        val entry = logs.find { it.day == day }?.weightKg

        val log = panel().apply { tag = "weight for ${dayLabel.lowercase(Locale.getDefault())}" }
        anchors["weight-panel"] = log
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(heading(dayLabel), LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(quiet("Change day") { pickDay(day, "weight") }.apply { contentDescription = "Change day, $dayLabel" })
        log.block(head)
        val previous = logs.firstOrNull { it.day != day }
        val summary = when {
            entry != null -> SpannableStringBuilder("Logged · ").apply {
                setSpan(ForegroundColorSpan(colors.secondary), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                append(bodyWeight(entry))
            }
            previous != null -> SpannableStringBuilder("Last time · ${calendarDay(dayNoon(previous.day))}   ").apply {
                setSpan(ForegroundColorSpan(colors.secondary), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                append(bodyWeight(previous.weightKg!!))
            }
            else -> null
        }
        if (summary != null) log.block(text(summary, LABEL), 4)
        val seed = entry ?: logs.firstOrNull()?.weightKg
        val weight = stepper(log, "Weight", "kg", "weight", seed?.let(::inputNumber).orEmpty(), 0.1, decimalInput)
        fun save() = transact {
            val value = weight.numeric()?.takeIf { it in 1.0..1_000.0 } ?: throw FieldError(weight, "Enter your weight in kg, such as 72.4.")
            val rounded = (value * 100).roundToInt() / 100.0
            store.saveWeight(day, rounded)
            forget("weight", "day")
            hideKeyboard()
            render(scroll.scrollY)
            announce(if (entry == null) "Weight logged: ${bodyWeight(rounded)}." else "Weight updated: ${bodyWeight(rounded)}.")
        }
        weight.imeOptions = EditorInfo.IME_ACTION_DONE
        weight.setOnEditorActionListener { _, id, event ->
            val enter = event?.keyCode == android.view.KeyEvent.KEYCODE_ENTER
            if (enter && event.action != android.view.KeyEvent.ACTION_DOWN) return@setOnEditorActionListener true
            if (id == EditorInfo.IME_ACTION_DONE || enter) { save(); true } else false
        }
        log.block(action(if (entry == null) "Log weight" else "Update weight", primary = true) { save() }, 14)
        content.block(log)

        section(content, "Trend")
        val plot = column()
        content.block(plot)
        drawGraph(plot, column(), store.weightProgress(), "Your graph starts with your first weigh-in.", legend = false)

        section(content, "History")
        if (logs.isEmpty()) empty(content, "Weigh-ins appear here, newest first.")
        logs.forEachIndexed { index, item ->
            val kg = item.weightKg!!
            val label = bodyWeight(kg)
            val date = calendarDay(dayNoon(item.day))
            val change = logs.getOrNull(index + 1)?.weightKg?.let { weightChange(kg - it) }
            rule(content)
            val entryRow = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                tag = "$label on $date"
                addView(row(label, listOfNotNull(date, change).joinToString(" · ")), LinearLayout.LayoutParams(0, -2, 1f))
                addView(iconAction(R.drawable.ic_more, "Options for $label on $date", colors.secondary) { anchor ->
                    menu(anchor, listOf(
                        "Edit weight" to {
                            drafts[draftKey("day")] = item.day
                            forget("weight")
                            pendingFocus = "weight-panel"
                            render()
                        },
                        "Delete weight" to {
                            confirm("Delete weight?", "This removes $label on $date from your log and graph.") {
                                store.deleteWeight(item.day)
                                render(scroll.scrollY)
                                announce("Weight deleted.")
                            }
                        },
                    ))
                }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(4) })
            }
            anchors["day:${item.day}"] = entryRow
            content.block(entryRow)
        }
    }

    /** "+0.4 kg", "−1.2 kg" or "no change", against the weigh-in before. */
    private fun weightChange(delta: Double) = when {
        kotlin.math.abs(delta) < 0.005 -> "no change"
        delta > 0 -> "+${decimal(delta)} kg"
        else -> "−${decimal(-delta)} kg"
    }

    /** Opens a date picker for the day panel; the [input] draft is dropped so the stepper reseeds from the chosen day. */
    private fun pickDay(current: String, input: String) {
        val instant = Calendar.getInstance().apply { timeInMillis = dayNoon(current) }
        DatePickerDialog(this, { _, year, month, date ->
            val picked = dayKey(Calendar.getInstance().apply { set(year, month, date, 12, 0) }.timeInMillis)
            if (picked == current) return@DatePickerDialog
            drafts[draftKey("day")] = picked
            forget(input)
            render(scroll.scrollY)
        }, instant.get(Calendar.YEAR), instant.get(Calendar.MONTH), instant.get(Calendar.DAY_OF_MONTH)).apply {
            datePicker.maxDate = System.currentTimeMillis()
        }.show()
    }

    // Metrics

    private fun findFolder(id: String?) = store.folders.find { it.id == id }

    /** The folder and metric a "folderId/metricId" screen item names. */
    private fun findMetric(screen: Screen): Pair<MetricFolder, Metric>? {
        val folder = findFolder(screen.item?.substringBefore('/')) ?: return null
        val metric = folder.metrics.find { it.id == screen.item?.substringAfter('/') } ?: return null
        return folder to metric
    }

    /** "112 mg/dL", "18%", or the bare number for a metric without a unit. */
    private fun metricValue(value: Double, unit: String) = when (unit) {
        "" -> decimal(value)
        "%" -> "${decimal(value)}%"
        else -> "${decimal(value)} $unit"
    }

    /** "+3", "−9" or "no change", against the value before. Uncoloured: whether lower is better depends on the metric. */
    private fun metricChange(delta: Double) = when {
        kotlin.math.abs(delta) < 0.005 -> "no change"
        delta > 0 -> "+${decimal(delta)}"
        else -> "−${decimal(-delta)}"
    }

    /** "112 mg/dL · 12 Nov · −9 since 3 Aug" for the latest value. */
    private fun metricSummary(metric: Metric): String {
        val last = metric.entries.lastOrNull() ?: return "No values yet"
        val before = metric.entries.getOrNull(metric.entries.lastIndex - 1)
        return listOfNotNull(
            metricValue(last.value, metric.unit), calendarDay(dayNoon(last.day)),
            before?.let { "${metricChange(last.value - it.value)} since ${calendarDay(dayNoon(it.day))}" },
        ).joinToString(" · ")
    }

    private fun folderSummary(folder: MetricFolder): String {
        if (folder.metrics.isEmpty()) return "No metrics yet"
        val last = folder.metrics.flatMap { it.entries }.maxOfOrNull { it.day }
        return listOfNotNull(quantity(folder.metrics.size, "metric"), last?.let { "last logged ${calendarDay(dayNoon(it))}" }).joinToString(" · ")
    }

    /** Health metric folders in the user's order; press and hold a folder to move it. */
    private fun metricsHome() {
        overflow("More options", "Export history" to { exportHistory() }, "Appearance" to { appearance() }, "Check for updates" to { checkForUpdates() })
        titled(content, "Metrics")
        val folders = store.folders
        if (folders.isEmpty()) {
            content.block(action("New folder", primary = true) { go(Screen("new-folder")) }, bottom = 16)
            empty(content, "Group health numbers you track over time, such as Cholesterol or Body measurements.")
            return
        }
        val list = column()
        content.block(list)
        fun move(from: Int, to: Int) = transact {
            val order = folders.map { it.id }.toMutableList()
            order.add(to, order.removeAt(from))
            try {
                store.reorderFolders(order)
            } finally {
                render(scroll.scrollY)
            }
            announce("Folder moved.")
        }
        val reorder = DragReorder(list, scroll, ::liftRow, ::move)
        folders.forEachIndexed { index, folder ->
            val holder = column()
            rule(holder)
            val open = row(folder.name, folderSummary(folder)) { go(Screen("folder", item = folder.id)) }.apply {
                background = colors.touch(Color.TRANSPARENT, dp(8f))
            }
            holder.block(open)
            list.block(holder)
            reorder.attach(open, holder) {
                val choices = moveChoices(index, folders.lastIndex) { move(index, it) }
                if (choices.isNotEmpty()) menu(open, choices)
            }
        }
        rule(content)
        content.addView(quiet("New folder") { go(Screen("new-folder")) }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4) })
    }

    /** One folder's metrics, each with its latest value; press and hold a metric to move it. */
    private fun folderScreen(screen: Screen) {
        val folder = findFolder(screen.item) ?: return unavailable()
        bar(folder.name, quantity(folder.metrics.size, "metric").takeIf { folder.metrics.isNotEmpty() })
        val values = folder.metrics.sumOf { it.entries.size }
        overflow("Folder options",
            "New metric" to { go(Screen("new-metric", item = folder.id)) },
            "Rename folder" to { go(Screen("edit-folder", item = folder.id)) },
            "Delete folder" to {
                val body = if (folder.metrics.isEmpty()) "This removes ${folder.name}."
                    else "This removes ${folder.name} with its ${quantity(folder.metrics.size, "metric")} and ${quantity(values, "logged value")}."
                confirm("Delete folder?", body) {
                    store.deleteFolder(folder.id)
                    tab("metrics")
                    announce("Folder deleted.")
                }
            })
        if (folder.metrics.isEmpty()) {
            content.block(action("New metric", primary = true) { go(Screen("new-metric", item = folder.id)) }, bottom = 16)
            empty(content, "Add the numbers you track in this folder, such as LDL or Waist.")
            return
        }
        val list = column()
        content.block(list)
        fun move(from: Int, to: Int) = transact {
            val order = folder.metrics.map { it.id }.toMutableList()
            order.add(to, order.removeAt(from))
            try {
                store.reorderMetrics(folder.id, order)
            } finally {
                render(scroll.scrollY)
            }
            announce("Metric moved.")
        }
        val reorder = DragReorder(list, scroll, ::liftRow, ::move)
        folder.metrics.forEachIndexed { index, metric ->
            val holder = column()
            rule(holder)
            val open = row(metric.name, metricSummary(metric)) { go(Screen("metric", item = "${folder.id}/${metric.id}")) }.apply {
                background = colors.touch(Color.TRANSPARENT, dp(8f))
            }
            holder.block(open)
            list.block(holder)
            reorder.attach(open, holder) {
                val choices = moveChoices(index, folder.metrics.lastIndex) { move(index, it) }
                if (choices.isNotEmpty()) menu(open, choices)
            }
        }
        rule(content)
        content.addView(quiet("New metric") { go(Screen("new-metric", item = folder.id)) }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4) })
    }

    private fun folderEditor(screen: Screen) {
        val existing = findFolder(screen.item)
        if (screen.name == "edit-folder" && existing == null) return unavailable()
        bar(if (existing != null) "Rename folder" else "New folder")
        val name = field(content, "Folder name", "name", existing?.name.orEmpty(), hint = "e.g. Cholesterol")
        content.block(action(if (existing == null) "Create folder" else "Save name", primary = true) {
            transact {
                if (name.text.isBlank()) throw FieldError(name, "Enter a name for the folder.")
                val created = try {
                    if (existing != null) null.also { store.renameFolder(existing.id, name.text.toString()) }
                    else store.createFolder(name.text.toString())
                } catch (error: IllegalArgumentException) {
                    throw FieldError(name, error.message ?: "Choose another name.")
                }
                if (created != null) {
                    replaceTop(Screen("folder", item = created.id))
                    announce("Folder created.")
                } else {
                    leave()
                    announce("Folder renamed.")
                }
            }
        }, 14)
    }

    /** Name and unit. Changing a unit relabels the metric's values; it never converts them. */
    private fun metricEditor(screen: Screen) {
        val folder = findFolder(screen.item?.substringBefore('/')) ?: return unavailable()
        val existing = if (screen.name == "edit-metric") findMetric(screen)?.second ?: return unavailable() else null
        bar(if (existing != null) "Edit metric" else "New metric", folder.name)
        val name = field(content, "Name", "name", existing?.name.orEmpty(), hint = "e.g. LDL")
        val initialUnit = existing?.unit.orEmpty()
        val preset = initialUnit.isEmpty() || initialUnit in metricUnits
        val options = linkedMapOf("" to "No unit").apply {
            metricUnits.forEach { put(it, it) }
            put(CUSTOM_UNIT, "Custom")
        }
        val custom = column()
        var unitChoice = ""
        choose(content, "Unit", "unit", options, if (preset) initialUnit else CUSTOM_UNIT) { choice ->
            unitChoice = choice
            custom.visibility = if (choice == CUSTOM_UNIT) View.VISIBLE else View.GONE
        }
        val customUnit = field(custom, "Custom unit", "custom-unit", if (preset) "" else initialUnit, hint = "e.g. IU/L")
        content.block(custom)
        if (existing != null && existing.entries.isNotEmpty()) {
            content.block(text("Changing the unit relabels your values; it doesn't convert them.", CAPTION, muted = true), 6)
        }
        content.block(action(if (existing == null) "Create metric" else "Save metric", primary = true) {
            transact {
                if (name.text.isBlank()) throw FieldError(name, "Enter a name for the metric.")
                val unit = if (unitChoice == CUSTOM_UNIT) customUnit.text.toString().trim() else unitChoice
                if (unitChoice == CUSTOM_UNIT && unit.isEmpty()) throw FieldError(customUnit, "Enter a unit, or choose No unit.")
                if (unit.length > 20) throw FieldError(customUnit, "Keep the unit to 20 characters or fewer.")
                val saved = try {
                    store.saveMetric(folder.id, name.text.toString(), unit, existing?.id)
                } catch (error: IllegalArgumentException) {
                    throw FieldError(name, error.message ?: "Choose another name.")
                }
                if (existing != null) {
                    leave()
                    announce("Metric saved.")
                } else {
                    replaceTop(Screen("metric", item = "${folder.id}/${saved.id}"))
                    announce("Metric created.")
                }
            }
        }, 14)
    }

    /** Built like the body weight page: a logging panel for one day, then the trend and a dated history. */
    private fun metricScreen(screen: Screen) {
        val (folder, metric) = findMetric(screen) ?: return unavailable()
        val logs = metric.entries.asReversed()
        bar(metric.name, listOfNotNull(folder.name, logs.firstOrNull()?.let { "last logged ${calendarDay(dayNoon(it.day))}" }).joinToString(" · "))
        overflow("Metric options",
            "Edit metric" to { go(Screen("edit-metric", item = screen.item)) },
            "Delete metric" to {
                val body = if (logs.isEmpty()) "This removes ${metric.name}."
                    else "This removes ${metric.name} and its ${quantity(logs.size, "logged value")}."
                confirm("Delete metric?", body) {
                    store.deleteMetric(folder.id, metric.id)
                    leave()
                    announce("Metric deleted.")
                }
            })
        val today = today()
        val day = draft("day", today).takeIf { it <= today } ?: today
        val dayLabel = if (day == today) "Today" else calendarDay(dayNoon(day))
        val entry = logs.find { it.day == day }

        val log = panel().apply { tag = "${metric.name} for ${dayLabel.lowercase(Locale.getDefault())}" }
        anchors["metric-panel"] = log
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(heading(dayLabel), LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(quiet("Change day") { pickDay(day, "value") }.apply { contentDescription = "Change day, $dayLabel" })
        log.block(head)
        val previous = logs.firstOrNull { it.day != day }
        val summary = when {
            entry != null -> SpannableStringBuilder("Logged · ").apply {
                setSpan(ForegroundColorSpan(colors.secondary), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                append(metricValue(entry.value, metric.unit))
            }
            previous != null -> SpannableStringBuilder("Last time · ${calendarDay(dayNoon(previous.day))}   ").apply {
                setSpan(ForegroundColorSpan(colors.secondary), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                append(metricValue(previous.value, metric.unit))
            }
            else -> null
        }
        if (summary != null) log.block(text(summary, LABEL), 4)
        val seed = entry?.value ?: logs.firstOrNull()?.value
        val step = if (seed != null && seed % 1 != 0.0) 0.1 else 1.0
        val value = stepper(log, "Value", metric.unit.ifEmpty { null }, "value", seed?.let(::inputNumber).orEmpty(), step,
            decimalInput or InputType.TYPE_NUMBER_FLAG_SIGNED, floor = null)
        fun save() = transact {
            val number = value.numeric() ?: throw FieldError(value, "Enter a number, such as ${seed?.let(::inputNumber) ?: "112"}.")
            val rounded = Math.round(number * 100) / 100.0
            try {
                store.saveMetricValue(folder.id, metric.id, day, rounded)
            } catch (error: IllegalArgumentException) {
                throw FieldError(value, error.message ?: "Enter a number.")
            }
            forget("value", "day")
            hideKeyboard()
            render(scroll.scrollY)
            announce(if (entry == null) "Logged ${metricValue(rounded, metric.unit)}." else "Updated to ${metricValue(rounded, metric.unit)}.")
        }
        value.imeOptions = EditorInfo.IME_ACTION_DONE
        value.setOnEditorActionListener { _, id, event ->
            val enter = event?.keyCode == android.view.KeyEvent.KEYCODE_ENTER
            if (enter && event.action != android.view.KeyEvent.ACTION_DOWN) return@setOnEditorActionListener true
            if (id == EditorInfo.IME_ACTION_DONE || enter) { save(); true } else false
        }
        log.block(action(if (entry == null) "Log ${metric.name}" else "Update ${metric.name}", primary = true) { save() }.apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, 14)
        content.block(log)

        section(content, "Trend")
        val plot = column()
        content.block(plot)
        drawGraph(plot, column(), store.metricProgress(metric), "Your graph starts with your first value.", legend = false)

        section(content, "History")
        if (logs.isEmpty()) empty(content, "Values appear here, newest first.")
        logs.forEachIndexed { index, item ->
            val label = metricValue(item.value, metric.unit)
            val date = calendarDay(dayNoon(item.day))
            val change = logs.getOrNull(index + 1)?.let { metricChange(item.value - it.value) }
            rule(content)
            val entryRow = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                tag = "$label on $date"
                addView(row(label, listOfNotNull(date, change).joinToString(" · ")), LinearLayout.LayoutParams(0, -2, 1f))
                addView(iconAction(R.drawable.ic_more, "Options for $label on $date", colors.secondary) { anchor ->
                    menu(anchor, listOf(
                        "Edit value" to {
                            drafts[draftKey("day")] = item.day
                            forget("value")
                            pendingFocus = "metric-panel"
                            render()
                        },
                        "Delete value" to {
                            confirm("Delete value?", "This removes $label on $date from your log and graph.") {
                                store.deleteMetricValue(folder.id, metric.id, item.day)
                                render(scroll.scrollY)
                                announce("Value deleted.")
                            }
                        },
                    ))
                }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(4) })
            }
            anchors["day:${item.day}"] = entryRow
            content.block(entryRow)
        }
    }

    // Export

    @Suppress("DEPRECATION")
    private fun exportHistory() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/zip"
            putExtra(Intent.EXTRA_TITLE, "sunsteel-history-${today()}.zip")
        }
        try {
            startActivityForResult(intent, EXPORT_REQUEST)
        } catch (_: android.content.ActivityNotFoundException) {
            announce("A system file picker is unavailable.", true)
        }
    }

    /** Writes the zip off the main thread, since photos can make it several megabytes. */
    private fun writeExport(uri: Uri) {
        val names = HashMap(activities)
        Thread {
            val written = try {
                contentResolver.openOutputStream(uri)?.let { store.exportTo(it, names) } != null
            } catch (_: java.io.IOException) {
                false
            } catch (_: SecurityException) {
                false
            }
            val name = if (!written) null else try {
                contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
            } catch (_: Exception) {
                null
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (written) announce(name?.let { "History exported to $it." } ?: "History exported.")
                else announce("SunSteel could not write the export. Try another location.", true)
            }
        }.start()
    }

    // Updates

    /** A release waiting for the user to allow installs in system settings; the download starts on return. */
    private var awaitingInstallPermission: Release? = null

    private fun appVersion(): String = @Suppress("DEPRECATION") packageManager.getPackageInfo(packageName, 0).versionName ?: "0"
    private fun userAgent() = "SunSteel/${appVersion()} (Android)"
    private fun megabytes(bytes: Long) = String.format(Locale.getDefault(), "%.1f MB", bytes / 1_048_576.0)

    private fun checkForUpdates() {
        announce("Checking for updates…")
        val current = appVersion()
        val agent = userAgent()
        Thread {
            val outcome = try {
                Result.success(Updates.latest(agent))
            } catch (error: UpdateException) {
                Result.failure(error)
            } catch (error: java.io.IOException) {
                Result.failure(UpdateException("SunSteel could not reach GitHub. Check your connection and try again."))
            } catch (error: org.json.JSONException) {
                Result.failure(UpdateException("GitHub sent an unexpected reply. Try again later."))
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                val release = outcome.getOrElse { return@runOnUiThread announce(it.message.orEmpty(), true) }
                when {
                    !Updates.isNewer(release.version, current) -> announce("SunSteel $current is the latest version.")
                    release.apkUrl == null -> announce("SunSteel ${release.version} has no APK attached yet. Try again later.", true)
                    else -> {
                        message.visibility = View.GONE
                        offerUpdate(release, current)
                    }
                }
            }
        }.start()
    }

    private fun offerUpdate(release: Release, current: String) {
        val size = release.apkSize.takeIf { it > 0 }?.let { " (${megabytes(it)})" }.orEmpty()
        val notes = Updates.plainNotes(release.notes)
        AlertDialog.Builder(this).setTitle("SunSteel ${release.version} is available")
            .setMessage("You have $current. The update$size installs over it and keeps your history." + if (notes.isEmpty()) "" else "\n\n$notes")
            .setPositiveButton("Download and install") { _, _ -> downloadUpdate(release) }
            .setNegativeButton("Not now", null).show()
    }

    /** Downloads with a progress dialog, then hands the APK to Android's installer. Asks once for install permission. */
    private fun downloadUpdate(release: Release) {
        if (!packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(this).setTitle("Allow SunSteel to install updates")
                .setMessage("Android asks once. Turn on Allow from this source, then come back: the download starts on its own.")
                .setPositiveButton("Open settings") { _, _ ->
                    awaitingInstallPermission = release
                    try {
                        startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
                    } catch (_: android.content.ActivityNotFoundException) {
                        awaitingInstallPermission = null
                        announce("Allow SunSteel to install unknown apps in Android settings, then check for updates again.", true)
                    }
                }.setNegativeButton("Cancel", null).show()
            return
        }
        val total = release.apkSize
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            isIndeterminate = total <= 0
            progressTintList = ColorStateList.valueOf(colors.primary)
            progressBackgroundTintList = ColorStateList.valueOf(colors.divider)
            indeterminateTintList = ColorStateList.valueOf(colors.primary)
        }
        val status = text(if (total > 0) "0.0 MB of ${megabytes(total)}" else "Starting download…", LABEL, muted = true).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val body = column().apply {
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(bar, LinearLayout.LayoutParams(-1, -2))
            addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)
        val dialog = AlertDialog.Builder(this).setTitle("Downloading SunSteel ${release.version}").setView(body).setCancelable(false)
            .setNegativeButton("Cancel") { _, _ -> cancelled.set(true) }.show()
        val agent = userAgent()
        Thread {
            val folder = java.io.File(cacheDir, "updates").apply { deleteRecursively(); mkdirs() }
            val apk = java.io.File(folder, "SunSteel-${release.version}.apk")
            var shown = 0L
            val failure: String? = try {
                val finished = Updates.download(release, apk, agent, progress = { bytes ->
                    val now = SystemClock.uptimeMillis()
                    if (now - shown >= 120 && total > 0) {
                        shown = now
                        runOnUiThread {
                            bar.progress = (bytes * 1000 / total).toInt()
                            status.text = "${megabytes(bytes)} of ${megabytes(total)}"
                        }
                    }
                }, cancelled = cancelled::get)
                if (finished) {
                    runOnUiThread { status.text = "Installing…" }
                    Updates.install(this, apk)
                }
                null
            } catch (error: UpdateException) {
                error.message
            } catch (_: java.io.IOException) {
                "The download stopped. Check your connection and try again."
            } catch (_: SecurityException) {
                "Android did not let SunSteel start the install. Allow it to install unknown apps, then try again."
            }
            apk.delete()
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                dialog.dismiss()
                when {
                    failure != null -> announce(failure, true)
                    cancelled.get() -> announce("Update cancelled.")
                }
            }
        }.start()
    }

    /** Install session results. A confirmation request opens Android's install prompt; outcomes land in the message bar. */
    private val installStatus = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val token = intent.getStringExtra(Updates.TOKEN)
            if (token == null || token != Updates.installToken) return
            val result = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
            when (result) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                        else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
                    try {
                        confirm?.let(::startActivity)
                    } catch (_: android.content.ActivityNotFoundException) {
                        announce("Android's installer is unavailable on this phone.", true)
                    }
                    return
                }
                PackageInstaller.STATUS_SUCCESS -> announce("SunSteel is up to date.")
                PackageInstaller.STATUS_FAILURE_ABORTED -> announce("Update cancelled.")
                PackageInstaller.STATUS_FAILURE_CONFLICT -> announce("Android kept this version: it is signed with a different key than the GitHub release. Install the release once by hand to switch.", true)
                PackageInstaller.STATUS_FAILURE_STORAGE -> announce("Not enough free storage to install the update. Free some space and try again.", true)
                PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> announce("This phone cannot run the new version of SunSteel.", true)
                PackageInstaller.STATUS_FAILURE_BLOCKED -> announce("Android blocked the update. Check the install permission for SunSteel and try again.", true)
                else -> announce("The update did not install. Try again.", true)
            }
        }
    }

    // Progress graphs

    private val metricNames = mapOf(
        "estimated-max" to "Estimated 1RM", "reps" to "Reps at each weight", "load-at-reps" to "Weight at each rep count",
        "duration" to "Hold time", "indexed" to "Progress index", "pace" to "Pace", "distance" to "Distance",
        "time" to "Time", "effort" to "Effort",
    )

    private fun graphScreen(screen: Screen) {
        val controls = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val plot = column()
        val options = column()
        var current: Progress? = null
        var requested: String? = null
        fun show(progress: Progress) {
            current = progress
            drawGraph(plot, options, progress)
        }
        fun info() {
            val progress = current ?: return
            val (title, body) = explain(progress, requested)
            AlertDialog.Builder(this).setTitle(title).setMessage(body).setPositiveButton("Got it", null).show()
        }
        fun addControl(view: View) = controls.addView(view, LinearLayout.LayoutParams(0, -2, 1f).apply { if (controls.childCount > 0) marginStart = dp(8) })
        fun staticLabel(label: String) = text(label, BODY, strong = true).apply { setPadding(dp(4), 0, 0, 0) }
        when (screen.name) {
            "graph-workout" -> {
                val workout = findWorkout(screen) ?: return unavailable()
                bar(workout.name, "Progress")
                addControl(staticLabel("Progress index"))
                show(store.workoutProgress(workout.id))
            }
            "graph-exercise" -> {
                val workout = findWorkout(screen) ?: return unavailable()
                val item = findClass(findExercise(screen, workout)?.exerciseId) ?: return unavailable()
                bar(item.name, "Progress")
                if (item.type == "counted") {
                    val choices = linkedMapOf("auto" to "Automatic", "estimated-max" to "Estimated 1RM",
                        "reps" to "Reps at each weight", "load-at-reps" to "Weight at each rep count")
                    addControl(dropdown("Graph metric", "metric", choices, exerciseMetrics[item.id] ?: "auto", display = { key ->
                        if (key == "auto") "Auto · ${metricNames[store.exerciseProgress(item.id).metric]}" else choices.getValue(key)
                    }) { metric ->
                        exerciseMetrics[item.id] = metric
                        requested = metric
                        show(store.exerciseProgress(item.id, metric.takeIf { it != "auto" }))
                    })
                } else {
                    addControl(staticLabel("Hold time"))
                    show(store.exerciseProgress(item.id))
                }
            }
            "graph-cardio" -> {
                bar("Cardio", "Progress")
                val metrics = linkedMapOf("pace" to "Pace", "distance" to "Distance", "time" to "Time", "effort" to "Effort")
                var ready = false
                fun refresh() { if (ready) show(store.cardioProgress(graphActivity, graphMetric)) }
                addControl(dropdown("Activity", "activity", activities, graphActivity) { graphActivity = it; refresh() })
                addControl(dropdown("Graph metric", "metric", metrics, graphMetric) { graphMetric = it; refresh() })
                ready = true
                refresh()
            }
        }
        controls.addView(iconAction(R.drawable.ic_info, "How this graph is calculated", colors.secondary) { info() },
            LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(4) })
        content.addView(controls, 0, LinearLayout.LayoutParams(-1, -2))
        content.block(plot, 12)
        content.block(options, 8)
    }

    private fun seriesTitle(progress: Progress, series: Series): CharSequence {
        val builder = SpannableStringBuilder()
        if (progress.metric == "indexed" || series.order == null) builder.append(series.exercise.replaceFirstChar { it.titlecase(Locale.getDefault()) })
        if (series.dimension.isNotEmpty()) builder.append(if (builder.isEmpty()) "" else "  ").append(series.dimension)
        if (series.order == null) return builder
        if (builder.isNotEmpty()) builder.append("  ")
        val start = builder.length
        builder.append(orderText(series.order, colors, LABEL))
        builder.setSpan(ForegroundColorSpan(colors.secondary), start, builder.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return builder
    }

    private fun seriesDescription(progress: Progress, series: Series) = listOfNotNull(
        series.exercise.takeIf { progress.metric == "indexed" || series.order == null },
        series.dimension.takeIf { it.isNotEmpty() },
        series.order?.let(::orderDescription),
    ).joinToString(", ")

    private fun derived(progress: Progress, series: Series, point: Point): String? = when {
        progress.metric == "indexed" -> "index ${point.value.roundToInt()}"
        (series.metric ?: progress.metric) == "estimated-max" -> "≈ ${decimal((point.value * 2).roundToInt() / 2.0)} kg est. 1RM"
        else -> null
    }

    private fun callout(progress: Progress, series: Series, point: Point): Callout {
        val multiple = progress.series.size > 1
        if (point.logDay != null) {
            val metric = series.metric == METRIC
            fun change(delta: Double) = if (metric) metricChange(delta) else weightChange(delta)
            val before = series.points.getOrNull(series.points.indexOf(point) - 1)
            val title = if (metric) metricValue(point.value, series.unit.orEmpty()) else bodyWeight(point.value)
            return Callout(title, listOfNotNull(calendarDay(point.at), before?.let { "${change(point.value - it.value)} since ${calendarDay(it.at)}" }), "Show in list")
        }
        if (point.cardioId != null) {
            val title = listOfNotNull(point.distanceKm?.let { "${decimal(it)} km" }, point.durationSeconds?.let(::elapsed)).joinToString(" · ")
            val facts = listOfNotNull(
                point.distanceKm?.let { km -> point.durationSeconds?.let { "${elapsed(it / km)} /km" } },
                point.effort?.let { "effort $it/10" },
            ).joinToString(" · ")
            return Callout(title, listOf(calendarDay(point.at), facts).filter { it.isNotEmpty() }, "Show in list")
        }
        val facts = listOfNotNull(derived(progress, series, point), "best of ${point.sets} sets".takeIf { point.sets > 1 }).joinToString(" · ")
        val label = listOfNotNull(series.exercise.takeIf { progress.metric == "indexed" }, series.dimension.takeIf { it.isNotEmpty() })
            .joinToString(" · ").takeIf { multiple && it.isNotEmpty() }
        return Callout(setLabel(point.weightKg, point.reps, point.seconds), listOfNotNull(calendarDay(point.at), facts.ifEmpty { null }, label), "Show sets")
    }

    /** Returns to the list a graph point came from and highlights that entry; graphs never open an edit form. */
    private fun openPoint(series: Series, point: Point) {
        val screen = stack.last()
        point.logDay?.let { day ->
            focusOn("day:$day")
            return
        }
        point.cardioId?.let { id ->
            pendingFocus = "cardio:$id"
            if (stack.getOrNull(stack.lastIndex - 1)?.name == "cardio") leave() else tab("cardio")
            return
        }
        val source = point.workoutId ?: return
        val key = visitKey(source, point.at)
        if (screen.name == "graph-exercise") {
            pendingFocus = key
            leave()
            return
        }
        val workout = findWorkout(screen) ?: return
        val entry = workout.exercises.find { it.exerciseId == series.exerciseId }
            ?: return announce("That exercise is no longer in this workout.", true)
        pendingFocus = key
        go(Screen("exercise", workout.id, entry.id))
    }

    private fun explain(progress: Progress, requested: String?): Pair<String, String> {
        val name = metricNames[progress.metric] ?: "Progress"
        val auto = if (requested == "auto" || requested == null && progress.metric in listOf("estimated-max", "reps")) {
            "\n\nAutomatic picks Estimated 1RM once you log a weighted set of $MAX_ESTIMATE_REPS reps or fewer, and Reps at each weight otherwise."
        } else ""
        val clean = "Easy sets and sets tagged Lost form are left out. Each point is the best set of that day."
        val order = "\n\nLines are split by the exercises done earlier in the workout, because fatigue changes what you can lift. Stretches are left out of that order, and a stretch's own lines are not split by it."
        val body = when (progress.metric) {
            "estimated-max" -> "Estimated 1RM = 100 × weight ÷ (52.2 + 41.9 × e^(−0.055 × reps)), the Mayhew equation. Unlike Epley, its curve flattens at higher reps, so sets of 10–15 are not overestimated; it tested as one of the most accurate equations across wide rep ranges. A single rep counts as its own weight. Sets of 1–$MAX_ESTIMATE_REPS reps are used.\n\n$clean$order$auto"
            "reps" -> "Reps per set, with one line for each weight, so more reps at the same weight shows as a rise.\n\n$clean$order$auto"
            "load-at-reps" -> "Weight lifted, with one line for each rep count, so a heavier set of 8 shows as a rise on the 8-rep line.\n\n$clean$order"
            "duration" -> "Longest hold per workout, with one line for each added weight.\n\n$clean$order"
            "indexed" -> "Each line starts at 100 on its first workout and follows that exercise's own measure (estimated 1RM, reps or hold time). 110 means 10% better than the first result, so exercises with different units share one chart. A line appears once it has two workouts."
            "pace" -> "Pace is time ÷ distance, in minutes per km. Lower is faster, so the axis is flipped: higher on the chart is faster."
            "distance" -> "Distance per session, in km."
            "time" -> "Session duration."
            else -> "Effort you rated after the session, from 1 (very easy) to 10 (maximum)."
        }
        return name to "$body\n\nTap a point for details, pinch to zoom, and double-tap to reset."
    }

    private fun drawGraph(
        plot: LinearLayout, options: LinearLayout, progress: Progress,
        emptyNote: String = "No comparable sets yet. Log a work set to start this graph.", legend: Boolean = true,
    ) {
        plot.removeAllViews()
        options.removeAllViews()
        val config = resources.configuration
        val plotHeight = minOf(config.screenWidthDp * 0.78f, config.screenHeightDp * 0.5f).roundToInt().coerceIn(220, 420)
        val shell = panel().apply { setPadding(dp(6), dp(12), dp(6), dp(8)) }
        if (progress.series.isEmpty()) {
            shell.block(text(emptyNote, 15f, muted = true).apply {
                minHeight = dp(160)
                gravity = Gravity.CENTER
                setPadding(dp(16), 0, dp(16), 0)
            })
            plot.block(shell)
            return
        }
        val chart = TrainingChart(this, colors, progress, seriesColors, { series, point -> callout(progress, series, point) }, ::openPoint)
        shell.addView(chart, LinearLayout.LayoutParams(-1, dp(plotHeight)))

        val times = progress.series.flatMap { it.points }.map { it.at }
        val spanDays = ((times.max() - times.min()) / 86_400_000L).toInt()
        val ranges = listOf("1M" to 31, "3M" to 92, "1Y" to 366).filter { it.second < spanDays } + ("All" to null)
        if (ranges.size > 1) {
            val buttons = mutableListOf<Pair<Int?, Button>>()
            var chosen: Int? = null
            var userZoomed = false
            fun paint() = buttons.forEach { (days, button) ->
                val on = !userZoomed && days == chosen
                button.background = colors.touch(if (on) colors.tint else Color.TRANSPARENT, dp(12f), if (on) colors.primary else colors.outline)
                button.setTextColor(if (on) colors.text else colors.secondary)
                if (Build.VERSION.SDK_INT >= 30) button.stateDescription = if (on) "Selected" else null
            }
            val row = LinearLayout(this)
            ranges.forEach { (label, days) ->
                val button = action(label, compact = true) {
                    chosen = days
                    userZoomed = false
                    chart.showRange(days)
                    paint()
                }.apply { contentDescription = if (days == null) "Show all" else "Show last $label" }
                buttons.add(days to button)
                row.addView(button, LinearLayout.LayoutParams(0, -2, 1f).apply { if (row.childCount > 0) marginStart = dp(6) })
            }
            chart.onViewportChanged = { if (!userZoomed) { userZoomed = true; paint() } }
            chart.onReset = { chosen = null; userZoomed = false; paint() }
            paint()
            plot.block(row, 0, 10)
        }
        plot.block(shell)
        if (!legend) return

        val visible = progress.series.map { it.id }.toMutableSet()
        val readings = column().apply { visibility = View.GONE }
        fun updateReadings() {
            readings.removeAllViews()
            val entries = progress.series.withIndex().filter { it.value.id in visible }.flatMap { (index, series) ->
                series.points.map { Triple(index, series, it) }
            }.sortedByDescending { it.third.at }
            entries.forEach { (index, series, point) ->
                rule(readings)
                val info = callout(progress, series, point)
                val marker = MarkerDrawable(seriesColors[index % seriesColors.size], index, dp(12))
                readings.block(row(info.title, info.lines.joinToString(" · "), leading = marker,
                    description = (listOf(info.title) + info.lines).joinToString(", ") + ". Shows this point on the chart.") {
                    chart.select(series, point)
                    plot.scrollIntoView()
                })
            }
            if (entries.isEmpty()) empty(readings, "Turn on a line to list its points.")
        }
        progress.series.forEachIndexed { index, series ->
            val color = seriesColors[index % seriesColors.size]
            val marker = MarkerDrawable(color, index, dp(12)).apply { setBounds(0, 0, dp(12), dp(12)) }
            val label = seriesTitle(progress, series)
            if (progress.series.size == 1) {
                options.block(TextView(this).apply {
                    text = label
                    textSize = LABEL
                    setTextColor(colors.text)
                    gravity = Gravity.CENTER_VERTICAL
                    minHeight = dp(40)
                    compoundDrawablePadding = dp(10)
                    setPadding(dp(4), 0, 0, 0)
                    setCompoundDrawablesRelative(marker, null, null, null)
                    contentDescription = seriesDescription(progress, series)
                })
            } else {
                options.block(CheckBox(this).apply {
                    isSaveEnabled = false
                    text = label
                    isChecked = true
                    textSize = LABEL
                    setTextColor(colors.text)
                    minHeight = dp(48)
                    compoundDrawablePadding = dp(10)
                    contentDescription = seriesDescription(progress, series)
                    buttonTintList = ColorStateList.valueOf(color)
                    setCompoundDrawablesRelative(marker, null, null, null)
                    setOnCheckedChangeListener { _, checked ->
                        chart.changeVisibility(series.id, checked)
                        if (checked) visible.add(series.id) else visible.remove(series.id)
                        if (readings.visibility == View.VISIBLE) updateReadings()
                    }
                })
            }
        }
        lateinit var dataButton: Button
        dataButton = action("Show chart data", compact = true) {
            val expanding = readings.visibility != View.VISIBLE
            readings.visibility = if (expanding) View.VISIBLE else View.GONE
            dataButton.text = if (expanding) "Hide chart data" else "Show chart data"
            if (expanding) updateReadings()
        }
        options.block(dataButton, 10)
        options.block(readings, 8)
    }

    private companion object {
        const val PHOTO_REQUEST = 7
        const val EXPORT_REQUEST = 8
        /** Unit dropdown key that reveals the custom unit field; never stored. */
        const val CUSTOM_UNIT = "custom"
        const val TITLE = 28f
        const val HEADING = 20f
        const val ROW = 17f
        const val BODY = 16f
        const val LABEL = 14f
        const val CAPTION = 13f
    }
}
