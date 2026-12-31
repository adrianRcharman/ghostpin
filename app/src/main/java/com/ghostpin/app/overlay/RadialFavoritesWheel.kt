package com.ghostpin.app.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import com.ghostpin.app.data.db.FavoriteEntity
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Pure JVM-testable geometry helper for the 1-thumb radial quick-favorites wheel.
 */
object RadialWheelMath {
    const val MAX_SLICES = 8

    /**
     * Maps a pointer offset (dx, dy) relative to wheel center (positive Y downward, screen space)
     * to a 0-based slice index clockwise starting from 12 o'clock (top), or null when inside
     * the center cancel zone or outside the wheel.
     */
    fun sliceIndexFor(
        dx: Float,
        dy: Float,
        innerRadius: Float,
        outerRadius: Float,
        sliceCount: Int
    ): Int? {
        if (sliceCount <= 0 || outerRadius <= innerRadius) return null
        val dist = hypot(dx, dy)
        if (dist < innerRadius || dist > outerRadius * 1.25f) return null
        val sweep = (2.0 * PI) / sliceCount
        // Angle clockwise from top (0 = 12 o'clock, PI/2 = 3 o'clock)
        var angle = atan2(dx.toDouble(), -dy.toDouble())
        if (angle < 0.0) angle += 2.0 * PI
        val shifted = (angle + sweep / 2.0) % (2.0 * PI)
        return (shifted / sweep).toInt().coerceIn(0, sliceCount - 1)
    }
}

/**
 * Floating 1-thumb radial pie-menu overlay showing up to 8 saved favorites around the trigger.
 */
class RadialFavoritesWheel(
    private val context: Context,
    private val windowManager: WindowManager
) {
    private var wheelView: RadialFavoritesWheelView? = null

    val isShowing: Boolean get() = wheelView != null

    fun show(
        favorites: List<FavoriteEntity>,
        anchorX: Int,
        anchorY: Int,
        onSelected: (FavoriteEntity) -> Unit,
        onDismiss: () -> Unit = {}
    ) {
        dismiss()
        val items = favorites.take(RadialWheelMath.MAX_SLICES)
        if (items.isEmpty()) return

        val density = context.resources.displayMetrics.density
        val sizePx = (240 * density).toInt()
        val (screenW, screenH) = screenBoundsPx()

        val view = RadialFavoritesWheelView(
            context = context,
            favorites = items,
            onSelected = { fav ->
                dismiss()
                onSelected(fav)
            },
            onCancel = {
                dismiss()
                onDismiss()
            }
        )

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val lp = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (anchorX - sizePx / 2).coerceIn(0, (screenW - sizePx).coerceAtLeast(0))
            y = (anchorY - sizePx / 2).coerceIn(0, (screenH - sizePx).coerceAtLeast(0))
        }

        wheelView = view
        runCatching { windowManager.addView(view, lp) }.onFailure { wheelView = null }
    }

    fun dismiss() {
        wheelView?.let { v -> runCatching { windowManager.removeView(v) } }
        wheelView = null
    }

    private fun screenBoundsPx(): Pair<Int, Int> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = windowManager.currentWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val dm = context.resources.displayMetrics
            dm.widthPixels to dm.heightPixels
        }

    private class RadialFavoritesWheelView(
        context: Context,
        private val favorites: List<FavoriteEntity>,
        private val onSelected: (FavoriteEntity) -> Unit,
        private val onCancel: () -> Unit
    ) : View(context) {

        private var hoveredIndex: Int? = null
        private val sliceRect = RectF()

        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E60A131C")
            style = Paint.Style.FILL
        }
        private val hoverPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#CC00D4AA")
            style = Paint.Style.FILL
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#8800D4AA")
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        private val centerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F0162230")
            style = Paint.Style.FILL
        }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }

        init {
            contentDescription = "Quick favorites radial wheel. Tap a favorite or tap center to close."
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val outerR = minOf(cx, cy) * 0.94f
            val innerR = outerR * 0.30f
            val sweepDeg = 360f / favorites.size

            sliceRect.set(cx - outerR, cy - outerR, cx + outerR, cy + outerR)
            canvas.drawCircle(cx, cy, outerR, bgPaint)

            favorites.forEachIndexed { idx, fav ->
                val startDeg = -90f - sweepDeg / 2f + idx * sweepDeg
                if (hoveredIndex == idx) {
                    canvas.drawArc(sliceRect, startDeg, sweepDeg, true, hoverPaint)
                }
                canvas.drawArc(sliceRect, startDeg, sweepDeg, true, strokePaint)

                val midRad = Math.toRadians((startDeg + sweepDeg / 2f).toDouble())
                val labelR = (innerR + outerR) * 0.54f
                val lx = cx + (cos(midRad) * labelR).toFloat()
                val ly = cy + (sin(midRad) * labelR).toFloat()

                dotPaint.color = runCatching { Color.parseColor(fav.colorHex) }.getOrDefault(Color.parseColor("#00D4AA"))
                canvas.drawCircle(lx, ly - 14f, 7f, dotPaint)

                textPaint.textSize = outerR * 0.105f
                canvas.drawText(fav.name.take(8), lx, ly + 10f, textPaint)
            }

            canvas.drawCircle(cx, cy, innerR, centerPaint)
            canvas.drawCircle(cx, cy, innerR, strokePaint)
            textPaint.textSize = outerR * 0.13f
            canvas.drawText("✕", cx, cy + textPaint.textSize * 0.35f, textPaint)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            val cx = width / 2f
            val cy = height / 2f
            val outerR = minOf(cx, cy) * 0.94f
            val innerR = outerR * 0.30f
            val idx = RadialWheelMath.sliceIndexFor(event.x - cx, event.y - cy, innerR, outerR, favorites.size)
            return when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    hoveredIndex = idx
                    invalidate()
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (idx != null && idx in favorites.indices) {
                        onSelected(favorites[idx])
                    } else {
                        onCancel()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    onCancel()
                    true
                }
                else -> super.onTouchEvent(event)
            }
        }
    }
}
