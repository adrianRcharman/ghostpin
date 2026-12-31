package com.ghostpin.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ghostpin.app.data.db.FavoriteEntity
import com.ghostpin.app.data.db.FolderEntity
import com.ghostpin.app.data.db.HistoryEntity
import com.ghostpin.app.data.db.ProfileEntity
import com.ghostpin.app.data.db.SavedRouteEntity
import com.ghostpin.app.data.prefs.AppSettings
import com.ghostpin.app.data.remote.MapsRedirectResolver
import com.ghostpin.app.domain.math.CoordinateParser
import com.ghostpin.app.domain.math.GeoMath
import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.LoopMode
import com.ghostpin.app.domain.model.RoutePoint
import com.ghostpin.app.domain.model.RoutingProfile
import com.ghostpin.app.domain.model.SearchPlace
import com.ghostpin.app.domain.ports.FavoritesRepository
import com.ghostpin.app.domain.ports.FoldersRepository
import com.ghostpin.app.domain.ports.GeocodingProvider
import com.ghostpin.app.domain.ports.HistoryRepository
import com.ghostpin.app.domain.ports.ProfilesRepository
import com.ghostpin.app.domain.ports.RoutesRepository
import com.ghostpin.app.domain.ports.RoutingProvider
import com.ghostpin.app.domain.ports.SettingsStore
import com.ghostpin.app.domain.safety.CooldownCalculator
import com.ghostpin.app.service.SpoofCommand
import com.ghostpin.app.service.SpoofingCommandDispatcher
import com.ghostpin.app.service.SpoofingStateHolder
import com.ghostpin.app.ui.map.MapCameraCommand
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PendingSafetyTeleport(
    val target: GeoPoint,
    val label: String,
    val sourceType: String,
    val distanceMeters: Double,
    val cooldownRemainingSeconds: Long
)

data class MapUiState(
    val selectedPin: GeoPoint = GeoPoint(37.7749, -122.4194),
    val selectedLabel: String = "San Francisco, CA",
    val initializedFromPrefs: Boolean = false,
    val cameraCommand: MapCameraCommand? = null,
    val searchQuery: String = "",
    val searchResults: List<SearchPlace> = emptyList(),
    val isSearching: Boolean = false,
    val searchError: String? = null,
    val routeBuilderMode: Boolean = false,
    val editingRouteId: Long? = null,
    val editingRouteName: String = "My Route",
    val waypoints: List<RoutePoint> = emptyList(),
    val undoStack: List<List<RoutePoint>> = emptyList(),
    val redoStack: List<List<RoutePoint>> = emptyList(),
    val snappedRoute: List<GeoPoint> = emptyList(),
    val snapToRoads: Boolean = true,
    val loopMode: LoopMode = LoopMode.STOP,
    val routingProfile: RoutingProfile = RoutingProfile.FOOT,
    val isBuildingRoute: Boolean = false,
    val pendingSafetyTeleport: PendingSafetyTeleport? = null
)

sealed class MapUiEffect {
    data class Toast(val message: String) : MapUiEffect()
}

class MapViewModel(
    private val settingsStore: SettingsStore,
    private val geocodingProvider: GeocodingProvider,
    private val routingProvider: RoutingProvider,
    private val mapsRedirectResolver: MapsRedirectResolver,
    private val routesRepository: RoutesRepository,
    private val favoritesRepository: FavoritesRepository,
    foldersRepository: FoldersRepository,
    historyRepository: HistoryRepository,
    profilesRepository: ProfilesRepository,
    private val dispatcher: SpoofingCommandDispatcher
) : ViewModel() {

    private val _uiState = MutableStateFlow(MapUiState())
    val uiState: StateFlow<MapUiState> = _uiState.asStateFlow()

    private val _effects = MutableSharedFlow<MapUiEffect>(extraBufferCapacity = 8)
    val effects = _effects.asSharedFlow()

    val settings: StateFlow<AppSettings> = settingsStore.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

    val folders: StateFlow<List<FolderEntity>> = foldersRepository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val favorites: StateFlow<List<FavoriteEntity>> = favoritesRepository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val history: StateFlow<List<HistoryEntity>> = historyRepository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val profiles: StateFlow<List<ProfileEntity>> = profilesRepository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private var snapJob: Job? = null
    private var dragInitialWaypoints: List<RoutePoint>? = null
    private var dragMoved = false

    init {
        // Fix #20: initialize selectedPin from FIRST REAL DataStore emission (never stuck on SF)
        viewModelScope.launch {
            val realSettings = settingsStore.settingsFlow.first()
            _uiState.update { st ->
                if (st.initializedFromPrefs) st
                else st.copy(
                    selectedPin = GeoPoint(realSettings.lastLat, realSettings.lastLng),
                    selectedLabel = realSettings.lastName,
                    initializedFromPrefs = true
                )
            }
        }
    }

    fun selectPin(point: GeoPoint, label: String = "", moveCamera: Boolean = false, zoom: Double = 15.0) {
        val resolvedLabel = label.ifBlank { CoordinateParser.formatDecimal(point, 5) }
        _uiState.update {
            it.copy(
                selectedPin = point,
                selectedLabel = resolvedLabel,
                cameraCommand = if (moveCamera) MapCameraCommand(point, zoom) else it.cameraCommand
            )
        }
    }

    fun consumeSharedLocation(point: GeoPoint, label: String) {
        selectPin(point, label.ifBlank { "Shared Pin" }, moveCamera = true, zoom = 15.0)
        _effects.tryEmit(MapUiEffect.Toast("Loaded shared location: ${label.ifBlank { "Shared Pin" }}"))
    }

    fun updateSearchQuery(q: String) {
        _uiState.update { it.copy(searchQuery = q, searchError = null) }
    }

    fun clearSearch() {
        _uiState.update { it.copy(searchQuery = "", searchResults = emptyList(), searchError = null, isSearching = false) }
    }

    fun executeSearch() {
        val q = _uiState.value.searchQuery.trim()
        if (q.isEmpty()) return
        val direct = CoordinateParser.parse(q)
        if (direct != null) {
            selectPin(direct, CoordinateParser.formatDecimal(direct, 5), moveCamera = true, zoom = 15.0)
            _uiState.update { it.copy(searchResults = emptyList(), searchError = null) }
            return
        }
        if (q.length < 2) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSearching = true, searchError = null) }
            val s = settingsStore.current()
            val res = geocodingProvider.search(
                query = q,
                limit = 8,
                customBaseUrl = s.customGeocoderUrl,
                usePhoton = s.usePhotonGeocoder
            )
            res.onSuccess { list ->
                _uiState.update {
                    it.copy(
                        isSearching = false,
                        searchResults = list,
                        searchError = if (list.isEmpty()) "No places found for \"$q\"" else null
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isSearching = false,
                        searchResults = emptyList(),
                        searchError = err.message ?: "Search failed"
                    )
                }
            }
        }
    }

    fun pickSearchResult(place: SearchPlace) {
        val pt = GeoPoint(place.lat, place.lng)
        selectPin(pt, place.shortName, moveCamera = true, zoom = 14.5)
        _uiState.update { it.copy(searchResults = emptyList(), searchQuery = place.shortName, searchError = null) }
    }

    fun resolveMapsLink(raw: String) {
        viewModelScope.launch {
            val resolved = mapsRedirectResolver.resolveAndParse(raw)
            if (resolved != null) {
                val lbl = resolved.label.ifBlank { CoordinateParser.formatDecimal(resolved.point, 5) }
                selectPin(resolved.point, lbl, moveCamera = true, zoom = 15.0)
                _effects.tryEmit(MapUiEffect.Toast("Extracted: $lbl"))
            } else {
                _effects.tryEmit(MapUiEffect.Toast("Could not parse coordinates from that link"))
            }
        }
    }

    /**
     * Initiates a teleport with optional safety confirmation dialog for large jumps or active cooldowns (#56).
     */
    fun requestTeleport(point: GeoPoint, label: String, sourceType: String, force: Boolean = false) {
        selectPin(point, label, moveCamera = false)
        viewModelScope.launch {
            val s = settingsStore.current()
            val telemetry = SpoofingStateHolder.telemetry.value
            val currentPin = telemetry.targetPin
            val dist = if (currentPin != null) GeoMath.haversineDistanceMeters(currentPin, point) else 0.0
            val cdRem = SpoofingStateHolder.cooldown.value?.remainingSeconds() ?: 0L

            if (!force && s.confirmLargeJumps && (cdRem > 0L || dist >= s.largeJumpThresholdMeters)) {
                _uiState.update {
                    it.copy(
                        pendingSafetyTeleport = PendingSafetyTeleport(
                            target = point,
                            label = label.ifBlank { CoordinateParser.formatDecimal(point, 5) },
                            sourceType = sourceType,
                            distanceMeters = dist,
                            cooldownRemainingSeconds = cdRem
                        )
                    )
                }
                return@launch
            }

            _uiState.update { it.copy(pendingSafetyTeleport = null) }
            val res = dispatcher.dispatch(SpoofCommand.Teleport(point.lat, point.lng, label, sourceType))
            if (!res.ok) _effects.tryEmit(MapUiEffect.Toast(res.message))
        }
    }

    fun dismissSafetyTeleport() {
        _uiState.update { it.copy(pendingSafetyTeleport = null) }
    }

    fun confirmSafetyTeleport() {
        val pending = _uiState.value.pendingSafetyTeleport ?: return
        requestTeleport(pending.target, pending.label, pending.sourceType, force = true)
    }

    fun startPatrolAroundSelected() {
        viewModelScope.launch {
            val st = _uiState.value
            val s = settingsStore.current()
            val radius = s.geofenceRadiusMeters.coerceAtLeast(50.0)
            val res = dispatcher.dispatch(
                SpoofCommand.StartPatrol(
                    centerLat = st.selectedPin.lat,
                    centerLng = st.selectedPin.lng,
                    radiusMeters = radius,
                    speedKmh = s.defaultSpeedKmh,
                    name = "Patrol (${st.selectedLabel})"
                )
            )
            _effects.tryEmit(MapUiEffect.Toast(if (res.ok) "Started Geofence Patrol (${GeoMath.formatDistance(radius)})" else res.message))
        }
    }

    fun walkToSelected() {
        val start = SpoofingStateHolder.telemetry.value.targetPin ?: return
        val dest = _uiState.value.selectedPin
        val destLabel = _uiState.value.selectedLabel
        viewModelScope.launch {
            val s = settingsStore.current()
            val pts = if (_uiState.value.snapToRoads) {
                routingProvider.snapRoute(
                    listOf(RoutePoint(start.lat, start.lng), RoutePoint(dest.lat, dest.lng)),
                    _uiState.value.routingProfile,
                    s.customOsrmUrl
                ).getOrElse { listOf(start, dest) }
                    .map { RoutePoint(it.lat, it.lng, it.alt) }
            } else {
                listOf(RoutePoint(start.lat, start.lng), RoutePoint(dest.lat, dest.lng))
            }
            val res = dispatcher.dispatch(
                SpoofCommand.StartRoutePoints("Move to $destLabel", pts, LoopMode.STOP, s.defaultSpeedKmh)
            )
            if (!res.ok) _effects.tryEmit(MapUiEffect.Toast(res.message))
        }
    }

    fun togglePauseResume(isPaused: Boolean) {
        viewModelScope.launch {
            dispatcher.dispatch(if (isPaused) SpoofCommand.Resume else SpoofCommand.Pause)
        }
    }

    fun stopRoute() {
        viewModelScope.launch { dispatcher.dispatch(SpoofCommand.StopRoute) }
    }

    fun killSwitch() {
        viewModelScope.launch {
            dispatcher.dispatch(SpoofCommand.Stop)
            _effects.tryEmit(MapUiEffect.Toast("Real GPS restored safely"))
        }
    }

    fun setSpeed(kmh: Double) {
        viewModelScope.launch { dispatcher.dispatch(SpoofCommand.SetSpeed(kmh)) }
    }

    fun scrubRoute(fraction: Double) {
        viewModelScope.launch { dispatcher.dispatch(SpoofCommand.ScrubRoute(fraction)) }
    }

    fun toggleJoystick(show: Boolean) {
        viewModelScope.launch { dispatcher.dispatch(SpoofCommand.ToggleJoystick(show)) }
    }

    fun toggleHud(show: Boolean) {
        viewModelScope.launch { dispatcher.dispatch(SpoofCommand.ToggleHud(show)) }
    }

    fun applyProfile(profile: ProfileEntity) {
        viewModelScope.launch {
            settingsStore.applyProfile(profile)
            _effects.tryEmit(MapUiEffect.Toast("${profile.name}: ${profile.subtitle.ifBlank { "Applied" }}"))
        }
    }

    // --- Interactive Route Editor with Undo/Redo/Reorder/Delete/Reverse/Per-Waypoint Pauses (#49) ---
    fun toggleRouteBuilderMode() {
        _uiState.update { it.copy(routeBuilderMode = !it.routeBuilderMode) }
    }

    fun addWaypoint(pt: GeoPoint) {
        mutateWaypoints { it + RoutePoint(pt.lat, pt.lng, pt.alt) }
    }

    fun insertWaypointAt(insertIndex: Int, pt: GeoPoint) {
        mutateWaypoints { list ->
            val idx = insertIndex.coerceIn(0, list.size)
            list.toMutableList().apply { add(idx, RoutePoint(pt.lat, pt.lng, pt.alt)) }
        }
    }

    fun beginWaypointDrag(index: Int) {
        val current = _uiState.value.waypoints
        if (index !in current.indices) return
        dragInitialWaypoints = current
        dragMoved = false
    }

    fun updateWaypointDrag(index: Int, newPoint: GeoPoint) {
        val current = _uiState.value.waypoints
        if (index !in current.indices) return
        dragMoved = true
        val updated = current.toMutableList().apply {
            this[index] = this[index].copy(lat = newPoint.lat, lng = newPoint.lng)
        }
        _uiState.update { it.copy(waypoints = updated) }
        rebuildPreviewRoute(updated, debounceMs = 250L)
    }

    fun endWaypointDrag() {
        val snapshot = dragInitialWaypoints
        val moved = dragMoved
        dragInitialWaypoints = null
        dragMoved = false
        if (snapshot != null && moved) {
            _uiState.update {
                it.copy(
                    undoStack = (it.undoStack + listOf(snapshot)).takeLast(30),
                    redoStack = emptyList()
                )
            }
            rebuildPreviewRoute(_uiState.value.waypoints, debounceMs = 0L)
        }
    }

    fun deleteWaypoint(index: Int) {
        mutateWaypoints { list ->
            if (index in list.indices) list.toMutableList().apply { removeAt(index) } else list
        }
    }

    fun moveWaypoint(fromIndex: Int, toIndex: Int) {
        mutateWaypoints { list ->
            if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) return@mutateWaypoints list
            list.toMutableList().apply {
                val item = removeAt(fromIndex)
                add(toIndex, item)
            }
        }
    }

    fun reverseWaypoints() {
        mutateWaypoints { it.reversed() }
    }

    fun updateWaypointMeta(index: Int, name: String, pauseSeconds: Double, speedKmhOverride: Double?) {
        mutateWaypoints { list ->
            if (index !in list.indices) list
            else list.toMutableList().apply {
                this[index] = this[index].copy(
                    name = name.trim(),
                    pauseSeconds = pauseSeconds.coerceIn(0.0, 600.0),
                    speedKmhOverride = speedKmhOverride?.takeIf { it.isFinite() && it > 0.0 }?.coerceIn(0.5, 250.0)
                )
            }
        }
    }

    fun undoWaypoint() {
        val st = _uiState.value
        val prev = st.undoStack.lastOrNull() ?: return
        _uiState.update {
            it.copy(
                waypoints = prev,
                undoStack = it.undoStack.dropLast(1),
                redoStack = it.redoStack + listOf(it.waypoints)
            )
        }
        rebuildPreviewRoute(prev)
    }

    fun redoWaypoint() {
        val st = _uiState.value
        val next = st.redoStack.lastOrNull() ?: return
        _uiState.update {
            it.copy(
                waypoints = next,
                redoStack = it.redoStack.dropLast(1),
                undoStack = it.undoStack + listOf(it.waypoints)
            )
        }
        rebuildPreviewRoute(next)
    }

    fun clearWaypoints() {
        val st = _uiState.value
        snapJob?.cancel()
        _uiState.update {
            it.copy(
                waypoints = emptyList(),
                snappedRoute = emptyList(),
                editingRouteId = null,
                editingRouteName = "My Route",
                undoStack = if (st.waypoints.isNotEmpty()) it.undoStack + listOf(st.waypoints) else it.undoStack,
                redoStack = emptyList()
            )
        }
    }

    fun setSnapToRoads(enabled: Boolean) {
        _uiState.update { it.copy(snapToRoads = enabled) }
        rebuildPreviewRoute(_uiState.value.waypoints)
    }

    fun setRoutingProfile(profile: RoutingProfile) {
        _uiState.update { it.copy(routingProfile = profile) }
        rebuildPreviewRoute(_uiState.value.waypoints)
    }

    fun setLoopMode(mode: LoopMode) {
        _uiState.update { it.copy(loopMode = mode) }
    }

    fun loadSavedRouteForEditing(routeId: Long) {
        viewModelScope.launch {
            val route = routesRepository.getById(routeId) ?: return@launch
            val rawWps = routesRepository.decodeRawPoints(route.waypointsJson)
                .ifEmpty { routesRepository.decodeRoutePoints(route) }
            val mode = runCatching { LoopMode.valueOf(route.loopMode) }.getOrDefault(LoopMode.STOP)
            val profile = runCatching { RoutingProfile.valueOf(route.routingProfile) }.getOrDefault(RoutingProfile.FOOT)
            _uiState.update {
                it.copy(
                    routeBuilderMode = true,
                    editingRouteId = route.id,
                    editingRouteName = route.name,
                    waypoints = rawWps,
                    undoStack = emptyList(),
                    redoStack = emptyList(),
                    loopMode = mode,
                    routingProfile = profile,
                    snapToRoads = route.snapToRoads,
                    cameraCommand = rawWps.firstOrNull()?.let { p -> MapCameraCommand(p.toGeoPoint(), 14.0) }
                )
            }
            rebuildPreviewRoute(rawWps)
            _effects.tryEmit(MapUiEffect.Toast("Editing '${route.name}'"))
        }
    }

    fun playBuiltRoute() {
        val st = _uiState.value
        val pts: List<RoutePoint> = if (st.snapToRoads && st.snappedRoute.size >= 2) {
            mergeWaypointMetaOntoSnapped(st.waypoints, st.snappedRoute)
        } else {
            st.waypoints
        }
        if (pts.size < 2) return
        viewModelScope.launch {
            val s = settingsStore.current()
            val res = dispatcher.dispatch(
                SpoofCommand.StartRoutePoints(st.editingRouteName.ifBlank { "Custom Route" }, pts, st.loopMode, s.defaultSpeedKmh)
            )
            if (!res.ok) _effects.tryEmit(MapUiEffect.Toast(res.message))
        }
    }

    fun saveBuiltRoute(name: String) {
        val st = _uiState.value
        if (st.waypoints.size < 2) return
        val snappedPts = if (st.snapToRoads && st.snappedRoute.size >= 2) {
            mergeWaypointMetaOntoSnapped(st.waypoints, st.snappedRoute)
        } else {
            st.waypoints
        }
        var totalDist = 0.0
        for (i in 1 until snappedPts.size) {
            totalDist += GeoMath.haversineDistanceMeters(snappedPts[i - 1].toGeoPoint(), snappedPts[i].toGeoPoint())
        }
        viewModelScope.launch {
            val s = settingsStore.current()
            val entity = SavedRouteEntity(
                id = st.editingRouteId ?: 0L,
                name = name.ifBlank { "Saved Route" },
                waypointsJson = routesRepository.encodeRoutePoints(st.waypoints),
                snappedPointsJson = routesRepository.encodeRoutePoints(snappedPts),
                totalDistanceMeters = totalDist,
                defaultSpeedKmh = s.defaultSpeedKmh,
                loopMode = st.loopMode.name,
                routingProfile = st.routingProfile.name,
                snapToRoads = st.snapToRoads
            )
            if (st.editingRouteId != null) {
                routesRepository.update(entity)
            } else {
                routesRepository.insert(entity)
            }
            _uiState.update { it.copy(editingRouteName = entity.name) }
            _effects.tryEmit(MapUiEffect.Toast("Route saved!"))
        }
    }

    fun saveFavorite(name: String, folderId: Long?, colorHex: String, tagsCsv: String, notes: String = "") {
        val pin = _uiState.value.selectedPin
        viewModelScope.launch {
            favoritesRepository.insert(
                FavoriteEntity(
                    name = name.ifBlank { "Saved Pin" },
                    lat = pin.lat,
                    lng = pin.lng,
                    alt = pin.alt,
                    folderId = folderId,
                    colorHex = colorHex,
                    tagsCsv = tagsCsv,
                    notes = notes
                )
            )
            _effects.tryEmit(MapUiEffect.Toast("Saved '$name' to favorites"))
        }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch { settingsStore.update(transform) }
    }

    private fun mutateWaypoints(transform: (List<RoutePoint>) -> List<RoutePoint>) {
        val current = _uiState.value.waypoints
        val updated = transform(current)
        if (updated == current) return
        _uiState.update {
            it.copy(
                waypoints = updated,
                undoStack = (it.undoStack + listOf(current)).takeLast(30),
                redoStack = emptyList()
            )
        }
        rebuildPreviewRoute(updated)
    }

    /** Fix #30: always cancels any in-flight OSRM request before launching a new one. */
    private fun rebuildPreviewRoute(newWaypoints: List<RoutePoint>, debounceMs: Long = 0L) {
        snapJob?.cancel()
        if (newWaypoints.size < 2) {
            _uiState.update { it.copy(snappedRoute = emptyList(), isBuildingRoute = false) }
            return
        }
        if (!_uiState.value.snapToRoads) {
            _uiState.update { it.copy(snappedRoute = newWaypoints.map { p -> p.toGeoPoint() }, isBuildingRoute = false) }
            return
        }
        snapJob = viewModelScope.launch {
            if (debounceMs > 0L) {
                kotlinx.coroutines.delay(debounceMs)
            }
            _uiState.update { it.copy(isBuildingRoute = true) }
            val s = settingsStore.current()
            val res = routingProvider.snapRoute(newWaypoints, _uiState.value.routingProfile, s.customOsrmUrl)
            _uiState.update {
                it.copy(
                    snappedRoute = res.getOrElse { newWaypoints.map { p -> p.toGeoPoint() } },
                    isBuildingRoute = false
                )
            }
        }
    }

    private fun mergeWaypointMetaOntoSnapped(waypoints: List<RoutePoint>, snapped: List<GeoPoint>): List<RoutePoint> {
        val out = snapped.map { RoutePoint(it.lat, it.lng, it.alt) }.toMutableList()
        waypoints.filter { it.pauseSeconds > 0.0 || it.name.isNotBlank() || it.speedKmhOverride != null }.forEach { wp ->
            val nearestIdx = out.indices.minByOrNull { idx ->
                GeoMath.haversineDistanceMeters(out[idx].toGeoPoint(), wp.toGeoPoint())
            } ?: return@forEach
            out[nearestIdx] = out[nearestIdx].copy(
                name = wp.name,
                pauseSeconds = wp.pauseSeconds,
                speedKmhOverride = wp.speedKmhOverride
            )
        }
        return out
    }

    fun estimateTravelTimes(distanceMeters: Double) = CooldownCalculator.estimateTravelTimes(distanceMeters)
}
