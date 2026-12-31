package com.ghostpin.app

import com.ghostpin.app.domain.math.GeoMath
import com.ghostpin.app.domain.model.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class GeoMathTest {

    @Test
    fun haversine_nycToLondon_isApproximately5570km() {
        val nyc = GeoPoint(40.7128, -74.0060)
        val london = GeoPoint(51.5074, -0.1278)
        val distKm = GeoMath.haversineDistanceMeters(nyc, london) / 1000.0
        assertTrue("Expected ~5570km, got $distKm", distKm in 5550.0..5590.0)
    }

    @Test
    fun bearingAndOffset_roundTripAccurate() {
        val origin = GeoPoint(37.7749, -122.4194)
        val dest = GeoMath.offsetPoint(origin, 1000.0, 90.0)
        val measuredDist = GeoMath.haversineDistanceMeters(origin, dest)
        val measuredBearing = GeoMath.bearingBetween(origin, dest)
        assertEquals(1000.0, measuredDist, 2.0)
        assertEquals(90.0, measuredBearing, 0.5)
    }

    @Test
    fun randomPointInRadius_staysWithinBounds() {
        val center = GeoPoint(35.6762, 139.6503)
        val rng = Random(42)
        val radius = 500.0
        repeat(200) {
            val pt = GeoMath.randomPointInRadius(center, radius, rng)
            val d = GeoMath.haversineDistanceMeters(center, pt)
            assertTrue("Point exceeded radius: $d", d <= radius + 0.5)
        }
    }

    @Test
    fun createCirclePolygon_isClosedWithExpectedVertices() {
        val center = GeoPoint(48.8566, 2.3522)
        val ring = GeoMath.createCirclePolygon(center, 1000.0, vertices = 64)
        assertEquals(65, ring.size)
        assertEquals(ring.first().lat, ring.last().lat, 1e-9)
        assertEquals(ring.first().lng, ring.last().lng, 1e-9)
    }

    @Test
    fun turnAngleDegrees_straightAndRightAngleAndUTurn() {
        val p0 = GeoPoint(37.0, -122.0)
        val p1 = GeoMath.offsetPoint(p0, 200.0, 0.0) // North
        val straight = GeoMath.offsetPoint(p1, 200.0, 0.0)
        val rightTurn = GeoMath.offsetPoint(p1, 200.0, 90.0)
        val uTurn = GeoMath.offsetPoint(p1, 200.0, 180.0)

        assertEquals(0.0, GeoMath.turnAngleDegrees(p0, p1, straight), 1.0)
        assertEquals(90.0, GeoMath.turnAngleDegrees(p0, p1, rightTurn), 1.5)
        assertEquals(180.0, GeoMath.turnAngleDegrees(p0, p1, uTurn), 1.0)
    }
}
