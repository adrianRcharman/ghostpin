package com.ghostpin.app.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import com.ghostpin.app.R
import com.ghostpin.app.data.db.FavoriteEntity
import com.ghostpin.app.domain.model.JoystickMode
import com.ghostpin.app.domain.model.SpeedPreset
import com.ghostpin.app.engine.JoystickVectorSource
import com.ghostpin.app.engine.MockLocationChecker
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Floating draw-over-apps joystick overlay using native WindowManager Views.
 *
 * Improvements:
 * - Screen-bounds clamped drag (no FLAG_LAYOUT_NO_LIMITS off-screen loss)
 * - Persistent normalized (xFraction, yFraction) position per portrait/landscape orientation
 * - 1-tap collapsible floating mini-bubble mode
 * - Quick-favorites dropdown picker for instant teleportation over other apps
 * - Auto-Walk unlock & STOP properly reset thumbstick knob / D-pad highlight
 * - TalkBack contentDescriptions and AccessibilityDelegate on custom Canvas pads
 */
class JoystickOverlayController(
    private val context: Context,
    private val onCycleSpeedPreset: () -> Unit,
    private val onToggleCompass: (Boolean) -> Unit,
    private val onToggleMode: (JoystickMode) -> Unit,
    private val onEmergencyStop: () -> Unit,
    private val onClose: () -> Unit,
    private val onQuickFavoriteSelected: (FavoriteEntity) -> Unit = {},
    private val onPositionChanged: (isLandscape: Boolean, xFrac: Float, yFrac: Float) -> Unit = { _, _, _ -> },
    private val initialPositionProvider: (isLandscape: Boolean) -> Pair<Float, Float> = { -1f to -1f }
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val accessibilityManager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
    private val radialWheel = RadialFavoritesWheel(context, windowManager)
    private val handler = Handler(Looper.getMainLooper())
    private var rootView: LinearLayout? = null
    private var fullPanel: LinearLayout? = null
    private var miniBubble: TextView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var stickContainer: LinearLayout? = null
    private var analogView: AnalogStickView? = null
    private var dpadView: DPadView? = null
    private var speedChip: TextView? = null
    private var lockChip: TextView? = null
    private var sprintChip: TextView? = null
    private var compassChip: TextView? = null
    private var modeChip: TextView? = null

    private var currentSizeDp = 150
    private var activeOpacity = 0.92f
    private var idleOpacity = 0.42f
    private var currentMode = JoystickMode.ANALOG
    private var compassMode = false
    private var hapticsEnabled = true
    private var autoLocked = false
    private var isCollapsed = false
    private var currentPreset = SpeedPreset.WALK
    private var cachedFavorites: List<FavoriteEntity> = emptyList()

    private val fadeRunnable = Runnable {
        if (!autoLocked) {
            rootView?.animate()?.alpha(idleOpacity)?.setDuration(350)?.start()
        }
    }

    val isShowing: Boolean get() = rootView != null

    fun setFavorites(favs: List<FavoriteEntity>) {
        cachedFavorites = favs
    }

    fun show() {
        if (!MockLocationChecker.hasOverlayPermission(context)) return
        if (rootView != null) {
            applyConfig()
            return
        }

        val density = context.resources.displayMetrics.density
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            alpha = activeOpacity
        }

        // Collapsible Mini-Bubble
        val bubble = TextView(context).apply {
            text = "◎"
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#00F5C4"))
            gravity = Gravity.CENTER
            contentDescription = context.getString(R.string.overlay_joy_expand)
            val sizePx = (48 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(sizePx, sizePx)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#DD0D151F"))
                setStroke((2f * density).toInt(), Color.parseColor("#CC00D4AA"))
            }
            visibility = View.GONE
            setOnClickListener {
                wakeAlpha()
                setCollapsed(false)
            }
        }
        miniBubble = bubble
        attachDragListener(bubble)
        root.addView(bubble)

        // Full Joystick Panel
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding((8 * density).toInt(), (8 * density).toInt(), (8 * density).toInt(), (8 * density).toInt())
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#CC0D151F"))
                cornerRadius = 22f * density
                setStroke((1.2f * density).toInt(), Color.parseColor("#6600D4AA"))
            }
        }
        fullPanel = panel

        // Top control bar (drag handle + speed + compass + mode + favorites + minimize + close)
        val topBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (6 * density).toInt())
            contentDescription = context.getString(R.string.overlay_joy_handle)
        }

        val speedBtn = createChip(currentPreset.shortLabel, "#00D4AA", context.getString(R.string.overlay_joy_cycle_speed)) {
            wakeAlpha()
            performHaptic(speedChip)
            onCycleSpeedPreset()
        }
        speedChip = speedBtn

        val compassBtn = createChip(
            if (compassMode) "N↑" else "M",
            if (compassMode) "#38BDF8" else "#94A3B8",
            context.getString(R.string.overlay_joy_compass)
        ) {
            wakeAlpha()
            performHaptic(compassChip)
            compassMode = !compassMode
            updateCompassChip()
            onToggleCompass(compassMode)
        }
        compassChip = compassBtn

        lateinit var modeBtn: TextView
        modeBtn = createChip(
            if (currentMode == JoystickMode.ANALOG) "D" else "A",
            "#CBD5E1",
            context.getString(R.string.overlay_joy_mode)
        ) {
            wakeAlpha()
            currentMode = if (currentMode == JoystickMode.ANALOG) JoystickMode.DPAD else JoystickMode.ANALOG
            modeBtn.text = if (currentMode == JoystickMode.ANALOG) "D" else "A"
            rebuildPadView()
            onToggleMode(currentMode)
        }
        modeChip = modeBtn

        lateinit var favBtn: TextView
        favBtn = createChip("★", "#FBBF24", context.getString(R.string.overlay_joy_favorites)) {
            wakeAlpha()
            showQuickFavoritesMenu(favBtn)
        }

        val minBtn = createChip("–", "#94A3B8", context.getString(R.string.overlay_joy_minimize)) {
            wakeAlpha()
            setCollapsed(true)
        }

        val closeBtn = createChip("✕", "#F87171", context.getString(R.string.overlay_joy_close)) {
            hide()
            onClose()
        }

        topBar.addView(speedBtn)
        topBar.addView(spacer(density))
        topBar.addView(compassBtn)
        topBar.addView(spacer(density))
        topBar.addView(modeBtn)
        topBar.addView(spacer(density))
        topBar.addView(favBtn)
        topBar.addView(spacer(density))
        topBar.addView(minBtn)
        topBar.addView(spacer(density))
        topBar.addView(closeBtn)
        attachDragListener(topBar)
        panel.addView(topBar)

        val padHolder = LinearLayout(context).apply {
            gravity = Gravity.CENTER
            orientation = LinearLayout.VERTICAL
        }
        stickContainer = padHolder
        panel.addView(padHolder)
        rebuildPadView()

        val bottomBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (6 * density).toInt(), 0, 0)
        }

        val lockBtn = createChip("LOCK", "#94A3B8", context.getString(R.string.overlay_joy_lock)) {
            wakeAlpha()
            performHaptic(lockChip)
            autoLocked = JoystickVectorSource.toggleAutoWalkLock()
            updateLockChip()
            if (!autoLocked) {
                resetPadVisuals()
            }
        }
        lockChip = lockBtn

        val sprintBtn = createHoldSprintChip { pressing ->
            wakeAlpha()
            JoystickVectorSource.setSprinting(pressing)
            updateSprintChip(pressing)
        }
        sprintChip = sprintBtn

        val stopBtn = createChip("STOP", "#FF5252", context.getString(R.string.overlay_joy_stop)) {
            performHaptic(rootView, HapticFeedbackConstants.LONG_PRESS)
            JoystickVectorSource.reset()
            autoLocked = false
            updateLockChip()
            resetPadVisuals()
            onEmergencyStop()
        }

        bottomBar.addView(lockBtn)
        bottomBar.addView(spacer(density))
        bottomBar.addView(sprintBtn)
        bottomBar.addView(spacer(density))
        bottomBar.addView(stopBtn)
        panel.addView(bottomBar)

        root.addView(panel)

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val (screenW, screenH) = screenBoundsPx()
        val isLand = isLandscape()
        val (savedX, savedY) = initialPositionProvider(isLand)
        val initX = if (savedX in 0f..1f) (savedX * screenW).toInt() else (24 * density).toInt()
        val initY = if (savedY in 0f..1f) (savedY * screenH).toInt() else (160 * density).toInt()

        // No FLAG_LAYOUT_NO_LIMITS — keep overlay permanently clamped on-screen
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.START
            x = initX.coerceIn(0, (screenW - (60 * density).toInt()).coerceAtLeast(0))
            y = initY.coerceIn(0, (screenH - (60 * density).toInt()).coerceAtLeast(0))
        }

        layoutParams = params
        rootView = root
        runCatching {
            windowManager.addView(root, params)
            scheduleIdleFade()
        }.onFailure {
            rootView = null
        }
    }

    private fun setCollapsed(collapsed: Boolean) {
        isCollapsed = collapsed
        fullPanel?.visibility = if (collapsed) View.GONE else View.VISIBLE
        miniBubble?.visibility = if (collapsed) View.VISIBLE else View.GONE
        clampCurrentPosition()
    }

    private fun showQuickFavoritesMenu(anchor: View) {
        val favs = cachedFavorites
        if (favs.isEmpty()) return
        // Retain accessible TalkBack-friendly list fallback when touch exploration is active
        if (accessibilityManager?.isTouchExplorationEnabled == true) {
            val popup = PopupMenu(context, anchor)
            favs.take(12).forEachIndexed { idx, fav ->
                popup.menu.add(0, idx, idx, fav.name)
            }
            popup.setOnMenuItemClickListener { item ->
                val fav = favs.getOrNull(item.itemId) ?: return@setOnMenuItemClickListener false
                performHaptic(anchor)
                onQuickFavoriteSelected(fav)
                true
            }
            runCatching { popup.show() }
            return
        }

        if (radialWheel.isShowing) {
            radialWheel.dismiss()
            return
        }
        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        radialWheel.show(
            favorites = favs,
            anchorX = loc[0] + anchor.width / 2,
            anchorY = loc[1] + anchor.height / 2,
            onSelected = { fav ->
                performHaptic(anchor)
                onQuickFavoriteSelected(fav)
            }
        )
    }

    private fun performHaptic(view: View?, constant: Int = HapticFeedbackConstants.KEYBOARD_TAP) {
        if (!hapticsEnabled) return
        runCatching { view?.performHapticFeedback(constant) }
    }

    fun hide() {
        radialWheel.dismiss()
        handler.removeCallbacks(fadeRunnable)
        rootView?.let { v ->
            runCatching { windowManager.removeView(v) }
        }
        rootView = null
        fullPanel = null
        miniBubble = null
        analogView = null
        dpadView = null
        isCollapsed = false
        JoystickVectorSource.reset()
        autoLocked = false
    }

    fun resetPadVisuals() {
        handler.post {
            analogView?.reset()
            dpadView?.reset()
        }
    }

    fun updateConfig(
        sizeDp: Int,
        activeOpacity: Float,
        idleOpacity: Float,
        mode: JoystickMode,
        compassEnabled: Boolean,
        speedPreset: SpeedPreset,
        hapticsEnabled: Boolean = true
    ) {
        val sizeChanged = sizeDp != currentSizeDp
        val modeChanged = mode != currentMode
        this.currentSizeDp = sizeDp.coerceIn(100, 260)
        this.activeOpacity = activeOpacity.coerceIn(0.3f, 1.0f)
        this.idleOpacity = idleOpacity.coerceIn(0.15f, 1.0f)
        this.currentMode = mode
        this.compassMode = compassEnabled
        this.hapticsEnabled = hapticsEnabled
        this.currentPreset = speedPreset

        handler.post {
            if (rootView == null) return@post
            speedChip?.text = speedPreset.shortLabel
            updateCompassChip()
            modeChip?.text = if (currentMode == JoystickMode.ANALOG) "D" else "A"
            if (sizeChanged || modeChanged) {
                rebuildPadView()
            }
            applyConfig()
        }
    }

    private fun applyConfig() {
        rootView?.alpha = activeOpacity
        clampCurrentPosition()
        scheduleIdleFade()
    }

    private fun rebuildPadView() {
        val container = stickContainer ?: return
        val density = context.resources.displayMetrics.density
        val sizePx = (currentSizeDp * density).toInt()
        container.removeAllViews()
        if (currentMode == JoystickMode.ANALOG) {
            val stick = AnalogStickView(
                context = context,
                isAutoLocked = { autoLocked },
                onMove = { dx, dy ->
                    wakeAlpha()
                    JoystickVectorSource.updateFromPad(dx, dy, autoLocked = autoLocked)
                },
                onRelease = {
                    if (!autoLocked) {
                        JoystickVectorSource.updateFromPad(0f, 0f, autoLocked = false)
                        scheduleIdleFade()
                    }
                }
            )
            analogView = stick
            dpadView = null
            container.addView(stick, LinearLayout.LayoutParams(sizePx, sizePx))
        } else {
            val dpad = DPadView(
                context = context,
                isAutoLocked = { autoLocked },
                onVector = { dx, dy ->
                    wakeAlpha()
                    JoystickVectorSource.updateFromPad(dx, dy, autoLocked = autoLocked)
                },
                onRelease = {
                    if (!autoLocked) {
                        JoystickVectorSource.updateFromPad(0f, 0f, autoLocked = false)
                        scheduleIdleFade()
                    }
                }
            )
            dpadView = dpad
            analogView = null
            container.addView(dpad, LinearLayout.LayoutParams(sizePx, sizePx))
        }
    }

    private fun wakeAlpha() {
        handler.removeCallbacks(fadeRunnable)
        rootView?.animate()?.cancel()
        rootView?.alpha = activeOpacity
    }

    private fun scheduleIdleFade() {
        handler.removeCallbacks(fadeRunnable)
        handler.postDelayed(fadeRunnable, 3000L)
    }

    private fun updateLockChip() {
        lockChip?.apply {
            text = if (autoLocked) "LOCKED" else "LOCK"
            setTextColor(Color.parseColor(if (autoLocked) "#00D4AA" else "#94A3B8"))
        }
    }

    private fun updateSprintChip(active: Boolean) {
        sprintChip?.apply {
            text = if (active) "2X!" else "2X"
            setTextColor(Color.parseColor(if (active) "#FBBF24" else "#E2E8F0"))
        }
    }

    private fun updateCompassChip() {
        compassChip?.apply {
            text = if (compassMode) "N↑" else "M"
            setTextColor(Color.parseColor(if (compassMode) "#38BDF8" else "#94A3B8"))
        }
    }

    private fun createChip(label: String, textColorHex: String, a11yDesc: String, onClick: () -> Unit): TextView {
        val density = context.resources.displayMetrics.density
        return TextView(context).apply {
            text = label
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor(textColorHex))
            gravity = Gravity.CENTER
            contentDescription = a11yDesc
            minWidth = (28 * density).toInt()
            minHeight = (30 * density).toInt()
            setPadding((6 * density).toInt(), (4 * density).toInt(), (6 * density).toInt(), (4 * density).toInt())
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#FF162230"))
                cornerRadius = 10f * density
            }
            setOnClickListener { onClick() }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createHoldSprintChip(onSprintChange: (Boolean) -> Unit): TextView {
        val density = context.resources.displayMetrics.density
        return TextView(context).apply {
            text = "2X"
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#E2E8F0"))
            gravity = Gravity.CENTER
            contentDescription = context.getString(R.string.overlay_joy_sprint)
            minHeight = (30 * density).toInt()
            setPadding((8 * density).toInt(), (4 * density).toInt(), (8 * density).toInt(), (4 * density).toInt())
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#FF292014"))
                cornerRadius = 10f * density
                setStroke((1 * density).toInt(), Color.parseColor("#88FBBF24"))
            }
            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { onSprintChange(true); true }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { onSprintChange(false); true }
                    else -> false
                }
            }
        }
    }

    private fun spacer(density: Float): View =
        View(context).apply {
            layoutParams = LinearLayout.LayoutParams((3 * density).toInt(), 1)
        }

    private fun screenBoundsPx(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = windowManager.currentWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val dm = context.resources.displayMetrics
            dm.widthPixels to dm.heightPixels
        }
    }

    private fun isLandscape(): Boolean =
        context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private fun clampCurrentPosition() {
        val lp = layoutParams ?: return
        val root = rootView ?: return
        val (screenW, screenH) = screenBoundsPx()
        val w = root.width.takeIf { it > 0 } ?: 120
        val h = root.height.takeIf { it > 0 } ?: 120
        lp.x = lp.x.coerceIn(0, (screenW - w).coerceAtLeast(0))
        lp.y = lp.y.coerceIn(0, (screenH - h).coerceAtLeast(0))
        runCatching { windowManager.updateViewLayout(root, lp) }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragListener(handle: View) {
        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f
        handle.setOnTouchListener { v, event ->
            val lp = layoutParams ?: return@setOnTouchListener false
            val root = rootView ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    wakeAlpha()
                    initX = lp.x
                    initY = lp.y
                    touchX = event.rawX
                    touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val (screenW, screenH) = screenBoundsPx()
                    val maxX = (screenW - root.width.coerceAtLeast(80)).coerceAtLeast(0)
                    val maxY = (screenH - root.height.coerceAtLeast(80)).coerceAtLeast(0)
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (touchY - event.rawY).toInt()
                    lp.x = (initX + dx).coerceIn(0, maxX)
                    lp.y = (initY + dy).coerceIn(0, maxY)
                    runCatching { windowManager.updateViewLayout(root, lp) }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val (screenW, screenH) = screenBoundsPx()
                    if (screenW > 0 && screenH > 0) {
                        onPositionChanged(
                            isLandscape(),
                            (lp.x.toFloat() / screenW).coerceIn(0f, 1f),
                            (lp.y.toFloat() / screenH).coerceIn(0f, 1f)
                        )
                    }
                    if (hypot(event.rawX - touchX, event.rawY - touchY) < 12f) {
                        v.performClick()
                    }
                    scheduleIdleFade()
                    true
                }
                else -> false
            }
        }
    }

    /** Smooth custom Canvas analog thumbstick view with TalkBack semantics. */
    private class AnalogStickView(
        context: Context,
        private val isAutoLocked: () -> Boolean,
        private val onMove: (dx: Float, dy: Float) -> Unit,
        private val onRelease: () -> Unit
    ) : View(context) {

        init {
            isFocusable = true
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
            contentDescription = "Analog GPS movement joystick. Drag in any direction to walk."
            accessibilityDelegate = object : AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = "android.widget.SeekBar"
                    info.contentDescription = contentDescription
                }
            }
        }

        private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#661E2F42")
            style = Paint.Style.FILL
        }
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#AA00D4AA")
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        private val knobPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#EE00D4AA")
            style = Paint.Style.FILL
        }
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#AAFFFFFF")
            textAlign = Paint.Align.CENTER
            textSize = 24f
            typeface = Typeface.DEFAULT_BOLD
        }

        private var knobX = 0f
        private var knobY = 0f

        fun reset() {
            knobX = 0f
            knobY = 0f
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val outerR = minOf(cx, cy) * 0.90f
            val knobR = outerR * 0.34f
            val travel = outerR - knobR * 0.65f

            canvas.drawCircle(cx, cy, outerR, basePaint)
            canvas.drawCircle(cx, cy, outerR, ringPaint)
            labelPaint.textSize = outerR * 0.20f
            canvas.drawText("N", cx, cy - outerR + labelPaint.textSize * 1.15f, labelPaint)
            canvas.drawText("S", cx, cy + outerR - labelPaint.textSize * 0.45f, labelPaint)
            canvas.drawText("E", cx + outerR - labelPaint.textSize * 0.8f, cy + labelPaint.textSize * 0.35f, labelPaint)
            canvas.drawText("W", cx - outerR + labelPaint.textSize * 0.8f, cy + labelPaint.textSize * 0.35f, labelPaint)

            val drawX = cx + knobX * travel
            val drawY = cy - knobY * travel
            canvas.drawCircle(drawX, drawY, knobR, knobPaint)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            val cx = width / 2f
            val cy = height / 2f
            val maxR = minOf(cx, cy) * 0.72f
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    val rawDx = event.x - cx
                    val rawDy = cy - event.y
                    val dist = hypot(rawDx, rawDy)
                    if (dist > maxR && dist > 0f) {
                        val angle = atan2(rawDy, rawDx)
                        knobX = cos(angle)
                        knobY = sin(angle)
                    } else if (maxR > 0f) {
                        knobX = (rawDx / maxR).coerceIn(-1f, 1f)
                        knobY = (rawDy / maxR).coerceIn(-1f, 1f)
                    }
                    onMove(knobX, knobY)
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!isAutoLocked()) {
                        reset()
                    }
                    onRelease()
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }

    /** 8-way directional pad view with TalkBack semantics. */
    private class DPadView(
        context: Context,
        private val isAutoLocked: () -> Boolean,
        private val onVector: (dx: Float, dy: Float) -> Unit,
        private val onRelease: () -> Unit
    ) : View(context) {

        init {
            isFocusable = true
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
            contentDescription = "8-way directional GPS movement pad. Touch a direction to walk."
        }

        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#661E2F42")
            style = Paint.Style.FILL
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#AA38BDF8")
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#BB00D4AA")
            style = Paint.Style.FILL
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
        private var activeDx = 0f
        private var activeDy = 0f

        fun reset() {
            activeDx = 0f
            activeDy = 0f
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val r = minOf(cx, cy) * 0.90f
            canvas.drawCircle(cx, cy, r, bgPaint)
            canvas.drawCircle(cx, cy, r, strokePaint)

            textPaint.textSize = r * 0.30f
            if (activeDx != 0f || activeDy != 0f) {
                canvas.drawCircle(cx + activeDx * r * 0.5f, cy - activeDy * r * 0.5f, r * 0.25f, activePaint)
            }
            canvas.drawText("▲", cx, cy - r * 0.50f, textPaint)
            canvas.drawText("▼", cx, cy + r * 0.72f, textPaint)
            canvas.drawText("◀", cx - r * 0.62f, cy + r * 0.12f, textPaint)
            canvas.drawText("▶", cx + r * 0.62f, cy + r * 0.12f, textPaint)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            val cx = width / 2f
            val cy = height / 2f
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    val rawDx = event.x - cx
                    val rawDy = cy - event.y
                    val angleDeg = ((Math.toDegrees(atan2(rawDx.toDouble(), rawDy.toDouble())) + 360.0) % 360.0)
                    val snappedRad = Math.toRadians((Math.round(angleDeg / 45.0) * 45.0))
                    activeDx = sin(snappedRad).toFloat()
                    activeDy = cos(snappedRad).toFloat()
                    onVector(activeDx, activeDy)
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!isAutoLocked()) {
                        reset()
                    }
                    onRelease()
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }
}
