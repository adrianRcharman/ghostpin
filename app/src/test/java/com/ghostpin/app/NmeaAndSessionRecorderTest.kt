package com.ghostpin.app

import com.ghostpin.app.domain.nmea.NmeaCodec

import com.ghostpin.app.data.prefs.AppSettings
import com.ghostpin.app.domain.gpx.GpxCodec
import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.RecordedSpoofFix
import com.ghostpin.app.domain.ports.LocationInjector
import com.ghostpin.app.domain.ports.SettingsStore
import com.ghostpin.app.domain.realism.RealismEngine
import com.ghostpin.app.domain.realism.RealisticFix
import com.ghostpin.app.engine.SpoofSessionRecorder
import com.ghostpin.app.engine.SpoofingSessionCoordinator
import com.ghostpin.app.domain.model.ProviderDiagnosticsSnapshot
import com.ghostpin.app.domain.model.UseCasePreset
import com.ghostpin.app.data.db.ProfileEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class NmeaAndSessionRecorderTest {

    @Test
    fun nmeaCodec_generatesValidChecksumsAndHemispheres() {
        val fix = RecordedSpoofFix(
            timestampEpochMs = 1735689600000L, // 2025-01-01T00:00:00Z
            lat = 37.774929,
            lng = -122.419416,
            alt = 18.5,
            speedMps = 2.5f,
            bearingDegrees = 135.0f,
            accuracyMeters = 6.0f,
            verticalAccuracyMeters = 8.4f,
            satellites = 12,
            maxCn0 = 40,
            meanCn0 = 33
        )
        val nmea = NmeaCodec.encodeFix(fix)
        val lines = nmea.trim().split("\r\n")
        assertEquals(3, lines.size)
        assertTrue(lines[0].startsWith("\$GPGGA,"))
        assertTrue(lines[1].startsWith("\$GPRMC,"))
        assertTrue(lines[2].startsWith("\$GPVTG,"))
        lines.forEach { line ->
            assertTrue("Bad checksum on $line", NmeaCodec.verifyChecksum(line))
        }
        assertTrue(lines[0].contains(",N,"))
        assertTrue(lines[0].contains(",W,"))
        assertFalse(NmeaCodec.verifyChecksum(lines[0].dropLast(2) + "00"))

        val (sLat, sHemi) = NmeaCodec.formatLatitude(-33.8688)
        assertEquals("S", sHemi)
        assertTrue(sLat.startsWith("3352."))
        val (eLng, eHemi) = NmeaCodec.formatLongitude(151.2093)
        assertEquals("E", eHemi)
        assertTrue(eLng.startsWith("15112."))
    }

    @Test
    fun sessionRecorder_exportsGpxThatRoundTripsWithOriginalTimestamps() {
        val recorder = SpoofSessionRecorder()
        recorder.start(1000L)
        val t1 = 1735689600000L
        val t2 = 1735689605000L
        recorder.record(
            RealisticFix(GeoPoint(37.7749, -122.4194, 15.0), 4.2f, 6.0f, 1.4f, 0.2f, 90f, 5f, 13, 41, 34),
            t1
        )
        recorder.record(
            RealisticFix(GeoPoint(37.7750, -122.4193, 15.5), 4.0f, 5.8f, 1.5f, 0.2f, 88f, 5f, 14, 42, 35),
            t2
        )
        val fixes = recorder.stop()
        assertEquals(2, fixes.size)

        val gpx = recorder.exportGpx("QA Run", fixes)
        assertTrue(gpx.contains("<ghostpin:maxCn0>41</ghostpin:maxCn0>"))
        assertTrue(gpx.contains("<ghostpin:accuracy>4.20</ghostpin:accuracy>"))

        val parsed = GpxCodec.parse(gpx).getOrThrow()
        assertEquals("QA Run", parsed.name)
        assertEquals(2, parsed.points.size)
        assertEquals(t1, parsed.points[0].timestampEpochMs)
        assertEquals(t2, parsed.points[1].timestampEpochMs)
        assertEquals(37.7749, parsed.points[0].lat, 1e-6)
        assertEquals(15.5, parsed.points[1].alt, 1e-2)

        val replayPts = recorder.toReplayRoutePoints(fixes)
        assertEquals(t1, replayPts[0].timestampEpochMs)
        assertEquals(t2, replayPts[1].timestampEpochMs)
    }

    @Test
    fun coordinator_capturesInjectedFixesWhenRecorderActive() = runTest {
        val recorder = SpoofSessionRecorder()
        val injector = object : LocationInjector {
            override val diagnostics: StateFlow<ProviderDiagnosticsSnapshot> = MutableStateFlow(ProviderDiagnosticsSnapshot())
            override var isProviderActive: Boolean = false
            override fun startProviders(): Result<Unit> { isProviderActive = true; return Result.success(Unit) }
            override fun pushLocation(fix: RealisticFix): Result<Unit> = Result.success(Unit)
            override fun safeStopAndRestoreRealGps() { isProviderActive = false }
        }
        val settingsFlow = MutableStateFlow(AppSettings())
        val settingsStore = object : SettingsStore {
            override val settingsFlow: StateFlow<AppSettings> = settingsFlow
            override suspend fun current(): AppSettings = settingsFlow.value
            override suspend fun update(transform: (AppSettings) -> AppSettings) { settingsFlow.value = transform(settingsFlow.value) }
            override suspend fun applyUseCasePreset(preset: UseCasePreset) = Unit
            override suspend fun applyProfile(profile: ProfileEntity) = Unit
        }
        var fakeTime = 1735689600000L
        val coordinator = SpoofingSessionCoordinator(
            locationInjector = injector,
            realismEngine = RealismEngine(),
            settingsStore = settingsStore,
            nowMs = { fakeTime },
            sessionRecorder = recorder
        )

        // Not recording -> 0 captured
        coordinator.startOrTeleport(GeoPoint(37.7749, -122.4194), "SF", "TEST")
        assertEquals(0, recorder.state.value.fixCount)

        recorder.start(fakeTime)
        fakeTime += 1000L
        coordinator.stepTick(1000L)
        fakeTime += 1000L
        coordinator.stepTick(1000L)
        val captured = recorder.stop()
        assertEquals(2, captured.size)
        assertEquals(1735689601000L, captured[0].timestampEpochMs)
        assertEquals(1735689602000L, captured[1].timestampEpochMs)
    }
}
