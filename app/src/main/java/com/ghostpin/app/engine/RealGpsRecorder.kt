package com.ghostpin.app.engine

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import com.ghostpin.app.domain.math.GeoMath
import com.ghostpin.app.domain.model.RecordingState
import com.ghostpin.app.domain.model.RoutePoint
import com.ghostpin.app.domain.model.SpoofStatus
import com.ghostpin.app.service.SpoofingStateHolder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Records an actual walk/drive using real hardware GPS so it can be saved to the
 * Route Library, exported to GPX/KML/GeoJSON, or replayed with original timestamps.
 * Rejects mock fixes and refuses to corrupt recording state if registration fails.
 */
class RealGpsRecorder(private val context: Context) : LocationListener {

    private val locationManager =
        context.getSystemService(Context.LOCATION_SERVICE) as LocationManager

    private val _state = MutableStateFlow(RecordingState())
    val state: StateFlow<RecordingState> = _state.asStateFlow()

    @SuppressLint("MissingPermission")
    fun start(): Result<Unit> = runCatching {
        if (!MockLocationChecker.hasLocationPermission(context)) {
            throw SecurityException("Location permission is required to record real GPS paths.")
        }
        if (SpoofingStateHolder.telemetry.value.status != SpoofStatus.IDLE) {
            throw IllegalStateException("Stop active mock spoofing before recording real GPS.")
        }
        runCatching { locationManager.removeUpdates(this) }
        locationManager.requestLocationUpdates(
            LocationManager.GPS_PROVIDER,
            1500L,
            3f,
            this
        )
        // Only flip isRecording = true AFTER requestLocationUpdates succeeds
        _state.value = RecordingState(
            isRecording = true,
            points = emptyList(),
            totalDistanceMeters = 0.0,
            startedAtMs = System.currentTimeMillis()
        )
    }

    fun stop(): RecordingState {
        runCatching { locationManager.removeUpdates(this) }
        val finished = _state.value.copy(isRecording = false)
        _state.value = finished
        return finished
    }

    fun clear() {
        runCatching { locationManager.removeUpdates(this) }
        _state.value = RecordingState()
    }

    override fun onLocationChanged(location: Location) {
        if (!_state.value.isRecording) return
        // Reject mock fixes and ignore anything while spoofing is active
        val isMock = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            location.isMock
        } else {
            @Suppress("DEPRECATION")
            location.isFromMockProvider
        }
        if (isMock || SpoofingStateHolder.telemetry.value.status != SpoofStatus.IDLE) return

        val newPt = RoutePoint(
            lat = location.latitude,
            lng = location.longitude,
            alt = location.altitude,
            timestampEpochMs = location.time.takeIf { it > 0L } ?: System.currentTimeMillis()
        )
        val curr = _state.value
        val addedDist = curr.points.lastOrNull()?.let { prev ->
            GeoMath.haversineDistanceMeters(prev.lat, prev.lng, newPt.lat, newPt.lng)
        } ?: 0.0

        // Ignore duplicate jitter points under 2m
        if (curr.points.isNotEmpty() && addedDist < 2.0) return

        _state.value = curr.copy(
            points = curr.points + newPt,
            totalDistanceMeters = curr.totalDistanceMeters + addedDist
        )
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    override fun onProviderEnabled(provider: String) = Unit
    override fun onProviderDisabled(provider: String) = Unit
}
