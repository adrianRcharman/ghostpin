package com.ghostpin.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ghostpin.app.data.db.FavoriteEntity
import com.ghostpin.app.data.db.PlaylistEntity
import com.ghostpin.app.data.db.PlaylistStepEntity
import com.ghostpin.app.data.db.SavedRouteEntity
import com.ghostpin.app.data.prefs.AppSettings
import com.ghostpin.app.domain.geo.GeoFormatRegistry
import com.ghostpin.app.domain.math.GeoMath
import com.ghostpin.app.domain.model.LoopMode
import com.ghostpin.app.domain.model.RecordingState
import com.ghostpin.app.domain.model.RoutePoint
import com.ghostpin.app.domain.model.SpoofSessionRecordingState
import com.ghostpin.app.domain.ports.FavoritesRepository
import com.ghostpin.app.domain.ports.PlaylistWithSteps
import com.ghostpin.app.domain.ports.PlaylistsRepository
import com.ghostpin.app.domain.ports.RoutesRepository
import com.ghostpin.app.domain.ports.SettingsStore
import com.ghostpin.app.engine.RealGpsRecorder
import com.ghostpin.app.engine.SpoofSessionRecorder
import com.ghostpin.app.service.SpoofCommand
import com.ghostpin.app.service.SpoofingCommandDispatcher
import com.ghostpin.app.service.SpoofingStateHolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed class RoutesUiEffect {
    data class Toast(val message: String) : RoutesUiEffect()
    data object NavigateToMap : RoutesUiEffect()
}

class RoutesViewModel(
    private val routesRepository: RoutesRepository,
    private val favoritesRepository: FavoritesRepository,
    private val settingsStore: SettingsStore,
    private val gpsRecorder: RealGpsRecorder,
    private val dispatcher: SpoofingCommandDispatcher,
    private val sessionRecorder: SpoofSessionRecorder,
    private val playlistsRepository: PlaylistsRepository
) : ViewModel() {

    val routes: StateFlow<List<SavedRouteEntity>> = routesRepository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val playlists: StateFlow<List<PlaylistWithSteps>> = playlistsRepository.observeAllWithSteps()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recording: StateFlow<RecordingState> = gpsRecorder.state

    val sessionRecording: StateFlow<SpoofSessionRecordingState> = sessionRecorder.state

    val settings: StateFlow<AppSettings> = settingsStore.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

    private val _singlePointPrompt = MutableStateFlow<Pair<String, RoutePoint>?>(null)
    val singlePointPrompt: StateFlow<Pair<String, RoutePoint>?> = _singlePointPrompt.asStateFlow()

    private val _effects = MutableSharedFlow<RoutesUiEffect>(extraBufferCapacity = 8)
    val effects = _effects.asSharedFlow()

    fun playRoute(route: SavedRouteEntity) {
        viewModelScope.launch {
            val res = dispatcher.dispatch(SpoofCommand.StartRouteById(route.id, sourceType = "ROUTE_LIBRARY"))
            if (res.ok) {
                _effects.tryEmit(RoutesUiEffect.NavigateToMap)
            } else {
                _effects.tryEmit(RoutesUiEffect.Toast(res.message))
            }
        }
    }

    fun editRouteOnMap(route: SavedRouteEntity) {
        SpoofingStateHolder.postEditRouteId(route.id)
        _effects.tryEmit(RoutesUiEffect.NavigateToMap)
    }

    fun deleteRoute(route: SavedRouteEntity) {
        viewModelScope.launch {
            routesRepository.deleteAndUnlinkSchedules(route)
            _effects.tryEmit(RoutesUiEffect.Toast("Deleted '${route.name}'"))
        }
    }

    fun decodePoints(route: SavedRouteEntity): List<RoutePoint> = routesRepository.decodeRoutePoints(route)

    fun importRouteBytes(fileName: String, bytes: ByteArray) {
        viewModelScope.launch {
            val parsed = withContext(Dispatchers.IO) {
                GeoFormatRegistry.detectAndParseRouteBytes(fileName, bytes)
            }
            parsed.onSuccess { route ->
                if (route.points.size == 1) {
                    _singlePointPrompt.value = route.name to route.points.first()
                    return@onSuccess
                }
                if (route.points.isEmpty()) {
                    _effects.tryEmit(RoutesUiEffect.Toast("No valid coordinates found in file"))
                    return@onSuccess
                }
                val totalDist = computeDistance(route.points)
                val s = settingsStore.current()
                routesRepository.insert(
                    SavedRouteEntity(
                        name = route.name,
                        waypointsJson = routesRepository.encodeRoutePoints(route.points),
                        snappedPointsJson = routesRepository.encodeRoutePoints(route.points),
                        totalDistanceMeters = totalDist,
                        defaultSpeedKmh = s.defaultSpeedKmh,
                        loopMode = LoopMode.STOP.name,
                        routingProfile = "FOOT",
                        snapToRoads = false
                    )
                )
                _effects.tryEmit(
                    RoutesUiEffect.Toast("Imported ${route.formatId.uppercase()} '${route.name}' (${route.points.size} pts)")
                )
            }.onFailure { err ->
                _effects.tryEmit(RoutesUiEffect.Toast("Import failed: ${err.message}"))
            }
        }
    }

    fun confirmSaveSinglePointAsFavorite() {
        val (name, pt) = _singlePointPrompt.value ?: return
        _singlePointPrompt.value = null
        viewModelScope.launch {
            favoritesRepository.insert(
                FavoriteEntity(name = name, lat = pt.lat, lng = pt.lng, alt = pt.alt)
            )
            _effects.tryEmit(RoutesUiEffect.Toast("Saved single-point file as Favorite '$name'"))
        }
    }

    fun dismissSinglePointPrompt() {
        _singlePointPrompt.value = null
    }

    suspend fun buildExportContent(routeId: Long, formatId: String): Pair<String, String>? =
        withContext(Dispatchers.IO) {
            val route = routesRepository.getById(routeId) ?: return@withContext null
            val pts = routesRepository.decodeRoutePoints(route)
            val codec = GeoFormatRegistry.codecById(formatId)
            val content = codec.exportRoute(route.name, pts)
            route.name to content
        }

    fun saveFinishedRecording(finished: RecordingState) {
        if (finished.points.size < 2) {
            _effects.tryEmit(RoutesUiEffect.Toast("Need at least 2 GPS points to save"))
            return
        }
        viewModelScope.launch {
            val s = settingsStore.current()
            routesRepository.insert(
                SavedRouteEntity(
                    name = "Recorded Walk (${GeoMath.formatDistance(finished.totalDistanceMeters)})",
                    waypointsJson = routesRepository.encodeRoutePoints(finished.points),
                    snappedPointsJson = routesRepository.encodeRoutePoints(finished.points),
                    totalDistanceMeters = finished.totalDistanceMeters,
                    defaultSpeedKmh = s.defaultSpeedKmh,
                    loopMode = LoopMode.STOP.name,
                    routingProfile = "FOOT",
                    snapToRoads = false
                )
            )
            _effects.tryEmit(RoutesUiEffect.Toast("Saved recorded route (${finished.points.size} pts)!"))
        }
    }

    fun toggleOriginalTimingReplay(enabled: Boolean) {
        viewModelScope.launch { settingsStore.update { it.copy(gpxOriginalTimingReplay = enabled) } }
    }
    fun toggleElevationModulation(enabled: Boolean) {
        viewModelScope.launch { settingsStore.update { it.copy(elevationSpeedModulation = enabled) } }
    }

    fun startSpoofSessionRecording() {
        sessionRecorder.start()
        _effects.tryEmit(RoutesUiEffect.Toast("Recording injected spoof fixes…"))
    }

    fun stopSpoofSessionRecording() {
        val captured = sessionRecorder.stop()
        _effects.tryEmit(RoutesUiEffect.Toast("Stopped QA recording (${captured.size} fixes)"))
    }

    suspend fun buildSessionExportContent(formatId: String): Pair<String, String>? =
        withContext(Dispatchers.IO) {
            val fixes = sessionRecorder.snapshotFixes()
            if (fixes.isEmpty()) return@withContext null
            val baseName = "ghostpin_qa_session_${fixes.first().timestampEpochMs}"
            val content = when (formatId.lowercase()) {
                "nmea" -> sessionRecorder.exportNmea(fixes)
                else -> sessionRecorder.exportGpx(baseName, fixes)
            }
            baseName to content
        }

    fun replayRecordedSession() {
        val pts = sessionRecorder.toReplayRoutePoints()
        if (pts.size < 2) {
            _effects.tryEmit(RoutesUiEffect.Toast("Need at least 2 recorded fixes to replay"))
            return
        }
        viewModelScope.launch {
            val s = settingsStore.current()
            val res = dispatcher.dispatch(
                SpoofCommand.StartRoutePoints(
                    name = "QA Replay (${pts.size} fixes)",
                    points = pts,
                    loopMode = LoopMode.STOP,
                    speedKmh = s.defaultSpeedKmh,
                    originalTimingReplay = true
                )
            )
            if (res.ok) _effects.tryEmit(RoutesUiEffect.NavigateToMap)
            else _effects.tryEmit(RoutesUiEffect.Toast(res.message))
        }
    }

    fun savePlaylist(playlist: PlaylistEntity, steps: List<PlaylistStepEntity>) {
        if (playlist.name.isBlank()) {
            _effects.tryEmit(RoutesUiEffect.Toast("Enter a playlist name"))
            return
        }
        viewModelScope.launch {
            playlistsRepository.saveWithSteps(playlist, steps)
            _effects.tryEmit(RoutesUiEffect.Toast("Saved playlist '${playlist.name}'"))
        }
    }

    fun deletePlaylist(playlist: PlaylistEntity) {
        viewModelScope.launch {
            playlistsRepository.deleteAndUnlinkSchedules(playlist)
            _effects.tryEmit(RoutesUiEffect.Toast("Deleted playlist '${playlist.name}'"))
        }
    }

    fun playPlaylist(playlistId: Long) {
        viewModelScope.launch {
            val res = dispatcher.dispatch(SpoofCommand.StartPlaylistById(playlistId, sourceType = "PLAYLIST_UI"))
            if (res.ok) _effects.tryEmit(RoutesUiEffect.NavigateToMap)
            else _effects.tryEmit(RoutesUiEffect.Toast(res.message))
        }
    }

    fun stopPlaylist() {
        viewModelScope.launch {
            dispatcher.dispatch(SpoofCommand.StopPlaylist)
            _effects.tryEmit(RoutesUiEffect.Toast("Stopped active playlist"))
        }
    }

    private fun computeDistance(points: List<RoutePoint>): Double {
        var total = 0.0
        for (i in 1 until points.size) {
            total += GeoMath.haversineDistanceMeters(points[i - 1].toGeoPoint(), points[i].toGeoPoint())
        }
        return total
    }
}
