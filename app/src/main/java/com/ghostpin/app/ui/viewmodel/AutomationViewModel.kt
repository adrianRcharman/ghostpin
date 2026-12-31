package com.ghostpin.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ghostpin.app.automation.LocalApiServer
import com.ghostpin.app.automation.ScheduleManager
import com.ghostpin.app.data.db.SavedRouteEntity
import com.ghostpin.app.data.db.ScheduleEntity
import com.ghostpin.app.data.prefs.AppSettings
import com.ghostpin.app.domain.ports.PlaylistWithSteps
import com.ghostpin.app.domain.ports.PlaylistsRepository
import com.ghostpin.app.domain.ports.RoutesRepository
import com.ghostpin.app.domain.ports.SchedulesRepository
import com.ghostpin.app.domain.ports.SettingsStore
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class AutomationViewModel(
    private val settingsStore: SettingsStore,
    private val schedulesRepository: SchedulesRepository,
    routesRepository: RoutesRepository,
    playlistsRepository: PlaylistsRepository,
    private val scheduleManager: ScheduleManager,
    private val localApiServer: LocalApiServer
) : ViewModel() {

    val settings: StateFlow<AppSettings> = settingsStore.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

    val schedules: StateFlow<List<ScheduleEntity>> = schedulesRepository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val routes: StateFlow<List<SavedRouteEntity>> = routesRepository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val playlists: StateFlow<List<PlaylistWithSteps>> = playlistsRepository.observeAllWithSteps()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _toast = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toast = _toast.asSharedFlow()

    fun setLocalApiEnabled(enabled: Boolean, onServiceAction: (Boolean) -> Unit) {
        viewModelScope.launch {
            var current = settingsStore.current()
            if (enabled && current.localApiToken.isBlank()) {
                val token = LocalApiServer.generateSecureToken()
                settingsStore.update { it.copy(localApiToken = token, localApiEnabled = true) }
                current = current.copy(localApiToken = token, localApiEnabled = true)
            } else {
                settingsStore.update { it.copy(localApiEnabled = enabled) }
            }
            onServiceAction(enabled)
        }
    }

    fun updateLocalApiConfig(
        port: Int? = null,
        bindAll: Boolean? = null,
        tlsEnabled: Boolean? = null
    ) {
        viewModelScope.launch {
            settingsStore.update { s ->
                s.copy(
                    localApiPort = port?.coerceIn(1024, 65535) ?: s.localApiPort,
                    localApiBindAll = bindAll ?: s.localApiBindAll,
                    localApiTlsEnabled = tlsEnabled ?: s.localApiTlsEnabled
                )
            }
            val updated = settingsStore.current()
            if (localApiServer.isRunning) {
                localApiServer.startAsync(updated)
                _toast.tryEmit("Restarted Local API Server with new config")
            }
        }
    }

    fun rotateLocalApiToken() {
        viewModelScope.launch {
            val tok = LocalApiServer.generateSecureToken()
            settingsStore.update { it.copy(localApiToken = tok) }
            val updated = settingsStore.current()
            if (localApiServer.isRunning) {
                localApiServer.startAsync(updated)
            }
            _toast.tryEmit("Rotated Local API token")
        }
    }

    fun setBroadcastAutomationEnabled(enabled: Boolean) {
        viewModelScope.launch {
            val curr = settingsStore.current()
            if (enabled && curr.automationApiKey.isBlank()) {
                val generated = LocalApiServer.generateSecureToken()
                settingsStore.update { it.copy(automationBroadcastEnabled = true, automationApiKey = generated) }
                _toast.tryEmit("Generated Broadcast API key & enabled")
            } else {
                settingsStore.update { it.copy(automationBroadcastEnabled = enabled) }
            }
        }
    }

    fun rotateBroadcastApiKey() {
        viewModelScope.launch {
            val generated = LocalApiServer.generateSecureToken()
            settingsStore.update { it.copy(automationApiKey = generated) }
            _toast.tryEmit("Rotated Broadcast API key")
        }
    }

    fun addSchedule(entity: ScheduleEntity) {
        viewModelScope.launch {
            val id = schedulesRepository.insert(entity)
            scheduleManager.schedule(entity.copy(id = id))
            _toast.tryEmit("Scheduled '${entity.name}'")
        }
    }

    fun toggleSchedule(schedule: ScheduleEntity, enabled: Boolean) {
        viewModelScope.launch {
            val updated = schedule.copy(enabled = enabled)
            schedulesRepository.update(updated)
            if (enabled) scheduleManager.schedule(updated) else scheduleManager.cancel(schedule.id)
        }
    }

    fun deleteSchedule(schedule: ScheduleEntity) {
        viewModelScope.launch {
            scheduleManager.cancel(schedule.id)
            schedulesRepository.delete(schedule)
        }
    }
}
