package com.ghostpin.app

import com.ghostpin.app.domain.math.CoordinateParser
import com.ghostpin.app.domain.model.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CoordinateParserTest {

    @Test
    fun parse_decimalPair_succeeds() {
        val pt = CoordinateParser.parse("37.7749, -122.4194")
        assertNotNull(pt)
        assertEquals(37.7749, pt!!.lat, 1e-6)
        assertEquals(-122.4194, pt.lng, 1e-6)
    }

    @Test
    fun parse_decimalWithHemispheres_succeeds() {
        val pt = CoordinateParser.parse("33.8688° S, 151.2093° E")
        assertNotNull(pt)
        assertEquals(-33.8688, pt!!.lat, 1e-6)
        assertEquals(151.2093, pt.lng, 1e-6)
    }

    @Test
    fun parse_dmsFormat_succeeds() {
        val pt = CoordinateParser.parse("""37°46'29.6"N 122°25'09.8"W""")
        assertNotNull(pt)
        assertEquals(37.774889, pt!!.lat, 1e-4)
        assertEquals(-122.419389, pt.lng, 1e-4)
    }

    @Test
    fun parse_dmsRoundTrip_preservesCoords() {
        val original = GeoPoint(51.5074, -0.1278)
        val formatted = CoordinateParser.formatDms(original)
        val parsed = CoordinateParser.parse(formatted)
        assertNotNull(parsed)
        assertEquals(original.lat, parsed!!.lat, 1e-4)
        assertEquals(original.lng, parsed.lng, 1e-4)
    }

    @Test
    fun parse_outOfRange_returnsNull() {
        assertNull(CoordinateParser.parse("95.0, -122.4"))
        assertNull(CoordinateParser.parse("37.0, -190.0"))
        assertNull(CoordinateParser.parse("not a coordinate"))
    }
}
