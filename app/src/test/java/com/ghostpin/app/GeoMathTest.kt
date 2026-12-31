package com.ghostpin.app

import com.ghostpin.app.domain.math.GeoMath
import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.RoutePoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

    @Test
    fun nearestSegmentInsertion_projectsOntoClosestSegment() {
        assertNull(GeoMath.nearestSegmentInsertion(GeoPoint(0.0, 0.0), emptyList()))
        assertNull(GeoMath.nearestSegmentInsertion(GeoPoint(0.0, 0.0), listOf(RoutePoint(0.0, 0.0))))

        val wps = listOf(
            RoutePoint(37.7700, -122.4200),
            RoutePoint(37.7700, -122.4100),
            RoutePoint(37.7800, -122.4100)
        )
        // Tap just north of midpoint of segment 0->1
        val proj1 = GeoMath.nearestSegmentInsertion(GeoPoint(37.7705, -122.4150), wps)
        assertNotNull(proj1)
        assertEquals(1, proj1!!.insertIndex)
        assertEquals(37.7700, proj1.projectedPoint.lat, 1e-4)
        assertEquals(-122.4150, proj1.projectedPoint.lng, 1e-4)

        // Tap just east of midpoint of segment 1->2
        val proj2 = GeoMath.nearestSegmentInsertion(GeoPoint(37.7750, -122.4095), wps)
        assertNotNull(proj2)
        assertEquals(2, proj2!!.insertIndex)
        assertEquals(37.7750, proj2.projectedPoint.lat, 1e-4)
        assertEquals(-122.4100, proj2.projectedPoint.lng, 1e-4)
    }
}
