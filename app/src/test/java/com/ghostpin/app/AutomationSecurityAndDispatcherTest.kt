package com.ghostpin.app

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.ghostpin.app.automation.AutomationBroadcastReceiver
import com.ghostpin.app.automation.SelfSignedTlsHelper
import com.ghostpin.app.data.db.ProfileEntity
import com.ghostpin.app.data.prefs.AppSettings
import com.ghostpin.app.domain.model.SpoofStatus
import com.ghostpin.app.domain.model.TelemetrySnapshot
import com.ghostpin.app.domain.model.UseCasePreset
import com.ghostpin.app.domain.ports.ProfilesRepository
import com.ghostpin.app.domain.ports.RoutesRepository
import com.ghostpin.app.domain.ports.SettingsStore
import com.ghostpin.app.service.SpoofCommand
import com.ghostpin.app.service.SpoofingCommandDispatcher
import com.ghostpin.app.service.SpoofingStateHolder
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.stopKoin
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.security.KeyPairGenerator
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class AutomationSecurityAndDispatcherTest {

    @After
    fun teardown() {
        SpoofingStateHolder.updateTelemetry(TelemetrySnapshot(status = SpoofStatus.IDLE))
        stopKoin()
    }

    @Test
    fun broadcastReceiver_defaultDisabledAndConstantTimeCompare() {
        assertFalse(AppSettings().automationBroadcastEnabled)
        assertTrue(AutomationBroadcastReceiver.constantTimeEquals("abc123", "abc123"))
        assertFalse(AutomationBroadcastReceiver.constantTimeEquals("abc123", "abc124"))
        assertFalse(AutomationBroadcastReceiver.constantTimeEquals("abc", "abcdef"))
    }

    @Test
    fun dispatcher_rejectsInvalidCoordsAndTreatsIdleStopAsNoOp() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val routes = mockk<RoutesRepository>(relaxed = true)
        val profiles = mockk<ProfilesRepository>(relaxed = true)
        val flow = MutableStateFlow(AppSettings())
        val store = object : SettingsStore {
            override val settingsFlow: StateFlow<AppSettings> = flow
            override suspend fun current(): AppSettings = flow.value
            override suspend fun update(transform: (AppSettings) -> AppSettings) { flow.value = transform(flow.value) }
            override suspend fun applyUseCasePreset(preset: UseCasePreset) = Unit
            override suspend fun applyProfile(profile: ProfileEntity) = Unit
        }
        val dispatcher = SpoofingCommandDispatcher(ctx, routes, profiles, store)

        assertFalse(dispatcher.dispatch(SpoofCommand.Teleport(Double.NaN, 0.0)).ok)
        assertFalse(dispatcher.dispatch(SpoofCommand.Teleport(91.0, 0.0)).ok)
        assertFalse(dispatcher.dispatch(SpoofCommand.SetSpeed(Double.POSITIVE_INFINITY)).ok)
        assertFalse(dispatcher.dispatch(SpoofCommand.SetSpeed(-5.0)).ok)

        val stopRes = dispatcher.dispatch(SpoofCommand.Stop)
        assertTrue(stopRes.ok)

        val speedRes = dispatcher.dispatch(SpoofCommand.SetSpeed(22.0))
        assertTrue(speedRes.ok)
        assertEquals(22.0, store.current().defaultSpeedKmh, 1e-4)
    }

    @Test
    fun selfSignedTlsHelper_generatesValidX509v3Certificate() {
        val kpg = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
        val pair = kpg.generateKeyPair()
        val der = SelfSignedTlsHelper.buildSelfSignedX509Der(pair.public.encoded, pair.private, "CN=GhostPin Test")
        val cf = CertificateFactory.getInstance("X.509")
        val cert = cf.generateCertificate(ByteArrayInputStream(der)) as X509Certificate
        cert.checkValidity()
        cert.verify(pair.public)
        val fp = SelfSignedTlsHelper.sha256Fingerprint(der)
        assertEquals(32, fp.split(":").size)
    }
}
