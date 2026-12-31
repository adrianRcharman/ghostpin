package com.ghostpin.app.domain.route

import com.ghostpin.app.domain.math.GeoMath
import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.LoopMode
import kotlin.math.abs

data class RouteSample(
    val point: GeoPoint,
    val bearingDegrees: Double,
    val segmentIndex: Int,
    val progressFraction: Double,
    val speedMultiplier: Double,
    val isSharpIntersection: Boolean
)

/**
 * Pure Kotlin polyline geometry & motion physics calculator supporting:
 * - Cumulative arc-length parameterization
 * - 0..1 timeline scrubbing
 * - Turn slowdown factor based on vertex deflection angle
 * - Sharp intersection stop detection
 * - Stop / Loop / Ping-Pong progression
 */
class RoutePhysics(val points: List<GeoPoint>) {

    val cumulativeDistances: DoubleArray
    val totalDistanceMeters: Double
    val segmentBearings: DoubleArray
    val vertexTurnAngles: DoubleArray

    init {
        val n = points.size
        cumulativeDistances = DoubleArray(n)
        segmentBearings = if (n >= 2) DoubleArray(n - 1) else DoubleArray(0)
        vertexTurnAngles = DoubleArray(n)

        var total = 0.0
        for (i in 1 until n) {
            total += GeoMath.haversineDistanceMeters(points[i - 1], points[i])
            cumulativeDistances[i] = total
            segmentBearings[i - 1] = GeoMath.bearingBetween(points[i - 1], points[i])
        }
        totalDistanceMeters = total

        for (i in 1 until n - 1) {
            vertexTurnAngles[i] = GeoMath.turnAngleDegrees(points[i - 1], points[i], points[i + 1])
        }
    }

    val isValid: Boolean
        get() = points.size >= 2 && totalDistanceMeters > 0.0

    fun sampleAtProgress(
        fraction: Double,
        turnSlowdownsEnabled: Boolean = true,
        reversed: Boolean = false
    ): RouteSample {
        if (points.isEmpty()) {
            return RouteSample(GeoPoint(0.0, 0.0), 0.0, 0, 0.0, 1.0, false)
        }
        if (!isValid) {
            return RouteSample(points.first(), 0.0, 0, 0.0, 1.0, false)
        }

        val f = fraction.coerceIn(0.0, 1.0)
        val targetDist = f * totalDistanceMeters

        // Binary search for segment containing targetDist
        var segIdx = 0
        for (i in 0 until points.size - 1) {
            if (targetDist <= cumulativeDistances[i + 1] || i == points.size - 2) {
                segIdx = i
                break
            }
        }

        val segStart = cumulativeDistances[segIdx]
        val segEnd = cumulativeDistances[segIdx + 1]
        val segLen = (segEnd - segStart).coerceAtLeast(1e-6)
        val localFrac = ((targetDist - segStart) / segLen).coerceIn(0.0, 1.0)

        val point = GeoMath.interpolate(points[segIdx], points[segIdx + 1], localFrac)
        val baseBearing = segmentBearings[segIdx]
        val bearing = if (reversed) GeoMath.normalizeAngle(baseBearing + 180.0) else baseBearing

        val distFromStartVertex = targetDist - segStart
        val distToEndVertex = segEnd - targetDist

        // Find nearest interior vertex angle within 20m window
        var maxNearbyTurn = 0.0
        if (segIdx > 0 && distFromStartVertex < 20.0) {
            val weight = 1.0 - (distFromStartVertex / 20.0)
            maxNearbyTurn = maxOf(maxNearbyTurn, vertexTurnAngles[segIdx] * weight)
        }
        if (segIdx + 1 < points.size - 1 && distToEndVertex < 20.0) {
            val weight = 1.0 - (distToEndVertex / 20.0)
            maxNearbyTurn = maxOf(maxNearbyTurn, vertexTurnAngles[segIdx + 1] * weight)
        }

        val speedMultiplier = if (turnSlowdownsEnabled) {
            computeTurnSpeedMultiplier(maxNearbyTurn)
        } else {
            1.0
        }

        val nextVertex = if (reversed) segIdx else segIdx + 1
        val isSharpIntersection = nextVertex in 1 until points.size - 1 &&
            vertexTurnAngles[nextVertex] >= 70.0 &&
            abs((cumulativeDistances[nextVertex] - targetDist)) <= 8.0

        return RouteSample(
            point = point,
            bearingDegrees = bearing,
            segmentIndex = segIdx,
            progressFraction = f,
            speedMultiplier = speedMultiplier,
            isSharpIntersection = isSharpIntersection
        )
    }

    companion object {
        fun computeTurnSpeedMultiplier(turnAngleDegrees: Double): Double = when {
            turnAngleDegrees < 25.0 -> 1.0
            turnAngleDegrees < 55.0 -> 0.78
            turnAngleDegrees < 90.0 -> 0.55
            else -> 0.35
        }

        data class StepResult(
            val nextDistanceMeters: Double,
            val nextReversed: Boolean,
            val completed: Boolean
        )

        fun advanceDistance(
            currentDistanceMeters: Double,
            deltaMeters: Double,
            totalDistanceMeters: Double,
            loopMode: LoopMode,
            reversed: Boolean
        ): StepResult {
            if (totalDistanceMeters <= 0.0) return StepResult(0.0, false, true)
            val signedDelta = if (reversed) -deltaMeters else deltaMeters
            val raw = currentDistanceMeters + signedDelta

            return when (loopMode) {
                LoopMode.STOP -> {
                    if (raw >= totalDistanceMeters) {
                        StepResult(totalDistanceMeters, false, true)
                    } else if (raw <= 0.0) {
                        StepResult(0.0, false, true)
                    } else {
                        StepResult(raw, reversed, false)
                    }
                }
                LoopMode.LOOP -> {
                    val wrapped = ((raw % totalDistanceMeters) + totalDistanceMeters) % totalDistanceMeters
                    StepResult(wrapped, false, false)
                }
                LoopMode.PING_PONG -> {
                    when {
                        raw >= totalDistanceMeters -> {
                            val overshoot = raw - totalDistanceMeters
                            StepResult((totalDistanceMeters - overshoot).coerceIn(0.0, totalDistanceMeters), true, false)
                        }
                        raw <= 0.0 -> {
                            val overshoot = -raw
                            StepResult(overshoot.coerceIn(0.0, totalDistanceMeters), false, false)
                        }
                        else -> StepResult(raw, reversed, false)
                    }
                }
            }
        }
    }
}
