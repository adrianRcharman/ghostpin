package com.ghostpin.app.engine

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.atan2
import kotlin.math.hypot

data class JoystickVector(
    /** Normalized joystick magnitude [0, 1]. */
    val magnitude: Float = 0f,
    /** World-space bearing in degrees [0, 360) where 0 = North, 90 = East. */
    val screenAngleDegrees: Float = 0f,
    /** Whether sprint boost (2x) is currently held. */
    val isSprinting: Boolean = false,
    /** Whether auto-walk direction lock is active. */
    val isAutoWalkLocked: Boolean = false
) {
    val isMoving: Boolean get() = magnitude > 0.05f
}

/** Shared thread-safe input bus fed by Floating Joystick, D-Pad, Web Remote, or ADB vector commands. */
object JoystickVectorSource {
    private val _vector = MutableStateFlow(JoystickVector())
    val vector: StateFlow<JoystickVector> = _vector.asStateFlow()

    fun updateFromPad(
        dx: Float,
        dy: Float,
        sprinting: Boolean = _vector.value.isSprinting,
        autoLocked: Boolean = _vector.value.isAutoWalkLocked
    ) {
        val mag = hypot(dx, dy).coerceIn(0f, 1f)
        val angleDeg = ((Math.toDegrees(atan2(dx.toDouble(), dy.toDouble())) + 360.0) % 360.0).toFloat()
        _vector.value = JoystickVector(
            magnitude = if (mag < 0.06f) 0f else mag,
            screenAngleDegrees = angleDeg,
            isSprinting = sprinting,
            isAutoWalkLocked = autoLocked
        )
    }

    fun setSprinting(sprinting: Boolean) {
        _vector.value = _vector.value.copy(isSprinting = sprinting)
    }

    fun toggleAutoWalkLock(): Boolean {
        val current = _vector.value
        val next = !current.isAutoWalkLocked
        _vector.value = if (next) {
            if (current.magnitude < 0.06f) {
                current.copy(isAutoWalkLocked = true, magnitude = 1f, screenAngleDegrees = 0f)
            } else {
                current.copy(isAutoWalkLocked = true)
            }
        } else {
            // Unlocking auto-walk always stops movement immediately
            current.copy(isAutoWalkLocked = false, magnitude = 0f)
        }
        return next
    }

    fun setAutoWalkLocked(locked: Boolean) {
        _vector.value = if (locked) {
            _vector.value.copy(isAutoWalkLocked = true)
        } else {
            _vector.value.copy(isAutoWalkLocked = false, magnitude = 0f)
        }
    }

    fun reset() {
        _vector.value = JoystickVector()
    }
}
