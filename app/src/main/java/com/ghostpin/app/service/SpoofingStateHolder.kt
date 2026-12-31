package com.ghostpin.app.service

import com.ghostpin.app.domain.model.CooldownState
import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.ProviderDiagnosticsSnapshot
import com.ghostpin.app.domain.model.TelemetrySnapshot
import com.ghostpin.app.domain.model.TravelTimeEstimate
import com.ghostpin.app.domain.model.VpnMismatchState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Process-wide live state bridge between ForegroundService, UI, Overlays, Tiles, Widgets & Local API. */
object SpoofingStateHolder {
    private val _telemetry = MutableStateFlow(TelemetrySnapshot())
    val telemetry: StateFlow<TelemetrySnapshot> = _telemetry.asStateFlow()

    private val _providerDiagnostics = MutableStateFlow(ProviderDiagnosticsSnapshot())
    val providerDiagnostics: StateFlow<ProviderDiagnosticsSnapshot> = _providerDiagnostics.asStateFlow()

    private val _cooldown = MutableStateFlow<CooldownState?>(null)
    val cooldown: StateFlow<CooldownState?> = _cooldown.asStateFlow()

    private val _lastTravelEstimate = MutableStateFlow<TravelTimeEstimate?>(null)
    val lastTravelEstimate: StateFlow<TravelTimeEstimate?> = _lastTravelEstimate.asStateFlow()

    private val _vpnMismatch = MutableStateFlow(VpnMismatchState())
    val vpnMismatch: StateFlow<VpnMismatchState> = _vpnMismatch.asStateFlow()

    private val _activeRoutePoints = MutableStateFlow<List<GeoPoint>>(emptyList())
    val activeRoutePoints: StateFlow<List<GeoPoint>> = _activeRoutePoints.asStateFlow()

    private val _joystickVisible = MutableStateFlow(false)
    val joystickVisible: StateFlow<Boolean> = _joystickVisible.asStateFlow()

    private val _hudVisible = MutableStateFlow(false)
    val hudVisible: StateFlow<Boolean> = _hudVisible.asStateFlow()

    private val _localServerRunning = MutableStateFlow(false)
    val localServerRunning: StateFlow<Boolean> = _localServerRunning.asStateFlow()

    private val _localServerUrl = MutableStateFlow("")
    val localServerUrl: StateFlow<String> = _localServerUrl.asStateFlow()

    private val _localServerTlsFingerprint = MutableStateFlow("")
    val localServerTlsFingerprint: StateFlow<String> = _localServerTlsFingerprint.asStateFlow()

    private val _localServerMdnsActive = MutableStateFlow(false)
    val localServerMdnsActive: StateFlow<Boolean> = _localServerMdnsActive.asStateFlow()

    private val _pendingSharedLocation = MutableStateFlow<Pair<GeoPoint, String>?>(null)
    val pendingSharedLocation: StateFlow<Pair<GeoPoint, String>?> = _pendingSharedLocation.asStateFlow()

    private val _pendingEditRouteId = MutableStateFlow<Long?>(null)
    val pendingEditRouteId: StateFlow<Long?> = _pendingEditRouteId.asStateFlow()

    fun updateTelemetry(snapshot: TelemetrySnapshot) { _telemetry.value = snapshot }
    fun updateProviderDiagnostics(diag: ProviderDiagnosticsSnapshot) { _providerDiagnostics.value = diag }
    fun updateCooldown(state: CooldownState?) { _cooldown.value = state }
    fun updateTravelEstimate(est: TravelTimeEstimate?) { _lastTravelEstimate.value = est }
    fun updateVpnMismatch(state: VpnMismatchState) { _vpnMismatch.value = state }
    fun updateActiveRoutePoints(points: List<GeoPoint>) { _activeRoutePoints.value = points }
    fun setJoystickVisible(visible: Boolean) { _joystickVisible.value = visible }
    fun setHudVisible(visible: Boolean) { _hudVisible.value = visible }
    fun setLocalServerState(running: Boolean, url: String, tlsFingerprint: String = "", mdnsActive: Boolean = false) {
        _localServerRunning.value = running
        _localServerUrl.value = url
        _localServerTlsFingerprint.value = tlsFingerprint
        _localServerMdnsActive.value = mdnsActive
    }
    fun postSharedLocation(point: GeoPoint, label: String) {
        _pendingSharedLocation.value = point to label
    }
    fun consumeSharedLocation() { _pendingSharedLocation.value = null }
    fun postEditRouteId(routeId: Long) { _pendingEditRouteId.value = routeId }
    fun consumeEditRouteId() { _pendingEditRouteId.value = null }
}
