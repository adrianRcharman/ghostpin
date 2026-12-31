package com.ghostpin.app.domain.route

import com.ghostpin.app.domain.math.GeoMath
import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.LoopMode
import com.ghostpin.app.domain.model.RoutePoint
import kotlin.math.abs

data class RouteSample(
    val point: GeoPoint,
    val bearingDegrees: Double,
    val segmentIndex: Int,
    val progressFraction: Double,
    val speedMultiplier: Double,
    val isSharpIntersection: Boolean,
    val elevationGrade: Double = 0.0,
    val segmentSpeedOverrideMps: Double? = null
)

data class CrossedStop(
    val vertexIndex: Int,
    val distanceMeters: Double,
    val pauseSeconds: Double,
    val isSharpIntersection: Boolean
)

/**
 * Pure Kotlin polyline geometry & motion physics calculator supporting:
 * - Cumulative arc-length parameterization
 * - 0..1 timeline scrubbing
 * - Turn slowdown factor based on vertex deflection angle
 * - Interval-crossing sharp intersection & per-waypoint pauseSeconds detection
 * - Elevation grade speed modulation & per-waypoint speed overrides
 * - Bug-free Stop / Loop / Ping-Pong progression (including overshoot triangle-wave folding)
 */
class RoutePhysics(val routePoints: List<RoutePoint>) {

    @Suppress("UnusedPrivateProperty")
    constructor(points: List<GeoPoint>, marker: Boolean = true) : this(
        points.map { RoutePoint(lat = it.lat, lng = it.lng, alt = it.alt) }
    )

    val points: List<GeoPoint> = routePoints.map { it.toGeoPoint() }
    val cumulativeDistances: DoubleArray
    val totalDistanceMeters: Double
    val segmentBearings: DoubleArray
    val segmentGrades: DoubleArray
    val vertexTurnAngles: DoubleArray
    val hasElevationProfile: Boolean
    val hasTimestamps: Boolean

    init {
        val n = routePoints.size
        cumulativeDistances = DoubleArray(n)
        segmentBearings = if (n >= 2) DoubleArray(n - 1) else DoubleArray(0)
        segmentGrades = if (n >= 2) DoubleArray(n - 1) else DoubleArray(0)
        vertexTurnAngles = DoubleArray(n)

        var total = 0.0
        var nonZeroAlt = false
        var timestampsValid = n >= 2
        for (i in 0 until n) {
            if (abs(routePoints[i].alt) > 0.01) nonZeroAlt = true
            if (i > 0) {
                val tPrev = routePoints[i - 1].timestampEpochMs
                val tCurr = routePoints[i].timestampEpochMs
                if (tPrev == null || tCurr == null || tCurr <= tPrev) timestampsValid = false
            }
        }
        hasElevationProfile = nonZeroAlt
        hasTimestamps = timestampsValid

        for (i in 1 until n) {
            val segDist = GeoMath.haversineDistanceMeters(points[i - 1], points[i])
            total += segDist
            cumulativeDistances[i] = total
            segmentBearings[i - 1] = GeoMath.bearingBetween(points[i - 1], points[i])
            segmentGrades[i - 1] = if (segDist > 0.5) {
                (routePoints[i].alt - routePoints[i - 1].alt) / segDist
            } else 0.0
        }
        totalDistanceMeters = total

        for (i in 1 until n - 1) {
            vertexTurnAngles[i] = GeoMath.turnAngleDegrees(points[i - 1], points[i], points[i + 1])
        }
    }

    val isValid: Boolean
        get() = routePoints.size >= 2 && totalDistanceMeters > 0.0

    fun sampleAtProgress(
        fraction: Double,
        turnSlowdownsEnabled: Boolean = true,
        reversed: Boolean = false,
        elevationModulationEnabled: Boolean = false
    ): RouteSample {
        if (points.isEmpty()) {
            return RouteSample(GeoPoint(0.0, 0.0), 0.0, 0, 0.0, 1.0, false)
        }
        if (!isValid) {
            return RouteSample(points.first(), 0.0, 0, 0.0, 1.0, false)
        }

        val f = fraction.coerceIn(0.0, 1.0)
        val targetDist = f * totalDistanceMeters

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

        var maxNearbyTurn = 0.0
        if (segIdx > 0 && distFromStartVertex < 20.0) {
            val weight = 1.0 - (distFromStartVertex / 20.0)
            maxNearbyTurn = maxOf(maxNearbyTurn, vertexTurnAngles[segIdx] * weight)
        }
        if (segIdx + 1 < points.size - 1 && distToEndVertex < 20.0) {
            val weight = 1.0 - (distToEndVertex / 20.0)
            maxNearbyTurn = maxOf(maxNearbyTurn, vertexTurnAngles[segIdx + 1] * weight)
        }

        val turnMult = if (turnSlowdownsEnabled) computeTurnSpeedMultiplier(maxNearbyTurn) else 1.0
        val rawGrade = segmentGrades[segIdx]
        val directedGrade = if (reversed) -rawGrade else rawGrade
        val elevMult = if (elevationModulationEnabled && hasElevationProfile) {
            computeElevationSpeedMultiplier(directedGrade)
        } else 1.0

        val nextVertex = if (reversed) segIdx else segIdx + 1
        val isSharpIntersection = nextVertex in 1 until points.size - 1 &&
            vertexTurnAngles[nextVertex] >= 70.0 &&
            abs(cumulativeDistances[nextVertex] - targetDist) <= 8.0

        val speedOverrideMps = routePoints[segIdx].speedKmhOverride
            ?.takeIf { it.isFinite() && it > 0.0 }
            ?.let { it / 3.6 }

        return RouteSample(
            point = point,
            bearingDegrees = bearing,
            segmentIndex = segIdx,
            progressFraction = f,
            speedMultiplier = (turnMult * elevMult).coerceIn(0.25, 1.35),
            isSharpIntersection = isSharpIntersection,
            elevationGrade = directedGrade,
            segmentSpeedOverrideMps = speedOverrideMps
        )
    }

    /**
     * Finds the first interior vertex (or pause-configured waypoint) crossed between
     * [prevDist] and [nextDist] so high-speed driving ticks never skip over intersections.
     */
    fun findFirstCrossedStop(
        prevDist: Double,
        nextDist: Double,
        reversed: Boolean,
        stopPausesEnabled: Boolean,
        intersectionPauseSeconds: Double,
        lastPausedVertexIndex: Int
    ): CrossedStop? {
        if (!isValid) return null
        val range = if (!reversed) {
            1 until routePoints.size - 1
        } else {
            (routePoints.size - 2) downTo 1
        }
        for (v in range) {
            if (v == lastPausedVertexIndex) continue
            val d = cumulativeDistances[v]
            val crossed = if (!reversed) {
                d > prevDist && d <= nextDist
            } else {
                d < prevDist && d >= nextDist
            }
            if (!crossed) continue

            val customPause = routePoints[v].pauseSeconds
            if (customPause.isFinite() && customPause > 0.0) {
                return CrossedStop(
                    vertexIndex = v,
                    distanceMeters = d,
                    pauseSeconds = customPause,
                    isSharpIntersection = false
                )
            }
            if (stopPausesEnabled && vertexTurnAngles[v] >= 70.0) {
                return CrossedStop(
                    vertexIndex = v,
                    distanceMeters = d,
                    pauseSeconds = intersectionPauseSeconds.coerceAtLeast(0.5),
                    isSharpIntersection = true
                )
            }
        }
        return null
    }

    /** Computes natural segment speed (m/s) from GPX/TCX/KML timestamps when available. */
    fun originalTimingSpeedMps(segmentIndex: Int): Double? {
        if (!hasTimestamps || segmentIndex !in 0 until routePoints.size - 1) return null
        val t0 = routePoints[segmentIndex].timestampEpochMs ?: return null
        val t1 = routePoints[segmentIndex + 1].timestampEpochMs ?: return null
        val dtSec = (t1 - t0) / 1000.0
        if (dtSec <= 0.0) return null
        val segLen = cumulativeDistances[segmentIndex + 1] - cumulativeDistances[segmentIndex]
        return (segLen / dtSec).coerceIn(0.2, 80.0)
    }

    companion object {
        fun computeTurnSpeedMultiplier(turnAngleDegrees: Double): Double = when {
            turnAngleDegrees < 25.0 -> 1.0
            turnAngleDegrees < 55.0 -> 0.78
            turnAngleDegrees < 90.0 -> 0.55
            else -> 0.35
        }

        /** Slows uphill and slightly accelerates gentle downhill. */
        fun computeElevationSpeedMultiplier(grade: Double): Double {
            return when {
                grade > 0.01 -> (1.0 - (grade * 2.8)).coerceIn(0.55, 1.0)
                grade < -0.01 -> (1.0 + (abs(grade) * 1.1)).coerceIn(1.0, 1.15)
                else -> 1.0
            }
        }

        data class StepResult(
            val nextDistanceMeters: Double,
            val nextReversed: Boolean,
            val completed: Boolean,
            val wrapped: Boolean = false
        )

        fun advanceDistance(
            currentDistanceMeters: Double,
            deltaMeters: Double,
            totalDistanceMeters: Double,
            loopMode: LoopMode,
            reversed: Boolean
        ): StepResult {
            if (totalDistanceMeters <= 0.0) return StepResult(0.0, false, completed = true)
            val safeDelta = deltaMeters.coerceAtLeast(0.0)
            val signedDelta = if (reversed) -safeDelta else safeDelta
            val raw = currentDistanceMeters + signedDelta

            return when (loopMode) {
                LoopMode.STOP -> {
                    if (!reversed && raw >= totalDistanceMeters) {
                        StepResult(totalDistanceMeters, false, completed = true)
                    } else if (reversed && raw <= 0.0) {
                        StepResult(0.0, true, completed = true)
                    } else {
                        StepResult(raw.coerceIn(0.0, totalDistanceMeters), reversed, completed = false)
                    }
                }
                LoopMode.LOOP -> {
                    val wrapped = raw >= totalDistanceMeters || raw < 0.0
                    val nextDist = ((raw % totalDistanceMeters) + totalDistanceMeters) % totalDistanceMeters
                    StepResult(nextDist, nextReversed = false, completed = false, wrapped = wrapped)
                }
                LoopMode.PING_PONG -> {
                    val period = 2.0 * totalDistanceMeters
                    val phase = ((raw % period) + period) % period
                    val bounced = raw >= totalDistanceMeters || raw < 0.0
                    return if (phase <= totalDistanceMeters) {
                        StepResult(phase, nextReversed = false, completed = false, wrapped = bounced && reversed)
                    } else {
                        StepResult(period - phase, nextReversed = true, completed = false, wrapped = bounced && !reversed)
                    }
                }
            }
        }
    }
}
