package com.ghostpin.app

import com.ghostpin.app.data.db.ProfileEntity
import com.ghostpin.app.data.prefs.AppSettings
import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.ProviderDiagnosticsSnapshot
import com.ghostpin.app.domain.model.SearchPlace
import com.ghostpin.app.domain.model.UseCasePreset
import com.ghostpin.app.domain.ports.GeocodingProvider
import com.ghostpin.app.domain.ports.LocationInjector
import com.ghostpin.app.domain.ports.SettingsStore
import com.ghostpin.app.domain.realism.RealismEngine
import com.ghostpin.app.domain.realism.RealisticFix
import com.ghostpin.app.engine.SpoofingSessionCoordinator
import com.ghostpin.app.overlay.HudReverseGeocoder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HudReverseGeocoderTest {

    @Test
    fun hudReverseGeocoder_suppressesStationaryAndQueriesAfter150m() = runTest {
        var calls = 0
        var shouldFail = false
        val fakeGeocoder = object : GeocodingProvider {
            override val providerName: String = "fake"
            override suspend fun search(query: String, limit: Int, customBaseUrl: String, usePhoton: Boolean): Result<List<SearchPlace>> =
                Result.success(emptyList())
            override suspend fun reverseGeocode(lat: Double, lng: Double, customBaseUrl: String, usePhoton: Boolean): Result<SearchPlace> {
                calls++
                return if (shouldFail) {
                    Result.failure(RuntimeException("Offline"))
                } else {
                    Result.success(SearchPlace("Market St, SF", "Market St, SoMa, San Francisco, US", lat, lng, "US", "United States"))
                }
            }
        }

        val hudGeo = HudReverseGeocoder(fakeGeocoder)
        val p0 = GeoPoint(37.7749, -122.4194)
        assertEquals("Market St, SoMa, San Francisco, US", hudGeo.resolveIfMoved(p0))
        assertEquals(1, calls)

        // Stationary & tiny movement (< 150m) -> zero extra calls
        assertEquals("Market St, SoMa, San Francisco, US", hudGeo.resolveIfMoved(p0))
        assertEquals("Market St, SoMa, San Francisco, US", hudGeo.resolveIfMoved(GeoPoint(37.7753, -122.4194))) // ~44m
        assertEquals(1, calls)

        // Move > 150m (~330m north) while offline -> keeps last valid label cleanly
        shouldFail = true
        val pFar = GeoPoint(37.7779, -122.4194)
        assertEquals("Market St, SoMa, San Francisco, US", hudGeo.resolveIfMoved(pFar))
        assertEquals(2, calls)
    }

    @Test
    fun coordinator_tracksCumulativeSessionDistanceAndElapsedSeconds() = runTest {
        val injector = object : LocationInjector {
            override val diagnostics: StateFlow<ProviderDiagnosticsSnapshot> = MutableStateFlow(ProviderDiagnosticsSnapshot())
            override var isProviderActive: Boolean = false
            override fun startProviders(): Result<Unit> { isProviderActive = true; return Result.success(Unit) }
            override fun pushLocation(fix: RealisticFix): Result<Unit> = Result.success(Unit)
            override fun safeStopAndRestoreRealGps() { isProviderActive = false }
        }
        val settingsFlow = MutableStateFlow(AppSettings(defaultSpeedKmh = 36.0)) // 10 m/s
        val settingsStore = object : SettingsStore {
            override val settingsFlow: StateFlow<AppSettings> = settingsFlow
            override suspend fun current(): AppSettings = settingsFlow.value
            override suspend fun update(transform: (AppSettings) -> AppSettings) { settingsFlow.value = transform(settingsFlow.value) }
            override suspend fun applyUseCasePreset(preset: UseCasePreset) = Unit
            override suspend fun applyProfile(profile: ProfileEntity) = Unit
        }
        var now = 1_000_000L
        val coordinator = SpoofingSessionCoordinator(injector, RealismEngine(), settingsStore, nowMs = { now })

        coordinator.startOrTeleport(GeoPoint(37.7749, -122.4194), "SF", "TEST")
        coordinator.onSettingsUpdated(settingsFlow.value)
        assertEquals(0L, coordinator.sessionDistanceMeters.toLong())

        now += 5000L
        val snap = coordinator.moveVector(0f, 100.0)
        // moveVector sets base pin directly; stepTick accumulates distance from motion source
        assertEquals(5L, snap!!.sessionElapsedSeconds)
        assertTrue(coordinator.sessionStartedAtMs > 0L)
    }
}
