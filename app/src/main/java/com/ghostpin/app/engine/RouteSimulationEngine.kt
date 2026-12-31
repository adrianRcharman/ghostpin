package com.ghostpin.app.engine

import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.LoopMode
import com.ghostpin.app.domain.model.RoutePoint
import com.ghostpin.app.domain.route.RoutePhysics
import com.ghostpin.app.domain.route.RouteSample

class RouteSimulationEngine {
    private var physics: RoutePhysics? = null
    private var distanceMeters: Double = 0.0
    private var reversed: Boolean = false
    private var loopMode: LoopMode = LoopMode.STOP
    private var pausedAtIntersectionRemainingMs: Long = 0L
    private var lastPausedVertexIndex: Int = -1
    private var originalTimingReplay: Boolean = false

    var isRunning: Boolean = false
        private set
    var isPaused: Boolean = false
        private set
    var activeRouteName: String = ""
        private set

    val totalDistanceMeters: Double
        get() = physics?.totalDistanceMeters ?: 0.0

    val progressFraction: Double
        get() {
            val total = totalDistanceMeters
            return if (total > 0.0) (distanceMeters / total).coerceIn(0.0, 1.0) else 0.0
        }

    val remainingMeters: Double
        get() = if (reversed) {
            distanceMeters.coerceAtLeast(0.0)
        } else {
            (totalDistanceMeters - distanceMeters).coerceAtLeast(0.0)
        }

    val isPausedAtIntersection: Boolean
        get() = pausedAtIntersectionRemainingMs > 0L

    val isReversed: Boolean
        get() = reversed

    fun loadAndStartRoutePoints(
        name: String,
        points: List<RoutePoint>,
        mode: LoopMode,
        originalTimingReplay: Boolean = false
    ): Boolean {
        val p = RoutePhysics(points)
        if (!p.isValid) return false
        physics = p
        activeRouteName = name
        loopMode = mode
        this.originalTimingReplay = originalTimingReplay && p.hasTimestamps
        distanceMeters = 0.0
        reversed = false
        pausedAtIntersectionRemainingMs = 0L
        lastPausedVertexIndex = -1
        isRunning = true
        isPaused = false
        return true
    }

    fun loadAndStart(
        name: String,
        points: List<GeoPoint>,
        mode: LoopMode
    ): Boolean = loadAndStartRoutePoints(
        name = name,
        points = points.map { RoutePoint(it.lat, it.lng, it.alt) },
        mode = mode,
        originalTimingReplay = false
    )

    fun setLoopMode(mode: LoopMode) {
        loopMode = mode
    }

    fun pause() {
        if (isRunning) isPaused = true
    }

    fun resume() {
        if (isRunning) isPaused = false
    }

    fun stop() {
        isRunning = false
        isPaused = false
        pausedAtIntersectionRemainingMs = 0L
        lastPausedVertexIndex = -1
        physics = null
        distanceMeters = 0.0
        reversed = false
        activeRouteName = ""
    }

    fun scrubTo(fraction: Double): RouteSample? {
        val p = physics ?: return null
        val f = fraction.coerceIn(0.0, 1.0)
        distanceMeters = f * p.totalDistanceMeters
        pausedAtIntersectionRemainingMs = 0L
        lastPausedVertexIndex = -1
        return p.sampleAtProgress(f, turnSlowdownsEnabled = true, reversed = reversed)
    }

    data class TickResult(
        val sample: RouteSample,
        val speedMps: Float,
        val completed: Boolean
    )

    fun tick(
        deltaTimeMs: Long,
        baseSpeedMps: Double,
        turnSlowdownsEnabled: Boolean,
        stopPausesEnabled: Boolean,
        intersectionPauseSeconds: Double,
        elevationModulationEnabled: Boolean = false
    ): TickResult? {
        val p = physics ?: return null
        if (!isRunning) return null

        val currentSample = p.sampleAtProgress(
            fraction = progressFraction,
            turnSlowdownsEnabled = turnSlowdownsEnabled,
            reversed = reversed,
            elevationModulationEnabled = elevationModulationEnabled
        )

        if (isPaused) {
            return TickResult(currentSample, 0f, completed = false)
        }

        // Countdown active intersection / waypoint dwell pause
        if (pausedAtIntersectionRemainingMs > 0L) {
            pausedAtIntersectionRemainingMs = (pausedAtIntersectionRemainingMs - deltaTimeMs).coerceAtLeast(0L)
            return TickResult(currentSample, 0f, completed = false)
        }

        val segmentSpeedMps = when {
            originalTimingReplay -> p.originalTimingSpeedMps(currentSample.segmentIndex) ?: baseSpeedMps
            currentSample.segmentSpeedOverrideMps != null -> currentSample.segmentSpeedOverrideMps
            else -> baseSpeedMps
        }
        val effectiveSpeed = (segmentSpeedMps * currentSample.speedMultiplier).coerceAtLeast(0.0)
        val stepMeters = effectiveSpeed * (deltaTimeMs / 1000.0)

        val step = RoutePhysics.advanceDistance(
            currentDistanceMeters = distanceMeters,
            deltaMeters = stepMeters,
            totalDistanceMeters = p.totalDistanceMeters,
            loopMode = loopMode,
            reversed = reversed
        )

        // Check if this tick crosses any sharp intersection or waypoint with pauseSeconds > 0
        if (!step.wrapped && (stopPausesEnabled || p.routePoints.any { it.pauseSeconds > 0.0 })) {
            val stop = p.findFirstCrossedStop(
                prevDist = distanceMeters,
                nextDist = step.nextDistanceMeters,
                reversed = reversed,
                stopPausesEnabled = stopPausesEnabled,
                intersectionPauseSeconds = intersectionPauseSeconds,
                lastPausedVertexIndex = lastPausedVertexIndex
            )
            if (stop != null) {
                distanceMeters = stop.distanceMeters
                lastPausedVertexIndex = stop.vertexIndex
                pausedAtIntersectionRemainingMs = (stop.pauseSeconds * 1000.0).toLong().coerceAtLeast(500L)
                val clampedSample = p.sampleAtProgress(
                    fraction = progressFraction,
                    turnSlowdownsEnabled = turnSlowdownsEnabled,
                    reversed = reversed,
                    elevationModulationEnabled = elevationModulationEnabled
                )
                return TickResult(clampedSample, 0f, completed = false)
            }
        }

        distanceMeters = step.nextDistanceMeters
        if (step.wrapped || step.nextReversed != reversed) {
            lastPausedVertexIndex = -1
        }
        reversed = step.nextReversed

        val nextSample = p.sampleAtProgress(
            fraction = progressFraction,
            turnSlowdownsEnabled = turnSlowdownsEnabled,
            reversed = reversed,
            elevationModulationEnabled = elevationModulationEnabled
        )
        if (step.completed) {
            isRunning = false
            isPaused = false
        }
        return TickResult(
            sample = nextSample,
            speedMps = if (step.completed) 0f else effectiveSpeed.toFloat(),
            completed = step.completed
        )
    }

    fun getCurrentRoutePoints(): List<GeoPoint> = physics?.points.orEmpty()
    fun getCurrentDetailedRoutePoints(): List<RoutePoint> = physics?.routePoints.orEmpty()
}
