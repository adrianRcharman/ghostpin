package com.ghostpin.app.engine

import com.ghostpin.app.data.prefs.AppSettings
import com.ghostpin.app.domain.math.GeoMath
import com.ghostpin.app.domain.model.GeoPoint
import kotlin.random.Random

data class MotionFrame(
    val point: GeoPoint,
    val speedMps: Float,
    val bearingDegrees: Float,
    val completed: Boolean = false
)

/**
 * Pluggable motion strategy returning the next target position per simulation tick.
 */
interface MotionSource {
    val modeName: String
    fun nextFrame(
        currentPin: GeoPoint,
        currentBearingDeg: Float,
        deltaTimeMs: Long,
        activeSpeedKmh: Double,
        settings: AppSettings
    ): MotionFrame
}

class StaticPinMotionSource : MotionSource {
    override val modeName = "STATIC"
    override fun nextFrame(
        currentPin: GeoPoint,
        currentBearingDeg: Float,
        deltaTimeMs: Long,
        activeSpeedKmh: Double,
        settings: AppSettings
    ): MotionFrame = MotionFrame(
        point = currentPin,
        speedMps = 0f,
        bearingDegrees = currentBearingDeg
    )
}

class JoystickMotionSource(
    private val compassAzimuthProvider: () -> Double = { 0.0 }
) : MotionSource {
    override val modeName = "JOYSTICK"
    override fun nextFrame(
        currentPin: GeoPoint,
        currentBearingDeg: Float,
        deltaTimeMs: Long,
        activeSpeedKmh: Double,
        settings: AppSettings
    ): MotionFrame {
        val joy = JoystickVectorSource.vector.value
        if (!joy.isMoving) {
            return MotionFrame(currentPin, 0f, currentBearingDeg)
        }
        val headingOffset = if (settings.compassModeEnabled) compassAzimuthProvider() else 0.0
        val worldBearing = GeoMath.normalizeAngle(joy.screenAngleDegrees + headingOffset)
        val sprintMult = if (joy.isSprinting) 2.0 else 1.0
        val speedMps = (activeSpeedKmh / 3.6) * joy.magnitude * sprintMult
        val stepMeters = speedMps * (deltaTimeMs / 1000.0)
        val next = GeoMath.offsetPoint(currentPin, stepMeters, worldBearing)
        return MotionFrame(
            point = next,
            speedMps = speedMps.toFloat(),
            bearingDegrees = worldBearing.toFloat()
        )
    }
}

class RouteMotionSource(private val routeEngine: RouteSimulationEngine) : MotionSource {
    override val modeName = "ROUTE"
    override fun nextFrame(
        currentPin: GeoPoint,
        currentBearingDeg: Float,
        deltaTimeMs: Long,
        activeSpeedKmh: Double,
        settings: AppSettings
    ): MotionFrame {
        val res = routeEngine.tick(
            deltaTimeMs = deltaTimeMs,
            baseSpeedMps = activeSpeedKmh / 3.6,
            turnSlowdownsEnabled = settings.turnSlowdownsEnabled,
            stopPausesEnabled = settings.stopPausesEnabled,
            intersectionPauseSeconds = settings.intersectionPauseSeconds,
            elevationModulationEnabled = settings.elevationSpeedModulation
        ) ?: return MotionFrame(currentPin, 0f, currentBearingDeg)
        return MotionFrame(
            point = res.sample.point,
            speedMps = res.speedMps,
            bearingDegrees = res.sample.bearingDegrees.toFloat(),
            completed = res.completed
        )
    }
}

/**
 * Smooth organic random-walk patrol inside a geofence circle.
 * Curves gradually back toward the center whenever approaching the boundary
 * so motion never looks jagged or exits the configured radius.
 */
class GeofencePatrolMotionSource(
    val center: GeoPoint,
    val radiusMeters: Double,
    private val random: Random = Random.Default
) : MotionSource {
    override val modeName = "PATROL"
    private var headingDeg: Double = random.nextDouble() * 360.0
    private var turnRateDegPerSec: Double = 0.0

    override fun nextFrame(
        currentPin: GeoPoint,
        currentBearingDeg: Float,
        deltaTimeMs: Long,
        activeSpeedKmh: Double,
        settings: AppSettings
    ): MotionFrame {
        val dtSec = (deltaTimeMs / 1000.0).coerceIn(0.05, 5.0)
        val safeRadius = radiusMeters.coerceAtLeast(25.0)
        val distFromCenter = GeoMath.haversineDistanceMeters(center, currentPin)

        // Wander turn rate smoothly
        turnRateDegPerSec = (turnRateDegPerSec * 0.8 + (random.nextDouble() * 2.0 - 1.0) * 18.0)
            .coerceIn(-35.0, 35.0)
        headingDeg = GeoMath.normalizeAngle(headingDeg + turnRateDegPerSec * dtSec)

        // Soft steering pull back toward center when beyond 70% of radius
        if (distFromCenter > safeRadius * 0.70) {
            val bearingToCenter = GeoMath.bearingBetween(currentPin, center)
            val diff = GeoMath.normalizeLongitude(bearingToCenter - headingDeg)
            val urgency = ((distFromCenter - safeRadius * 0.70) / (safeRadius * 0.30)).coerceIn(0.0, 1.0)
            val maxTurn = (45.0 + urgency * 120.0) * dtSec
            headingDeg = GeoMath.normalizeAngle(headingDeg + diff.coerceIn(-maxTurn, maxTurn))
        }

        val speedMps = (activeSpeedKmh / 3.6).coerceAtLeast(0.3)
        val stepMeters = speedMps * dtSec
        var next = GeoMath.offsetPoint(currentPin, stepMeters, headingDeg)
        val nextDist = GeoMath.haversineDistanceMeters(center, next)
        if (nextDist > safeRadius) {
            val radialBearing = GeoMath.bearingBetween(center, next)
            next = GeoMath.offsetPoint(center, safeRadius * 0.98, radialBearing)
            headingDeg = GeoMath.normalizeAngle(radialBearing + 180.0)
        }

        return MotionFrame(
            point = next,
            speedMps = speedMps.toFloat(),
            bearingDegrees = headingDeg.toFloat()
        )
    }
}
