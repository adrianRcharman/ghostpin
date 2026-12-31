package com.ghostpin.wear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class WearStateStoreTest {

    @Test
    fun decode_handlesValidJsonAndLimitsFavoritesToFour() {
        val json = """
            {
              "status": "ACTIVE",
              "pinName": "Tokyo",
              "speedKmh": 12.5,
              "speedUnit": "km/h",
              "isPaused": false,
              "updatedAtMs": 999,
              "favorites": [
                {"id": 1, "name": "A", "lat": 1.0, "lng": 2.0},
                {"id": 2, "name": "B", "lat": 3.0, "lng": 4.0},
                {"id": 3, "name": "C", "lat": 5.0, "lng": 6.0},
                {"id": 4, "name": "D", "lat": 7.0, "lng": 8.0},
                {"id": 5, "name": "E", "lat": 9.0, "lng": 10.0}
              ]
            }
        """.trimIndent()
        val parsed = WearStateStore.decode(json)
        assertNotNull(parsed)
        assertEquals("ACTIVE", parsed!!.status)
        assertEquals("Tokyo", parsed.pinName)
        assertEquals(12.5, parsed.speedKmh, 1e-4)
        assertEquals(4, parsed.favorites.size)
        assertEquals("D", parsed.favorites[3].name)
        assertNull(WearStateStore.decode("not-json"))
    }
}
