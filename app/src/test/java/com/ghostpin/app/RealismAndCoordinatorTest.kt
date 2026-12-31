package com.ghostpin.app

import com.ghostpin.app.data.db.ProfileEntity
import com.ghostpin.app.data.prefs.AppSettings
import com.ghostpin.app.domain.math.GeoMath
import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.LoopMode
import com.ghostpin.app.domain.model.ProviderDiagnosticsSnapshot
import com.ghostpin.app.domain.model.RoutePoint
import com.ghostpin.app.domain.model.SpoofStatus
import com.ghostpin.app.domain.model.UseCasePreset
import com.ghostpin.app.domain.ports.LocationInjector
import com.ghostpin.app.domain.ports.SettingsStore
import com.ghostpin.app.domain.realism.RealismConfig
import com.ghostpin.app.domain.realism.RealismEngine
import com.ghostpin.app.domain.realism.RealisticFix
import com.ghostpin.app.engine.GeofencePatrolMotionSource
import com.ghostpin.app.engine.SpoofingSessionCoordinator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

private class FakeInjector(var shouldFailStart: Boolean = false) : LocationInjector {
    var pushedFixes = mutableListOf<RealisticFix>()
    override var isProviderActive: Boolean = false
    override val diagnostics: StateFlow<ProviderDiagnosticsSnapshot> =
        MutableStateFlow(ProviderDiagnosticsSnapshot())

    override fun startProviders(): Result<Unit> {
        return if (shouldFailStart) {
            Result.failure(SecurityException("Mock location disabled"))
        } else {
            isProviderActive = true
            Result.success(Unit)
        }
    }

    override fun pushLocation(fix: RealisticFix): Result<Unit> {
        pushedFixes.add(fix)
        return Result.success(Unit)
    }

    override fun safeStopAndRestoreRealGps() {
        isProviderActive = false
    }
}

private class FakeSettingsStore(initial: AppSettings = AppSettings()) : SettingsStore {
    private val flow = MutableStateFlow(initial)
    override val settingsFlow: StateFlow<AppSettings> = flow
    override suspend fun current(): AppSettings = flow.value
    override suspend fun update(transform: (AppSettings) -> AppSettings) {
        flow.value = transform(flow.value)
    }
    override suspend fun applyUseCasePreset(preset: UseCasePreset) = Unit
    override suspend fun applyProfile(profile: ProfileEntity) = Unit
}

class RealismAndCoordinatorTest {

    @Test
    fun realismEngine_fluctuatesCn0AndAddsMovingBearingNoise() {
        val engine = RealismEngine(Random(42))
        val cfg = RealismConfig(accuracyFluctuationEnabled = true, bearingNoiseDegrees = 3.0)
        val samples = (1..20).map {
            engine.apply(GeoPoint(37.7749, -122.4194), 5.0f, 90.0f, cfg)
        }
        assertTrue(samples.map { it.maxCn0 }.toSet().size > 1)
        assertTrue(samples.map { it.bearingDegrees }.toSet().size > 1)
    }

    @Test
    fun geofencePatrol_staysWithinConfiguredRadius() {
        val center = GeoPoint(37.7749, -122.4194)
        val radius = 150.0
        val patrol = GeofencePatrolMotionSource(center, radius, Random(7))
        var cur = center
        var brg = 0f
        repeat(100) {
            val frame = patrol.nextFrame(cur, brg, 1000L, 12.0, AppSettings())
            cur = frame.point
            brg = frame.bearingDegrees
            val dist = GeoMath.haversineDistanceMeters(center, cur)
            assertTrue("Patrol drifted outside radius: $dist > $radius", dist <= radius + 1.0)
        }
    }

    @Test
    fun coordinator_abortsActiveTransitionOnProviderFailure() = runTest {
        val injector = FakeInjector(shouldFailStart = true)
        val coord = SpoofingSessionCoordinator(injector, RealismEngine(), FakeSettingsStore())
        val outcome = coord.startOrTeleport(GeoPoint(37.0, -122.0), "Test", "TEST")
        assertFalse(outcome.started)
        assertEquals(SpoofStatus.IDLE, coord.status)
    }

    @Test
    fun coordinator_keepsPushingStationaryFixWhilePaused() = runTest {
        val injector = FakeInjector()
        val coord = SpoofingSessionCoordinator(injector, RealismEngine(), FakeSettingsStore())
        coord.startOrTeleport(GeoPoint(37.0, -122.0), "Test", "TEST")
        val countBeforePause = injector.pushedFixes.size

        coord.pause()
        val tickSnap = coord.stepTick(1000L)
        assertEquals(SpoofStatus.PAUSED, tickSnap?.status)
        assertEquals(countBeforePause + 1, injector.pushedFixes.size)
        assertEquals(0f, injector.pushedFixes.last().speedMps, 1e-5f)
    }

    @Test
    fun coordinator_unrelatedSettingsUpdateDoesNotClobberRouteSpeed() = runTest {
        val injector = FakeInjector()
        val store = FakeSettingsStore(AppSettings(defaultSpeedKmh = 5.0))
        val coord = SpoofingSessionCoordinator(injector, RealismEngine(), store)
        val pts = listOf(RoutePoint(37.0, -122.0), RoutePoint(37.01, -122.0))
        coord.startRoute("Fast Route", pts, LoopMode.STOP, speedKmh = 45.0)
        assertEquals(45.0, coord.activeSpeedKmh, 1e-4)

        // Simulate unrelated DataStore write (lastLat/lastName/discreet toggle)
        coord.onSettingsUpdated(store.current().copy(discreetNotification = true))
        assertEquals(45.0, coord.activeSpeedKmh, 1e-4)
    }
}
