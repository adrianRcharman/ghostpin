package com.ghostpin.app.engine

import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.location.provider.ProviderProperties
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import com.ghostpin.app.domain.model.ProviderDiagnosticsSnapshot
import com.ghostpin.app.domain.model.ProviderHealth
import com.ghostpin.app.domain.ports.LocationInjector
import com.ghostpin.app.domain.realism.RealisticFix
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

/**
 * Low-level Android no-root mock location injector.
 * Hardened against async FusedLocation races via a synchronized lock + generation token,
 * idempotent startProviders() (no teardown gap on repeated teleports), monotonic wall-clock
 * & elapsedRealtimeNanos timestamps, dynamic CN0 extras, and live per-provider health metrics.
 */
class MockLocationEngine(private val context: Context) : LocationInjector {

    private val locationManager =
        context.getSystemService(Context.LOCATION_SERVICE) as LocationManager

    private val fusedClient: FusedLocationProviderClient? = runCatching {
        LocationServices.getFusedLocationProviderClient(context)
    }.getOrNull()

    private val lock = Any()
    private val sessionGeneration = AtomicLong(0L)
    private val registeredProviders = linkedSetOf<String>()
    @Volatile
    private var fusedMockActive = false
    @Volatile
    private var lastFixTimeMs: Long = 0L
    @Volatile
    private var lastElapsedNanos: Long = 0L

    private val providerStats = linkedMapOf<String, ProviderHealth>()
    private var droppedTicks: Long = 0L

    private val _diagnostics = MutableStateFlow(ProviderDiagnosticsSnapshot())
    override val diagnostics: StateFlow<ProviderDiagnosticsSnapshot> = _diagnostics.asStateFlow()

    override fun startProviders(): Result<Unit> = synchronized(lock) {
        runCatching {
            if (!MockLocationChecker.isMockLocationEnabled(context)) {
                throw SecurityException("GhostPin is not selected as the Mock Location App in Developer Options.")
            }

            val providers = standardProviders()
            var anyActive = registeredProviders.isNotEmpty()

            for (provider in providers) {
                // Idempotent: do NOT tear down already-active providers on teleport!
                if (registeredProviders.contains(provider)) {
                    anyActive = true
                    continue
                }
                runCatching { locationManager.removeTestProvider(provider) }
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        val props = ProviderProperties.Builder()
                            .setHasNetworkRequirement(provider == LocationManager.NETWORK_PROVIDER)
                            .setHasSatelliteRequirement(provider == LocationManager.GPS_PROVIDER)
                            .setHasCellRequirement(false)
                            .setHasMonetaryCost(false)
                            .setHasAltitudeSupport(true)
                            .setHasSpeedSupport(true)
                            .setHasBearingSupport(true)
                            .setPowerUsage(ProviderProperties.POWER_USAGE_LOW)
                            .setAccuracy(ProviderProperties.ACCURACY_FINE)
                            .build()
                        locationManager.addTestProvider(provider, props)
                    } else {
                        addLegacyTestProvider(provider)
                    }
                    locationManager.setTestProviderEnabled(provider, true)
                    registeredProviders.add(provider)
                    providerStats[provider] = (providerStats[provider] ?: ProviderHealth(provider))
                        .copy(active = true, lastError = null)
                    anyActive = true
                } catch (e: SecurityException) {
                    providerStats[provider] = (providerStats[provider] ?: ProviderHealth(provider))
                        .copy(active = false, lastError = e.message)
                    publishDiagnosticsLocked(0L)
                    throw e
                } catch (e: IllegalArgumentException) {
                    providerStats[provider] = (providerStats[provider] ?: ProviderHealth(provider))
                        .copy(active = false, lastError = e.message)
                }
            }

            if (!anyActive || registeredProviders.isEmpty()) {
                publishDiagnosticsLocked(0L)
                throw IllegalStateException("Could not register any mock location providers.")
            }

            val gen = sessionGeneration.incrementAndGet()
            if (MockLocationChecker.hasLocationPermission(context) && !fusedMockActive) {
                val fusedKey = FUSED_PLAY_SERVICES_KEY
                try {
                    fusedClient?.setMockMode(true)
                        ?.addOnSuccessListener {
                            synchronized(lock) {
                                if (sessionGeneration.get() == gen && registeredProviders.isNotEmpty()) {
                                    fusedMockActive = true
                                    providerStats[fusedKey] = (providerStats[fusedKey] ?: ProviderHealth(fusedKey))
                                        .copy(active = true, lastError = null)
                                    publishDiagnosticsLocked(0L)
                                } else {
                                    // Stale callback after stop: immediately turn mock mode back off
                                    try {
                                        fusedClient?.setMockMode(false)
                                    } catch (_: SecurityException) {
                                    }
                                }
                            }
                        }
                        ?.addOnFailureListener { e ->
                            synchronized(lock) {
                                if (sessionGeneration.get() == gen) {
                                    fusedMockActive = false
                                    providerStats[fusedKey] = (providerStats[fusedKey] ?: ProviderHealth(fusedKey))
                                        .copy(active = false, lastError = e.message)
                                    publishDiagnosticsLocked(0L)
                                }
                            }
                        }
                } catch (e: SecurityException) {
                    fusedMockActive = false
                    providerStats[fusedKey] = (providerStats[fusedKey] ?: ProviderHealth(fusedKey))
                        .copy(active = false, lastError = e.message)
                }
            }
            publishDiagnosticsLocked(0L)
        }
    }

    override fun pushLocation(fix: RealisticFix): Result<Unit> = synchronized(lock) {
        val tickStart = SystemClock.elapsedRealtime()
        runCatching {
            if (registeredProviders.isEmpty()) {
                startProviders().getOrThrow()
            }

            // Guarantee strictly monotonic timestamps (protects against NTP backward steps)
            val nowMs = maxOf(System.currentTimeMillis(), lastFixTimeMs + 1L)
            val elapsedNanos = maxOf(SystemClock.elapsedRealtimeNanos(), lastElapsedNanos + 1_000_000L)
            lastFixTimeMs = nowMs
            lastElapsedNanos = elapsedNanos

            var anySucceeded = false
            var lastNonFatalError: String? = null
            val activeSnapshot = registeredProviders.toList()

            for (provider in activeSnapshot) {
                val loc = buildLocation(provider, fix, nowMs, elapsedNanos)
                val pStart = SystemClock.elapsedRealtime()
                try {
                    locationManager.setTestProviderLocation(provider, loc)
                    val latency = (SystemClock.elapsedRealtime() - pStart).coerceAtLeast(0L)
                    val prev = providerStats[provider] ?: ProviderHealth(provider)
                    providerStats[provider] = prev.copy(
                        active = true,
                        lastSuccessMs = nowMs,
                        lastLatencyMs = latency,
                        successCount = prev.successCount + 1L,
                        lastError = null
                    )
                    anySucceeded = true
                } catch (e: SecurityException) {
                    val prev = providerStats[provider] ?: ProviderHealth(provider)
                    providerStats[provider] = prev.copy(
                        active = false,
                        failureCount = prev.failureCount + 1L,
                        lastError = e.message
                    )
                    droppedTicks += 1L
                    publishDiagnosticsLocked(SystemClock.elapsedRealtime() - tickStart)
                    throw e
                } catch (e: Exception) {
                    val prev = providerStats[provider] ?: ProviderHealth(provider)
                    providerStats[provider] = prev.copy(
                        active = false,
                        failureCount = prev.failureCount + 1L,
                        lastError = e.message
                    )
                    lastNonFatalError = "${provider}: ${e.message}"
                }
            }

            if (fusedMockActive && MockLocationChecker.hasLocationPermission(context)) {
                val fusedKey = FUSED_PLAY_SERVICES_KEY
                val gen = sessionGeneration.get()
                val fStart = SystemClock.elapsedRealtime()
                try {
                    val fusedLoc = buildLocation("fused", fix, nowMs, elapsedNanos)
                    fusedClient?.setMockLocation(fusedLoc)
                        ?.addOnSuccessListener {
                            synchronized(lock) {
                                if (sessionGeneration.get() == gen) {
                                    val prev = providerStats[fusedKey] ?: ProviderHealth(fusedKey)
                                    providerStats[fusedKey] = prev.copy(
                                        active = true,
                                        lastSuccessMs = nowMs,
                                        lastLatencyMs = (SystemClock.elapsedRealtime() - fStart).coerceAtLeast(0L),
                                        successCount = prev.successCount + 1L,
                                        lastError = null
                                    )
                                    publishDiagnosticsLocked(0L)
                                }
                            }
                        }
                        ?.addOnFailureListener { e ->
                            synchronized(lock) {
                                if (sessionGeneration.get() == gen) {
                                    val prev = providerStats[fusedKey] ?: ProviderHealth(fusedKey)
                                    providerStats[fusedKey] = prev.copy(
                                        active = false,
                                        failureCount = prev.failureCount + 1L,
                                        lastError = e.message
                                    )
                                    publishDiagnosticsLocked(0L)
                                }
                            }
                        }
                } catch (e: SecurityException) {
                    fusedMockActive = false
                    val prev = providerStats[fusedKey] ?: ProviderHealth(fusedKey)
                    providerStats[fusedKey] = prev.copy(
                        active = false,
                        failureCount = prev.failureCount + 1L,
                        lastError = e.message
                    )
                }
            }

            val tickLatency = (SystemClock.elapsedRealtime() - tickStart).coerceAtLeast(0L)
            if (!anySucceeded) {
                droppedTicks += 1L
                publishDiagnosticsLocked(tickLatency)
                throw IllegalStateException(lastNonFatalError ?: "Failed to inject mock location into any provider.")
            }
            publishDiagnosticsLocked(tickLatency)
        }
    }

    override fun safeStopAndRestoreRealGps() = synchronized(lock) {
        sessionGeneration.incrementAndGet()
        if (MockLocationChecker.hasLocationPermission(context)) {
            try {
                fusedClient?.setMockMode(false)
            } catch (_: SecurityException) {
            }
        }
        fusedMockActive = false

        val toRemove = registeredProviders.toList()
        registeredProviders.clear()
        for (provider in toRemove) {
            runCatching { locationManager.setTestProviderEnabled(provider, false) }
            runCatching { locationManager.removeTestProvider(provider) }
            providerStats[provider]?.let { prev ->
                providerStats[provider] = prev.copy(active = false)
            }
        }
        providerStats[FUSED_PLAY_SERVICES_KEY]?.let { prev ->
            providerStats[FUSED_PLAY_SERVICES_KEY] = prev.copy(active = false)
        }

        // Belt-and-suspenders cleanup for standard providers
        for (provider in standardProviders()) {
            runCatching { locationManager.removeTestProvider(provider) }
        }
        publishDiagnosticsLocked(0L)
    }

    override val isProviderActive: Boolean
        get() = synchronized(lock) { registeredProviders.isNotEmpty() }

    private fun standardProviders(): List<String> = buildList {
        add(LocationManager.GPS_PROVIDER)
        add(LocationManager.NETWORK_PROVIDER)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(LocationManager.FUSED_PROVIDER)
        }
    }

    private fun publishDiagnosticsLocked(tickLatencyMs: Long) {
        _diagnostics.value = ProviderDiagnosticsSnapshot(
            providers = providerStats.values.toList(),
            fusedMockActive = fusedMockActive,
            lastFixTimeMs = lastFixTimeMs,
            lastTickLatencyMs = if (tickLatencyMs > 0L) tickLatencyMs else _diagnostics.value.lastTickLatencyMs,
            droppedTicks = droppedTicks,
            updatedAtMs = System.currentTimeMillis()
        )
    }

    @Suppress("DEPRECATION")
    @android.annotation.SuppressLint("WrongConstant")
    private fun addLegacyTestProvider(provider: String) {
        locationManager.addTestProvider(
            provider,
            provider == LocationManager.NETWORK_PROVIDER,
            provider == LocationManager.GPS_PROVIDER,
            false,
            false,
            true,
            true,
            true,
            android.location.Criteria.POWER_LOW,
            android.location.Criteria.ACCURACY_FINE
        )
    }

    private fun buildLocation(
        provider: String,
        fix: RealisticFix,
        timeMs: Long,
        elapsedNanos: Long
    ): Location = Location(provider).apply {
        latitude = fix.point.lat
        longitude = fix.point.lng
        altitude = fix.point.alt
        accuracy = fix.accuracyMeters
        speed = fix.speedMps
        bearing = fix.bearingDegrees
        time = timeMs
        elapsedRealtimeNanos = elapsedNanos
        verticalAccuracyMeters = fix.verticalAccuracyMeters
        speedAccuracyMetersPerSecond = fix.speedAccuracyMps
        bearingAccuracyDegrees = fix.bearingAccuracyDegrees
        extras = Bundle().apply {
            putInt("satellites", fix.satellites)
            putInt("maxCn0", fix.maxCn0)
            putInt("meanCn0", fix.meanCn0)
        }
    }

    companion object {
        const val FUSED_PLAY_SERVICES_KEY = "play_services_fused"
    }
}
