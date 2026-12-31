package com.ghostpin.app

import com.ghostpin.app.domain.gpx.GpxCodec
import com.ghostpin.app.domain.model.RoutePoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GpxCodecTest {

    @Test
    fun exportAndParse_roundTripPreservesRoute() {
        val pts = listOf(
            RoutePoint(37.7749, -122.4194, 15.5, name = "Start"),
            RoutePoint(37.7790, -122.4140, 22.0),
            RoutePoint(37.7830, -122.4100, 18.2, name = "End")
        )
        val xml = GpxCodec.export("SF Morning Walk", pts)
        val parsed = GpxCodec.parse(xml).getOrThrow()

        assertEquals("SF Morning Walk", parsed.name)
        assertEquals(3, parsed.points.size)
        assertEquals(37.7749, parsed.points[0].lat, 1e-6)
        assertEquals(-122.4194, parsed.points[0].lng, 1e-6)
        assertEquals(15.5, parsed.points[0].alt, 0.05)
        assertEquals("Start", parsed.points[0].name)
    }

    @Test
    fun parse_routeAndWaypointFallback_succeeds() {
        val rteXml = """
            <gpx version="1.1">
              <rte><name>Bike Loop</name>
                <rtept lat="51.50" lon="-0.12"><ele>12</ele></rtept>
                <rtept lat="51.51" lon="-0.11"><ele>14</ele></rtept>
              </rte>
            </gpx>
        """.trimIndent()
        val res = GpxCodec.parse(rteXml).getOrThrow()
        assertEquals("Bike Loop", res.name)
        assertEquals(2, res.points.size)
    }

    @Test
    fun parse_emptyOrMalformed_failsGracefully() {
        assertTrue(GpxCodec.parse("").isFailure)
        assertTrue(GpxCodec.parse("<gpx></gpx>").isFailure)
    }
}
