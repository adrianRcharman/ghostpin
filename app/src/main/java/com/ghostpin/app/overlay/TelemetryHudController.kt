package com.ghostpin.app.overlay

import android.annotation.SuppressLint
import android.content.Context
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
import com.ghostpin.app.domain.math.GeoMath
import com.ghostpin.app.domain.model.SpeedUnit
import com.ghostpin.app.domain.model.TelemetrySnapshot
import com.ghostpin.app.engine.MockLocationChecker
import java.util.Locale

/**
 * Draggable floating Live Telemetry Debug HUD showing real-time
 * Lat, Lng, Altitude, Accuracy, Speed, Bearing, Update Rate, Mock Flag, and Cooldown.
 */
class TelemetryHudController(private val context: Context) {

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
            text = "Waiting for telemetry..."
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

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (16 * density).toInt()
            y = (90 * density).toInt()
        }

        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f
        root.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initX = lp.x
                    initY = lp.y
                    touchX = event.rawX
                    touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = initX + (event.rawX - touchX).toInt()
                    lp.y = initY + (event.rawY - touchY).toInt()
                    runCatching { windowManager.updateViewLayout(root, lp) }
                    true
                }
                else -> false
            }
        }

        params = lp
        rootView = root
        runCatching { windowManager.addView(root, lp) }.onFailure { rootView = null }
    }

    fun update(snapshot: TelemetrySnapshot, speedUnit: SpeedUnit) {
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
            val cdStr = if (snapshot.cooldownRemainingSeconds > 0) {
                "\nCD : ${GeoMath.formatDuration(snapshot.cooldownRemainingSeconds)}"
            } else {
                ""
            }
            r.text = String.format(
                Locale.US,
                "LAT: %s\nLNG: %s\nALT: %s  ACC: ±%.1fm\nSPD: %.1f %s (%.1fm/s)\nBRG: %.0f° %s  #%d%s",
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
}
