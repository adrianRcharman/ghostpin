package com.ghostpin.app

import com.ghostpin.app.domain.math.GeoMath
import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.realism.RealismConfig
import com.ghostpin.app.domain.realism.RealismEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class RealismEngineTest {

    @Test
    fun apply_respectsJitterAccuracyAndAltitudeBounds() {
        val engine = RealismEngine(Random(123))
        val origin = GeoPoint(37.7749, -122.4194)
        val cfg = RealismConfig(
            jitterEnabled = true,
            jitterMaxMeters = 2.0,
            autoAltitudeEnabled = true,
            terrainAltitudeMeters = 42.0,
            altitudeVarianceMeters = 1.5,
            accuracyFluctuationEnabled = true,
            accuracyMinMeters = 3.0f,
            accuracyMaxMeters = 12.0f
        )

        val points = mutableListOf<GeoPoint>()
        repeat(100) {
            val fix = engine.apply(origin, baseSpeedMps = 0f, baseBearingDegrees = 0f, config = cfg)
            val d = GeoMath.haversineDistanceMeters(origin, fix.point)
            assertTrue("Drift exceeded 2m: $d", d <= 2.15)
            assertTrue("Accuracy out of range: ${fix.accuracyMeters}", fix.accuracyMeters in 3.0f..12.0f)
            assertTrue("Altitude out of range: ${fix.point.alt}", fix.point.alt in 40.5..43.5)
            assertEquals(0.0f, fix.speedMps, 1e-6f)
            points.add(fix.point)
        }

        // Verify pin isn't artificially frozen
        val uniqueCount = points.map { "${it.lat}_${it.lng}" }.toSet().size
        assertTrue("Expected non-frozen jittered coordinates", uniqueCount > 20)
    }

    @Test
    fun apply_withJitterDisabled_keepsExactCoordinates() {
        val engine = RealismEngine(Random(1))
        val origin = GeoPoint(40.0, -74.0)
        val cfg = RealismConfig(jitterEnabled = false, altitudeVarianceMeters = 0.0, accuracyFluctuationEnabled = false, terrainAltitudeMeters = 10.0)
        val fix = engine.apply(origin, baseSpeedMps = 1.4f, baseBearingDegrees = 90f, config = cfg)
        assertEquals(origin.lat, fix.point.lat, 1e-9)
        assertEquals(origin.lng, fix.point.lng, 1e-9)
        assertEquals(10.0, fix.point.alt, 1e-6)
        assertTrue(fix.speedMps > 1.0f)
    }
}
