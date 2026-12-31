package com.ghostpin.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ghostpin.app.data.db.FavoriteEntity
import com.ghostpin.app.data.db.SavedRouteEntity
import com.ghostpin.app.data.prefs.AppSettings
import com.ghostpin.app.domain.geo.GeoFormatRegistry
import com.ghostpin.app.domain.math.GeoMath
import com.ghostpin.app.domain.model.LoopMode
import com.ghostpin.app.domain.model.RecordingState
import com.ghostpin.app.domain.model.RoutePoint
import com.ghostpin.app.domain.ports.FavoritesRepository
import com.ghostpin.app.domain.ports.RoutesRepository
import com.ghostpin.app.domain.ports.SettingsStore
import com.ghostpin.app.engine.RealGpsRecorder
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
    private val dispatcher: SpoofingCommandDispatcher
) : ViewModel() {

    val routes: StateFlow<List<SavedRouteEntity>> = routesRepository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recording: StateFlow<RecordingState> = gpsRecorder.state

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

    private fun computeDistance(points: List<RoutePoint>): Double {
        var total = 0.0
        for (i in 1 until points.size) {
            total += GeoMath.haversineDistanceMeters(points[i - 1].toGeoPoint(), points[i].toGeoPoint())
        }
        return total
    }
}
