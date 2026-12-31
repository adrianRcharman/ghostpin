package com.ghostpin.app.engine

import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.LoopMode
import com.ghostpin.app.domain.route.RoutePhysics
import com.ghostpin.app.domain.route.RouteSample

class RouteSimulationEngine {
    private var physics: RoutePhysics? = null
    private var distanceMeters: Double = 0.0
    private var reversed: Boolean = false
    private var loopMode: LoopMode = LoopMode.STOP
    private var pausedAtIntersectionRemainingMs: Long = 0L
    private var lastPausedVertexIndex: Int = -1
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
        get() = (totalDistanceMeters - distanceMeters).coerceAtLeast(0.0)

    val isPausedAtIntersection: Boolean
        get() = pausedAtIntersectionRemainingMs > 0L

    fun loadAndStart(
        name: String,
        points: List<GeoPoint>,
        mode: LoopMode
    ): Boolean {
        val p = RoutePhysics(points)
        if (!p.isValid) return false
        physics = p
        activeRouteName = name
        loopMode = mode
        distanceMeters = 0.0
        reversed = false
        pausedAtIntersectionRemainingMs = 0L
        lastPausedVertexIndex = -1
        isRunning = true
        isPaused = false
        return true
    }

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
        intersectionPauseSeconds: Double
    ): TickResult? {
        val p = physics ?: return null
        if (!isRunning) return null

        val currentFrac = progressFraction
        val currentSample = p.sampleAtProgress(currentFrac, turnSlowdownsEnabled, reversed)

        if (isPaused) {
            return TickResult(currentSample, 0f, completed = false)
        }

        // Intersection pause countdown
        if (pausedAtIntersectionRemainingMs > 0L) {
            pausedAtIntersectionRemainingMs = (pausedAtIntersectionRemainingMs - deltaTimeMs).coerceAtLeast(0L)
            return TickResult(currentSample, 0f, completed = false)
        }

        // Detect sharp intersection for realistic stop pause
        if (stopPausesEnabled &&
            currentSample.isSharpIntersection &&
            currentSample.segmentIndex != lastPausedVertexIndex
        ) {
            lastPausedVertexIndex = currentSample.segmentIndex
            pausedAtIntersectionRemainingMs = (intersectionPauseSeconds * 1000.0).toLong().coerceAtLeast(500L)
            return TickResult(currentSample, 0f, completed = false)
        }

        val effectiveSpeed = baseSpeedMps * currentSample.speedMultiplier
        val stepMeters = effectiveSpeed * (deltaTimeMs / 1000.0)
        val step = RoutePhysics.advanceDistance(
            currentDistanceMeters = distanceMeters,
            deltaMeters = stepMeters,
            totalDistanceMeters = p.totalDistanceMeters,
            loopMode = loopMode,
            reversed = reversed
        )
        distanceMeters = step.nextDistanceMeters
        if (step.nextReversed != reversed) {
            lastPausedVertexIndex = -1
        }
        reversed = step.nextReversed

        val nextSample = p.sampleAtProgress(progressFraction, turnSlowdownsEnabled, reversed)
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
}
