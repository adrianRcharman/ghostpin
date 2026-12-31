package com.ghostpin.app

import com.ghostpin.app.data.db.FavoriteEntity
import com.ghostpin.app.domain.model.SpeedUnit
import com.ghostpin.app.domain.model.SpoofStatus
import com.ghostpin.app.domain.model.TelemetrySnapshot
import com.ghostpin.app.wear.WearProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class WearBridgeTest {

    @Test
    fun wearProtocol_encodesAndDecodesTelemetryWithTop4Favorites() {
        val favs = (1..6).map { i ->
            FavoriteEntity(id = i.toLong(), name = "Fav $i", lat = 37.0 + i * 0.01, lng = -122.0)
        }
        val snapshot = TelemetrySnapshot(
            status = SpoofStatus.ROUTE_PLAYING,
            pinName = "Park Loop",
            speedMps = 3.0f
        )
        val payload = WearProtocol.buildPayload(snapshot, SpeedUnit.MPH, favs, nowMs = 12345L)
        assertEquals(4, payload.favorites.size)

        val encoded = WearProtocol.encodePayload(payload)
        val decoded = WearProtocol.decodePayload(encoded)
        assertNotNull(decoded)
        assertEquals("ROUTE_PLAYING", decoded!!.status)
        assertEquals("Park Loop", decoded.pinName)
        assertEquals("mph", decoded.speedUnit)
        assertEquals(10.8, decoded.speedKmh, 0.1)
        assertEquals(4, decoded.favorites.size)
        assertEquals("Fav 1", decoded.favorites[0].name)

        val favCmd = WearProtocol.encodeFavoriteCommand(42L)
        assertEquals(42L, WearProtocol.decodeFavoriteCommand(favCmd))
        assertTrue(decoded.updatedAtMs == 12345L)
    }
}
