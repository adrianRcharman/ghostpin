package com.ghostpin.app

import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.LoopMode
import com.ghostpin.app.domain.model.RoutePoint
import com.ghostpin.app.domain.route.RoutePhysics
import com.ghostpin.app.engine.RouteSimulationEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutePhysicsAndEngineTest {

    @Test
    fun stopMode_zeroSpeedTickDoesNotAbort() {
        val step = RoutePhysics.advanceDistance(
            currentDistanceMeters = 0.0,
            deltaMeters = 0.0,
            totalDistanceMeters = 100.0,
            loopMode = LoopMode.STOP,
            reversed = false
        )
        assertFalse(step.completed)
        assertEquals(0.0, step.nextDistanceMeters, 1e-6)
    }

    @Test
    fun pingPong_foldsLargeOvershootCleanly() {
        val step = RoutePhysics.advanceDistance(
            currentDistanceMeters = 90.0,
            deltaMeters = 130.0,
            totalDistanceMeters = 100.0,
            loopMode = LoopMode.PING_PONG,
            reversed = false
        )
        assertTrue(step.nextDistanceMeters in 0.0..100.0)
        assertFalse(step.completed)
    }

    @Test
    fun highSpeedTick_catchesSharpIntersectionAndHonorsWaypointPause() {
        // L-shaped route: North 100m, then East 100m (90 deg turn)
        val pts = listOf(
            RoutePoint(37.0000, -122.0000),
            RoutePoint(37.0009, -122.0000, pauseSeconds = 3.0, name = "Corner Stop"),
            RoutePoint(37.0009, -121.9988)
        )
        val engine = RouteSimulationEngine()
        assertTrue(engine.loadAndStartRoutePoints("L-Turn", pts, LoopMode.LOOP))

        // At 120 km/h (33.3 m/s) with 4s delta (~133m), a fixed 8m window would miss the corner
        val tick1 = engine.tick(
            deltaTimeMs = 4000L,
            baseSpeedMps = 33.3,
            turnSlowdownsEnabled = false,
            stopPausesEnabled = true,
            intersectionPauseSeconds = 2.0
        )
        assertNotNull(tick1)
        assertTrue(engine.isPausedAtIntersection)
        assertEquals(0f, tick1!!.speedMps, 1e-5f)
    }

    @Test
    fun elevationGradeMultiplier_slowsUphillAndBoostsDownhill() {
        val uphill = RoutePhysics.computeElevationSpeedMultiplier(0.10)
        val flat = RoutePhysics.computeElevationSpeedMultiplier(0.0)
        val downhill = RoutePhysics.computeElevationSpeedMultiplier(-0.08)
        assertTrue(uphill < flat)
        assertTrue(downhill > flat)
    }

    @Test
    fun remainingMeters_countsDownOnPingPongReturnLeg() {
        val pts = listOf(GeoPoint(37.0000, -122.0000), GeoPoint(37.0010, -122.0000))
        val engine = RouteSimulationEngine()
        engine.loadAndStart("Straight", pts, LoopMode.PING_PONG)
        val total = engine.totalDistanceMeters

        // Move past end to flip reversed=true
        engine.tick(1000L, total + 10.0, false, false, 1.0)
        assertTrue(engine.isReversed)
        assertTrue(engine.remainingMeters < total)
    }
}
