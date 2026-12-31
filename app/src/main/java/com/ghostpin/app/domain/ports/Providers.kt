package com.ghostpin.app.domain.ports

import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.MapLayerType
import com.ghostpin.app.domain.model.ProviderDiagnosticsSnapshot
import com.ghostpin.app.domain.model.RoutePoint
import com.ghostpin.app.domain.model.RoutingProfile
import com.ghostpin.app.domain.model.SearchPlace
import com.ghostpin.app.domain.model.VpnMismatchState
import com.ghostpin.app.domain.realism.RealisticFix
import kotlinx.coroutines.flow.StateFlow

/**
 * Pluggable backend interfaces for dependency inversion and easy testing/swapping.
 */
interface LocationInjector {
    val isProviderActive: Boolean
    val diagnostics: StateFlow<ProviderDiagnosticsSnapshot>
    fun startProviders(): Result<Unit>
    fun pushLocation(fix: RealisticFix): Result<Unit>
    fun safeStopAndRestoreRealGps()
}

interface RoutingProvider {
    val providerName: String
    suspend fun snapRoute(
        waypoints: List<RoutePoint>,
        profile: RoutingProfile,
        customBaseUrl: String = ""
    ): Result<List<GeoPoint>>
}

interface GeocodingProvider {
    val providerName: String
    suspend fun search(
        query: String,
        limit: Int = 8,
        customBaseUrl: String = "",
        usePhoton: Boolean = false
    ): Result<List<SearchPlace>>

    suspend fun reverseGeocode(
        lat: Double,
        lng: Double,
        customBaseUrl: String = "",
        usePhoton: Boolean = false
    ): Result<SearchPlace>
}

interface ElevationProvider {
    val providerName: String
    suspend fun getElevationMeters(
        lat: Double,
        lng: Double,
        fallback: Double = 15.0,
        customBaseUrl: String = ""
    ): Double
}

interface IpGeoProvider {
    val providerName: String
    suspend fun checkMismatch(spoofLat: Double, spoofLng: Double): VpnMismatchState
}

interface MapStyleSourceProvider {
    fun styleJsonOrUriFor(layer: MapLayerType, customStyleUri: String = ""): String
    fun offlineFallbackJsonFor(layer: MapLayerType): String
}
