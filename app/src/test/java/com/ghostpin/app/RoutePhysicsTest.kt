package com.ghostpin.app

import com.ghostpin.app.domain.math.GeoMath
import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.LoopMode
import com.ghostpin.app.domain.route.RoutePhysics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutePhysicsTest {

    @Test
    fun sampleAtProgress_interpolatesStartMidEnd() {
        val a = GeoPoint(37.0, -122.0)
        val b = GeoMath.offsetPoint(a, 1000.0, 90.0)
        val physics = RoutePhysics(listOf(a, b))

        assertEquals(1000.0, physics.totalDistanceMeters, 2.0)
        val mid = physics.sampleAtProgress(0.5)
        assertEquals(500.0, GeoMath.haversineDistanceMeters(a, mid.point), 3.0)
    }

    @Test
    fun sharpTurn_slowsDownAndFlagsIntersection() {
        val p0 = GeoPoint(37.0, -122.0)
        val p1 = GeoMath.offsetPoint(p0, 100.0, 0.0)
        val p2 = GeoMath.offsetPoint(p1, 100.0, 90.0)
        val physics = RoutePhysics(listOf(p0, p1, p2))

        val nearCorner = physics.sampleAtProgress(0.5, turnSlowdownsEnabled = true)
        assertTrue("Expected slowdown multiplier < 1.0, got ${nearCorner.speedMultiplier}", nearCorner.speedMultiplier < 0.7)
        assertTrue("Expected sharp intersection flag", nearCorner.isSharpIntersection)
    }

    @Test
    fun advanceDistance_handlesStopLoopAndPingPong() {
        val stop = RoutePhysics.advanceDistance(95.0, 10.0, 100.0, LoopMode.STOP, reversed = false)
        assertTrue(stop.completed)
        assertEquals(100.0, stop.nextDistanceMeters, 1e-6)

        val loop = RoutePhysics.advanceDistance(95.0, 10.0, 100.0, LoopMode.LOOP, reversed = false)
        assertFalse(loop.completed)
        assertEquals(5.0, loop.nextDistanceMeters, 1e-6)

        val ping = RoutePhysics.advanceDistance(95.0, 10.0, 100.0, LoopMode.PING_PONG, reversed = false)
        assertFalse(ping.completed)
        assertTrue(ping.nextReversed)
        assertEquals(95.0, ping.nextDistanceMeters, 1e-6)
    }
}
