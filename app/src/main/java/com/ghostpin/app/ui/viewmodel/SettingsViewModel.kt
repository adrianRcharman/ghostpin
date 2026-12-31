package com.ghostpin.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ghostpin.app.data.backup.BackupExportOptions
import com.ghostpin.app.data.backup.BackupImportOptions
import com.ghostpin.app.data.backup.BackupManager
import com.ghostpin.app.data.db.ProfileEntity
import com.ghostpin.app.data.prefs.AppSettings
import com.ghostpin.app.data.remote.EndpointTester
import com.ghostpin.app.domain.ports.IpGeoProvider
import com.ghostpin.app.domain.ports.ProfilesRepository
import com.ghostpin.app.domain.ports.SettingsStore
import com.ghostpin.app.service.SpoofingStateHolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsViewModel(
    private val settingsStore: SettingsStore,
    private val backupManager: BackupManager,
    private val ipGeoProvider: IpGeoProvider,
    private val profilesRepository: ProfilesRepository,
    private val endpointTester: EndpointTester
) : ViewModel() {

    val settings: StateFlow<AppSettings> = settingsStore.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

    val profiles: StateFlow<List<ProfileEntity>> = profilesRepository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _toast = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toast = _toast.asSharedFlow()

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch { settingsStore.update(transform) }
    }

    fun checkIpMismatch() {
        viewModelScope.launch {
            val s = settingsStore.current()
            val res = ipGeoProvider.checkMismatch(s.lastLat, s.lastLng)
            SpoofingStateHolder.updateVpnMismatch(res)
            val msg = when {
                res.error != null -> res.error
                res.isMismatch -> "Mismatch! IP=${res.ipCountryCode}, Pin=${res.spoofCountryCode}"
                else -> "Match OK: IP=${res.ipCountryCode}"
            }
            _toast.tryEmit(msg)
        }
    }

    fun testEndpoint(label: String, url: String) {
        viewModelScope.launch {
            val res = endpointTester.testConnection(url)
            res.onSuccess { ms -> _toast.tryEmit("$label OK (${ms}ms)") }
                .onFailure { err -> _toast.tryEmit("$label failed: ${err.message}") }
        }
    }

    fun saveCurrentAsProfile(name: String, subtitle: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            val s = settingsStore.current()
            val profile = ProfileEntity(
                name = name.trim(),
                subtitle = subtitle.trim().ifBlank { "Custom profile" },
                pollingRateMs = s.pollingRateMs,
                jitterEnabled = s.jitterEnabled,
                jitterMaxMeters = s.jitterMaxMeters,
                accuracyFluctuationEnabled = s.accuracyFluctuationEnabled,
                accuracyMinMeters = s.accuracyMinMeters,
                accuracyMaxMeters = s.accuracyMaxMeters,
                autoAltitudeEnabled = s.autoAltitudeEnabled,
                manualAltitudeMeters = s.manualAltitudeMeters,
                defaultSpeedKmh = s.defaultSpeedKmh,
                turnSlowdownsEnabled = s.turnSlowdownsEnabled,
                stopPausesEnabled = s.stopPausesEnabled,
                intersectionPauseSeconds = s.intersectionPauseSeconds,
                cooldownEnabled = s.cooldownEnabled,
                vpnMismatchCheckEnabled = s.vpnMismatchCheckEnabled,
                discreetNotification = s.discreetNotification,
                isBuiltIn = false
            )
            profilesRepository.insert(profile)
            _toast.tryEmit("Saved profile '${profile.name}'")
        }
    }

    fun applyProfile(profile: ProfileEntity) {
        viewModelScope.launch {
            settingsStore.applyProfile(profile)
            _toast.tryEmit("Applied '${profile.name}'")
        }
    }

    fun deleteProfile(profile: ProfileEntity) {
        if (profile.isBuiltIn) return
        viewModelScope.launch {
            profilesRepository.delete(profile)
            _toast.tryEmit("Deleted '${profile.name}'")
        }
    }

    suspend fun exportBackup(options: BackupExportOptions): String =
        withContext(Dispatchers.IO) { backupManager.exportToJson(options) }

    suspend fun importBackup(raw: String, options: BackupImportOptions) =
        withContext(Dispatchers.IO) { backupManager.importFromJson(raw, options) }
}
