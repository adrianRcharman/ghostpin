package com.ghostpin.app

import com.ghostpin.app.domain.math.MapsLinkParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MapsLinkParserTest {

    @Test
    fun parse_geoUri_withLabel() {
        val res = MapsLinkParser.parse("geo:35.6762,139.6503?q=35.6762,139.6503(Tokyo)")
        assertNotNull(res)
        assertEquals(35.6762, res!!.point.lat, 1e-5)
        assertEquals(139.6503, res.point.lng, 1e-5)
        assertEquals("Tokyo", res.label)
    }

    @Test
    fun parse_googleMapsExact3d4d_prefersPinOverViewport() {
        val url = "https://www.google.com/maps/place/Eiffel+Tower/@48.8584,2.2900,15z/data=!3d48.858370!4d2.294481"
        val res = MapsLinkParser.parse(url)
        assertNotNull(res)
        assertEquals(48.858370, res!!.point.lat, 1e-6)
        assertEquals(2.294481, res.point.lng, 1e-6)
        assertEquals("Eiffel Tower", res.label)
    }

    @Test
    fun parse_googleMapsViewportAt() {
        val url = "https://www.google.com/maps/@37.774929,-122.419416,14z"
        val res = MapsLinkParser.parse(url)
        assertNotNull(res)
        assertEquals(37.774929, res!!.point.lat, 1e-6)
        assertEquals(-122.419416, res.point.lng, 1e-6)
    }

    @Test
    fun parse_appleMapsLlQuery() {
        val url = "https://maps.apple.com/?ll=40.7580,-73.9855&q=Times+Square"
        val res = MapsLinkParser.parse(url)
        assertNotNull(res)
        assertEquals(40.7580, res!!.point.lat, 1e-5)
        assertEquals(-73.9855, res.point.lng, 1e-5)
    }

    @Test
    fun parse_openStreetMapHash() {
        val url = "https://www.openstreetmap.org/#map=16/51.5074/-0.1278"
        val res = MapsLinkParser.parse(url)
        assertNotNull(res)
        assertEquals(51.5074, res!!.point.lat, 1e-5)
        assertEquals(-0.1278, res.point.lng, 1e-5)
    }

    @Test
    fun isShortenedMapsUrl_detectsGoogleShortLinks() {
        assertTrue(MapsLinkParser.isShortenedMapsUrl("Check this place https://maps.app.goo.gl/AbCdEf12345"))
    }
}
