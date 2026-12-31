package com.ghostpin.app.engine

import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.location.provider.ProviderProperties
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import com.ghostpin.app.domain.realism.RealisticFix
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices

/**
 * Low-level Android no-root mock location injector.
 * Supports:
 * - LocationManager test providers (GPS_PROVIDER, NETWORK_PROVIDER, and API 31+ FUSED_PROVIDER)
 * - Google Play Services FusedLocationProviderClient mock mode
 * - Safe clean teardown restoring real GPS immediately
 */
class MockLocationEngine(private val context: Context) {

    private val locationManager =
        context.getSystemService(Context.LOCATION_SERVICE) as LocationManager

    private val fusedClient: FusedLocationProviderClient? = runCatching {
        LocationServices.getFusedLocationProviderClient(context)
    }.getOrNull()

    private val registeredProviders = mutableSetOf<String>()
    private var fusedMockActive = false

    fun startProviders(): Result<Unit> = runCatching {
        if (!MockLocationChecker.isMockLocationEnabled(context)) {
            throw SecurityException("GhostPin is not selected as the Mock Location App in Developer Options.")
        }

        val providers = buildList {
            add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(LocationManager.FUSED_PROVIDER)
            }
        }

        for (provider in providers) {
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
            } catch (e: SecurityException) {
                throw e
            } catch (_: IllegalArgumentException) {
                // Provider may not exist on minimal emulators/ROMs; continue with others
            }
        }

        if (registeredProviders.isEmpty()) {
            throw IllegalStateException("Could not register any mock location providers.")
        }

        if (MockLocationChecker.hasLocationPermission(context)) {
            try {
                fusedClient?.setMockMode(true)?.addOnSuccessListener {
                    fusedMockActive = true
                }?.addOnFailureListener {
                    fusedMockActive = false
                }
            } catch (_: SecurityException) {
                fusedMockActive = false
            }
        }
    }

    fun pushLocation(fix: RealisticFix): Result<Unit> = runCatching {
        if (registeredProviders.isEmpty()) {
            startProviders().getOrThrow()
        }
        val now = System.currentTimeMillis()
        val elapsedNanos = SystemClock.elapsedRealtimeNanos()

        var anySucceeded = false
        for (provider in registeredProviders) {
            val loc = buildLocation(provider, fix, now, elapsedNanos)
            try {
                locationManager.setTestProviderLocation(provider, loc)
                anySucceeded = true
            } catch (e: SecurityException) {
                throw e
            } catch (_: Exception) {
                // Continue pushing to remaining active providers
            }
        }

        if (fusedMockActive && MockLocationChecker.hasLocationPermission(context)) {
            try {
                val fusedLoc = buildLocation("fused", fix, now, elapsedNanos)
                fusedClient?.setMockLocation(fusedLoc)
            } catch (_: SecurityException) {
                fusedMockActive = false
            }
        }

        if (!anySucceeded) {
            throw IllegalStateException("Failed to inject mock location into any provider.")
        }
    }

    fun safeStopAndRestoreRealGps() {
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
            runCatching {
                locationManager.setTestProviderEnabled(provider, false)
            }
            runCatching {
                locationManager.removeTestProvider(provider)
            }
        }

        // Belt-and-suspenders cleanup for standard providers if GhostPin registered them previously
        val stdProviders = buildList {
            add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(LocationManager.FUSED_PROVIDER)
            }
        }
        for (provider in stdProviders) {
            runCatching { locationManager.removeTestProvider(provider) }
        }
    }

    val isProviderActive: Boolean
        get() = registeredProviders.isNotEmpty()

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
            putInt("maxCn0", 38)
            putInt("meanCn0", 31)
        }
    }
}
