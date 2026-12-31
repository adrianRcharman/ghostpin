package com.ghostpin.app.overlay

import android.annotation.SuppressLint
import android.content.Context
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
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.ghostpin.app.domain.model.JoystickMode
import com.ghostpin.app.domain.model.SpeedPreset
import com.ghostpin.app.engine.JoystickVectorSource
import com.ghostpin.app.engine.MockLocationChecker
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Floating draw-over-apps joystick overlay using pure native WindowManager Views
 * so it remains rock-solid over any app or game with zero Compose lifecycle issues.
 *
 * Features:
 * - Analog thumbstick OR 8-way D-Pad toggle
 * - Auto-Walk Lock button
 * - Hold-to-Sprint Boost (2x speed multiplier)
 * - Speed preset cycle chip (W/J/B/D)
 * - Emergency Stop button
 * - Draggable header handle
 * - Configurable size, active opacity, and automatic idle opacity fade
 */
class JoystickOverlayController(
    private val context: Context,
    private val onCycleSpeedPreset: () -> Unit,
    private val onToggleCompass: (Boolean) -> Unit,
    private val onToggleMode: (JoystickMode) -> Unit,
    private val onEmergencyStop: () -> Unit,
    private val onClose: () -> Unit
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private var rootView: LinearLayout? = null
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
    private var autoLocked = false
    private var currentPreset = SpeedPreset.WALK

    private val fadeRunnable = Runnable {
        if (!autoLocked) {
            rootView?.animate()?.alpha(idleOpacity)?.setDuration(350)?.start()
        }
    }

    val isShowing: Boolean get() = rootView != null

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
            setPadding((8 * density).toInt(), (8 * density).toInt(), (8 * density).toInt(), (8 * density).toInt())
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#CC0D151F"))
                cornerRadius = 22f * density
                setStroke((1.2f * density).toInt(), Color.parseColor("#6600D4AA"))
            }
            alpha = activeOpacity
        }

        // Top control bar (drag handle + speed + compass + close)
        val topBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (6 * density).toInt())
        }

        val speedBtn = createChip(currentPreset.shortLabel, "#00D4AA") {
            wakeAlpha()
            onCycleSpeedPreset()
        }
        speedChip = speedBtn

        val compassBtn = createChip(if (compassMode) "N↑" else "M", if (compassMode) "#38BDF8" else "#94A3B8") {
            wakeAlpha()
            compassMode = !compassMode
            updateCompassChip()
            onToggleCompass(compassMode)
        }
        compassChip = compassBtn

        lateinit var modeBtn: TextView
        modeBtn = createChip(if (currentMode == JoystickMode.ANALOG) "D" else "A", "#CBD5E1") {
            wakeAlpha()
            currentMode = if (currentMode == JoystickMode.ANALOG) JoystickMode.DPAD else JoystickMode.ANALOG
            modeBtn.text = if (currentMode == JoystickMode.ANALOG) "D" else "A"
            rebuildPadView()
            onToggleMode(currentMode)
        }
        modeChip = modeBtn

        val closeBtn = createChip("✕", "#F87171") {
            hide()
            onClose()
        }

        topBar.addView(speedBtn)
        topBar.addView(spacer(density))
        topBar.addView(compassBtn)
        topBar.addView(spacer(density))
        topBar.addView(modeBtn)
        topBar.addView(spacer(density))
        topBar.addView(closeBtn)

        // Attach drag listener to top bar
        attachDragListener(topBar)

        root.addView(topBar)

        // Center pad container
        val padHolder = LinearLayout(context).apply {
            gravity = Gravity.CENTER
            orientation = LinearLayout.VERTICAL
        }
        stickContainer = padHolder
        root.addView(padHolder)
        rebuildPadView()

        // Bottom action row: Auto-Walk Lock, Hold-to-Sprint, Kill Stop
        val bottomBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (6 * density).toInt(), 0, 0)
        }

        val lockBtn = createChip("LOCK", "#94A3B8") {
            wakeAlpha()
            autoLocked = JoystickVectorSource.toggleAutoWalkLock()
            updateLockChip()
        }
        lockChip = lockBtn

        val sprintBtn = createHoldSprintChip { pressing ->
            wakeAlpha()
            JoystickVectorSource.setSprinting(pressing)
            updateSprintChip(pressing)
        }
        sprintChip = sprintBtn

        val stopBtn = createChip("STOP", "#FF5252") {
            JoystickVectorSource.reset()
            autoLocked = false
            updateLockChip()
            onEmergencyStop()
        }

        bottomBar.addView(lockBtn)
        bottomBar.addView(spacer(density))
        bottomBar.addView(sprintBtn)
        bottomBar.addView(spacer(density))
        bottomBar.addView(stopBtn)
        root.addView(bottomBar)

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.START
            x = (24 * density).toInt()
            y = (160 * density).toInt()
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

    fun hide() {
        handler.removeCallbacks(fadeRunnable)
        rootView?.let { v ->
            runCatching { windowManager.removeView(v) }
        }
        rootView = null
        analogView = null
        dpadView = null
        JoystickVectorSource.reset()
        autoLocked = false
    }

    fun updateConfig(
        sizeDp: Int,
        activeOpacity: Float,
        idleOpacity: Float,
        mode: JoystickMode,
        compassEnabled: Boolean,
        speedPreset: SpeedPreset
    ) {
        val sizeChanged = sizeDp != currentSizeDp
        val modeChanged = mode != currentMode
        this.currentSizeDp = sizeDp.coerceIn(100, 260)
        this.activeOpacity = activeOpacity.coerceIn(0.3f, 1.0f)
        this.idleOpacity = idleOpacity.coerceIn(0.15f, 1.0f)
        this.currentMode = mode
        this.compassMode = compassEnabled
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

    private fun createChip(label: String, textColorHex: String, onClick: () -> Unit): TextView {
        val density = context.resources.displayMetrics.density
        return TextView(context).apply {
            text = label
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor(textColorHex))
            gravity = Gravity.CENTER
            setPadding((7 * density).toInt(), (4 * density).toInt(), (7 * density).toInt(), (4 * density).toInt())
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
            setPadding((8 * density).toInt(), (4 * density).toInt(), (8 * density).toInt(), (4 * density).toInt())
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#FF292014"))
                cornerRadius = 10f * density
                setStroke((1 * density).toInt(), Color.parseColor("#88FBBF24"))
            }
            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        onSprintChange(true)
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        onSprintChange(false)
                        true
                    }
                    else -> false
                }
            }
        }
    }

    private fun spacer(density: Float): View =
        View(context).apply {
            layoutParams = LinearLayout.LayoutParams((4 * density).toInt(), 1)
        }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragListener(handle: View) {
        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f
        handle.setOnTouchListener { _, event ->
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
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (touchY - event.rawY).toInt() // bottom gravity
                    lp.x = initX + dx
                    lp.y = initY + dy
                    runCatching { windowManager.updateViewLayout(root, lp) }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    scheduleIdleFade()
                    true
                }
                else -> false
            }
        }
    }

    /** Smooth custom Canvas analog thumbstick view. */
    private class AnalogStickView(
        context: Context,
        private val isAutoLocked: () -> Boolean,
        private val onMove: (dx: Float, dy: Float) -> Unit,
        private val onRelease: () -> Unit
    ) : View(context) {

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

        private var knobX = 0f // normalized -1..1
        private var knobY = 0f // normalized -1..1 (up = +1)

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
                    val rawDy = cy - event.y // invert screen Y so up = +1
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
                        knobX = 0f
                        knobY = 0f
                        invalidate()
                    }
                    onRelease()
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }

    /** 8-way directional pad view for crisp D-Pad steering. */
    private class DPadView(
        context: Context,
        private val isAutoLocked: () -> Boolean,
        private val onVector: (dx: Float, dy: Float) -> Unit,
        private val onRelease: () -> Unit
    ) : View(context) {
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
                    // Snap to nearest 45-degree cardinal/diagonal
                    val snappedRad = Math.toRadians((Math.round(angleDeg / 45.0) * 45.0))
                    activeDx = sin(snappedRad).toFloat()
                    activeDy = cos(snappedRad).toFloat()
                    onVector(activeDx, activeDy)
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!isAutoLocked()) {
                        activeDx = 0f
                        activeDy = 0f
                        invalidate()
                    }
                    onRelease()
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }
}
