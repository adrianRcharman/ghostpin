package com.ghostpin.app.overlay

import com.ghostpin.app.domain.math.GeoMath
import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.ports.GeocodingProvider

/**
 * Rate-limited reverse geocoder for the floating Telemetry HUD.
 * Reuses [GeocodingProvider] (NominatimClient's LRU cache & 1.1s throttle) and
 * skips requests until the spoofed pin has moved at least [minMoveMeters].
 */
class HudReverseGeocoder(
    private val geocodingProvider: GeocodingProvider,
    private val minMoveMeters: Double = DEFAULT_MIN_MOVE_METERS
) {
    private var lastQueriedPoint: GeoPoint? = null
    @Volatile
    var lastPlaceName: String = ""
        private set

    fun shouldQuery(point: GeoPoint): Boolean {
        val prev = lastQueriedPoint ?: return true
        return GeoMath.haversineDistanceMeters(prev, point) >= minMoveMeters
    }

    suspend fun resolveIfMoved(
        point: GeoPoint,
        customBaseUrl: String = "",
        usePhoton: Boolean = false
    ): String {
        if (!shouldQuery(point)) return lastPlaceName
        lastQueriedPoint = point
        val res = geocodingProvider.reverseGeocode(
            lat = point.lat,
            lng = point.lng,
            customBaseUrl = customBaseUrl,
            usePhoton = usePhoton
        )
        res.onSuccess { place ->
            val label = place.shortName.ifBlank { place.displayName.substringBefore(",") }
            if (label.isNotBlank()) {
                lastPlaceName = label
            }
        }
        return lastPlaceName
    }

    fun reset() {
        lastQueriedPoint = null
        lastPlaceName = ""
    }

    companion object {
        const val DEFAULT_MIN_MOVE_METERS = 150.0
    }
}
