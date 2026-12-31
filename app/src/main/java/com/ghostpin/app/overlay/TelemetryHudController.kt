package com.ghostpin.app.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.ghostpin.app.R
import com.ghostpin.app.domain.math.GeoMath
import com.ghostpin.app.domain.model.SpeedUnit
import com.ghostpin.app.domain.model.TelemetrySnapshot
import com.ghostpin.app.engine.MockLocationChecker
import java.util.Locale

/**
 * Draggable floating Live Telemetry Debug HUD showing real-time
 * Lat, Lng, Altitude, Accuracy, Speed, Bearing, Update Rate, Mock Flag, and Cooldown.
 * Clamped to screen bounds with persistent per-orientation positioning.
 */
class TelemetryHudController(
    private val context: Context,
    private val onPositionChanged: (isLandscape: Boolean, xFrac: Float, yFrac: Float) -> Unit = { _, _, _ -> },
    private val initialPositionProvider: (isLandscape: Boolean) -> Pair<Float, Float> = { -1f to -1f }
) {

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private var rootView: LinearLayout? = null
    private var params: WindowManager.LayoutParams? = null
    private var readoutView: TextView? = null
    private var headerView: TextView? = null

    val isShowing: Boolean get() = rootView != null

    @SuppressLint("ClickableViewAccessibility")
    fun show() {
        if (!MockLocationChecker.hasOverlayPermission(context)) return
        if (rootView != null) return

        val density = context.resources.displayMetrics.density
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            contentDescription = context.getString(R.string.overlay_hud_desc)
            setPadding((10 * density).toInt(), (7 * density).toInt(), (10 * density).toInt(), (7 * density).toInt())
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#DD060A0F"))
                cornerRadius = 12f * density
                setStroke((1 * density).toInt(), Color.parseColor("#8800D4AA"))
            }
        }

        val header = TextView(context).apply {
            text = "GHOSTPIN HUD • MOCK: OFF"
            textSize = 9.5f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#00D4AA"))
        }
        headerView = header

        val readout = TextView(context).apply {
            text = context.getString(R.string.overlay_hud_waiting)
            textSize = 10f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#E2E8F0"))
            setLineSpacing(2f * density, 1f)
        }
        readoutView = readout

        root.addView(header)
        root.addView(readout)

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val (screenW, screenH) = screenBoundsPx()
        val isLand = isLandscape()
        val (savedX, savedY) = initialPositionProvider(isLand)
        val initX = if (savedX in 0f..1f) (savedX * screenW).toInt() else (16 * density).toInt()
        val initY = if (savedY in 0f..1f) (savedY * screenH).toInt() else (90 * density).toInt()

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = initX.coerceIn(0, (screenW - (60 * density).toInt()).coerceAtLeast(0))
            y = initY.coerceIn(0, (screenH - (60 * density).toInt()).coerceAtLeast(0))
        }

        var initXPos = 0
        var initYPos = 0
        var touchX = 0f
        var touchY = 0f
        root.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initXPos = lp.x
                    initYPos = lp.y
                    touchX = event.rawX
                    touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val (sw, sh) = screenBoundsPx()
                    val maxX = (sw - root.width.coerceAtLeast(80)).coerceAtLeast(0)
                    val maxY = (sh - root.height.coerceAtLeast(60)).coerceAtLeast(0)
                    lp.x = (initXPos + (event.rawX - touchX).toInt()).coerceIn(0, maxX)
                    lp.y = (initYPos + (event.rawY - touchY).toInt()).coerceIn(0, maxY)
                    runCatching { windowManager.updateViewLayout(root, lp) }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val (sw, sh) = screenBoundsPx()
                    if (sw > 0 && sh > 0) {
                        onPositionChanged(
                            isLandscape(),
                            (lp.x.toFloat() / sw).coerceIn(0f, 1f),
                            (lp.y.toFloat() / sh).coerceIn(0f, 1f)
                        )
                    }
                    true
                }
                else -> false
            }
        }

        params = lp
        rootView = root
        runCatching { windowManager.addView(root, lp) }.onFailure { rootView = null }
    }

    fun update(
        snapshot: TelemetrySnapshot,
        speedUnit: SpeedUnit,
        showPlaceName: Boolean = true,
        showSessionStats: Boolean = true
    ) {
        handler.post {
            val h = headerView ?: return@post
            val r = readoutView ?: return@post
            val mockLabel = if (snapshot.isMockFlagActive) "ON" else "OFF"
            val mockColor = if (snapshot.isMockFlagActive) "#00D4AA" else "#F87171"
            h.text = "HUD • MOCK: $mockLabel • ${snapshot.pollingRateMs}ms"
            h.setTextColor(Color.parseColor(mockColor))

            val p = snapshot.actualEmitted ?: snapshot.targetPin
            val latStr = p?.let { String.format(Locale.US, "%.6f", it.lat) } ?: "--"
            val lngStr = p?.let { String.format(Locale.US, "%.6f", it.lng) } ?: "--"
            val altStr = p?.let { String.format(Locale.US, "%.1fm", it.alt) } ?: "--"
            val spdConverted = speedUnit.fromKmh(snapshot.speedMps * 3.6)
            val cardinal = GeoMath.cardinalDirection(snapshot.bearingDegrees.toDouble())
            val placeLine = if (showPlaceName && snapshot.resolvedPlaceName.isNotBlank()) {
                "\nLOC: ${snapshot.resolvedPlaceName.take(36)}"
            } else {
                ""
            }
            val sessionLine = if (showSessionStats) {
                "\nSES: ${GeoMath.formatDistance(snapshot.sessionDistanceMeters)} • ${GeoMath.formatDuration(snapshot.sessionElapsedSeconds)}"
            } else {
                ""
            }
            val cdStr = if (snapshot.cooldownRemainingSeconds > 0) {
                "\nCD : ${GeoMath.formatDuration(snapshot.cooldownRemainingSeconds)}"
            } else {
                ""
            }
            r.text = String.format(
                Locale.US,
                "LAT: %s\nLNG: %s\nALT: %s  ACC: ±%.1fm\nSPD: %.1f %s (%.1fm/s)\nBRG: %.0f° %s  #%d%s%s%s",
                latStr,
                lngStr,
                altStr,
                snapshot.accuracyMeters,
                spdConverted,
                speedUnit.suffix,
                snapshot.speedMps,
                snapshot.bearingDegrees,
                cardinal,
                snapshot.tickCount,
                placeLine,
                sessionLine,
                cdStr
            )
        }
    }

    fun hide() {
        rootView?.let { v ->
            runCatching { windowManager.removeView(v) }
        }
        rootView = null
        readoutView = null
        headerView = null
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
}
