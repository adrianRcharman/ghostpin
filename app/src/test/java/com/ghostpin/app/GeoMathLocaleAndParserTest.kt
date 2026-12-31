package com.ghostpin.app

import com.ghostpin.app.domain.math.CoordinateParser
import com.ghostpin.app.domain.math.GeoMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class GeoMathLocaleAndParserTest {

    @Test
    fun normalizeLongitude_handlesLargeNegativeAndPositiveAngles() {
        assertEquals(120.0, GeoMath.normalizeLongitude(-600.0), 1e-6)
        assertEquals(-180.0, GeoMath.normalizeLongitude(180.0), 1e-6)
        assertEquals(-180.0, GeoMath.normalizeLongitude(-180.0), 1e-6)
        assertEquals(0.0, GeoMath.normalizeLongitude(720.0), 1e-6)
        assertEquals(120.0, GeoMath.clampLatLng(0.0, -600.0).lng, 1e-6)
    }

    @Test
    fun coordinateParser_supportsReversedDdmOrder() {
        val normal = CoordinateParser.parse("37°46.493'N 122°25.163'W")
        val reversed = CoordinateParser.parse("122°25.163'W 37°46.493'N")
        assertNotNull(normal)
        assertNotNull(reversed)
        assertEquals(normal!!.lat, reversed!!.lat, 1e-5)
        assertEquals(normal.lng, reversed.lng, 1e-5)
    }

    @Test
    fun formatting_usesPeriodDecimalUnderGermanLocale() {
        val prev = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            assertEquals("1.50 km", GeoMath.formatDistance(1500.0))
            assertTrue(!GeoMath.formatDistance(12500.0).contains(","))
            val dec = CoordinateParser.formatDecimal(com.ghostpin.app.domain.model.GeoPoint(37.7749, -122.4194), 4)
            assertEquals("37.7749, -122.4194", dec)
        } finally {
            Locale.setDefault(prev)
        }
    }
}
