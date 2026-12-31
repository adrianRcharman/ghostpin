package com.ghostpin.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ghostpin.app.R
import com.ghostpin.app.domain.math.CoordinateParser
import com.ghostpin.app.domain.math.GeoMath
import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.SpeedPreset
import com.ghostpin.app.domain.model.SpoofStatus
import com.ghostpin.app.engine.MockLocationChecker
import com.ghostpin.app.engine.OfflineMapManager
import com.ghostpin.app.engine.tiles.LocalTileServer
import com.ghostpin.app.service.SpoofingStateHolder
import com.ghostpin.app.ui.map.GhostPinMapView
import com.ghostpin.app.ui.map.MapController
import com.ghostpin.app.ui.screens.map.CooldownPill
import com.ghostpin.app.ui.screens.map.MapSearchBar
import com.ghostpin.app.ui.screens.map.MapToolRail
import com.ghostpin.app.ui.screens.map.ReadinessBanner
import com.ghostpin.app.ui.screens.map.RouteEditorSheet
import com.ghostpin.app.ui.screens.map.SafetyConfirmDialog
import com.ghostpin.app.ui.screens.map.VpnMismatchBanner
import com.ghostpin.app.ui.viewmodel.MapUiEffect
import com.ghostpin.app.ui.viewmodel.MapViewModel
import kotlinx.coroutines.delay
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import java.util.Locale
import kotlin.math.abs

@Composable
fun MapScreen(
    viewModel: MapViewModel = koinViewModel(),
    offlineMapManager: OfflineMapManager = koinInject(),
    localTileServer: LocalTileServer = koinInject()
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val uiState by viewModel.uiState.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val folders by viewModel.folders.collectAsState()
    val favorites by viewModel.favorites.collectAsState()
    val history by viewModel.history.collectAsState()
    val profiles by viewModel.profiles.collectAsState()

    val telemetry by SpoofingStateHolder.telemetry.collectAsState()
    val cooldown by SpoofingStateHolder.cooldown.collectAsState()
    val travelEst by SpoofingStateHolder.lastTravelEstimate.collectAsState()
    val vpnMismatch by SpoofingStateHolder.vpnMismatch.collectAsState()
    val activeRoutePoints by SpoofingStateHolder.activeRoutePoints.collectAsState()
    val joystickVisible by SpoofingStateHolder.joystickVisible.collectAsState()
    val hudVisible by SpoofingStateHolder.hudVisible.collectAsState()
    val pendingShared by SpoofingStateHolder.pendingSharedLocation.collectAsState()
    val pendingEditRouteId by SpoofingStateHolder.pendingEditRouteId.collectAsState()
    val offlineRegions by offlineMapManager.regions.collectAsState()
    val offlineProgress by offlineMapManager.progress.collectAsState()

    val mapController = remember { MapController() }

    // Dialog states
    var showManualDialog by remember { mutableStateOf(false) }
    var showLinkDialog by remember { mutableStateOf(false) }
    var showRandomDialog by remember { mutableStateOf(false) }
    var showGeofenceDialog by remember { mutableStateOf(false) }
    var showLayerDialog by remember { mutableStateOf(false) }
    var showOfflineDialog by remember { mutableStateOf(false) }
    var showSaveFavDialog by remember { mutableStateOf(false) }
    var showSaveRouteDialog by remember { mutableStateOf(false) }
    var showReadinessBanner by remember { mutableStateOf(!MockLocationChecker.isMockLocationEnabled(context)) }

    // Local slider state so dragging never spams DataStore disk writes (#20)
    var speedSliderValue by remember(settings.defaultSpeedKmh) {
        mutableFloatStateOf(settings.defaultSpeedKmh.toFloat().coerceIn(1f, 140f))
    }

    // Collect one-shot UI effects
    LaunchedEffect(Unit) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is MapUiEffect.Toast -> Toast.makeText(context, effect.message, Toast.LENGTH_SHORT).show()
            }
        }
    }

    // Refresh readiness banner on ON_RESUME (#35)
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                showReadinessBanner = !MockLocationChecker.isMockLocationEnabled(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Consume shared intents & Edit-on-Map requests
    LaunchedEffect(pendingShared) {
        val shared = pendingShared ?: return@LaunchedEffect
        viewModel.consumeSharedLocation(shared.first, shared.second)
        SpoofingStateHolder.consumeSharedLocation()
    }
    LaunchedEffect(pendingEditRouteId) {
        val routeId = pendingEditRouteId ?: return@LaunchedEffect
        viewModel.loadSavedRouteForEditing(routeId)
        SpoofingStateHolder.consumeEditRouteId()
    }

    // Live cooldown countdown ticker
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(cooldown) {
        while (cooldown != null && cooldown!!.remainingSeconds(System.currentTimeMillis()) > 0L) {
            nowMs = System.currentTimeMillis()
            delay(1000L)
        }
    }

    val isActive = telemetry.status != SpoofStatus.IDLE
    val isPaused = telemetry.status == SpoofStatus.PAUSED || telemetry.status == SpoofStatus.ROUTE_PAUSED
    val isRoutePlaying = telemetry.status == SpoofStatus.ROUTE_PLAYING || telemetry.status == SpoofStatus.ROUTE_PAUSED
    val displayedRoute = when {
        activeRoutePoints.isNotEmpty() -> activeRoutePoints
        uiState.snappedRoute.isNotEmpty() -> uiState.snappedRoute
        else -> uiState.waypoints.map { it.toGeoPoint() }
    }

    var resolvedStyleUri by remember { mutableStateOf("") }
    LaunchedEffect(settings.customMapStyleUri) {
        val raw = settings.customMapStyleUri.trim()
        if (LocalTileServer.isSupportedArchive(raw)) {
            localTileServer.startForFile(raw)
                .onSuccess { resolvedStyleUri = it }
                .onFailure {
                    resolvedStyleUri = ""
                    Toast.makeText(context, "Local map error: ${it.message}", Toast.LENGTH_LONG).show()
                }
        } else {
            localTileServer.stop()
            resolvedStyleUri = raw
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        GhostPinMapView(
            modifier = Modifier.fillMaxSize(),
            layerType = settings.mapLayer,
            customStyleUri = resolvedStyleUri,
            selectedPin = uiState.selectedPin,
            activePin = telemetry.actualEmitted ?: telemetry.targetPin,
            geofenceRadiusMeters = settings.geofenceRadiusMeters,
            routePoints = displayedRoute,
            waypoints = uiState.waypoints,
            favorites = favorites,
            showFavorites = settings.showFavoritesOnMap,
            history = history,
            showHistoryTrail = settings.showHistoryTrailOnMap,
            cameraCommand = uiState.cameraCommand,
            controller = mapController,
            onMapTap = { pt ->
                if (uiState.routeBuilderMode) {
                    viewModel.addWaypoint(pt)
                } else {
                    viewModel.selectPin(pt)
                }
            },
            onMapLongPress = { pt ->
                viewModel.requestTeleport(pt, CoordinateParser.formatDecimal(pt, 5), "MAP_HOLD")
                showReadinessBanner = !MockLocationChecker.isMockLocationEnabled(context)
            },
            onFavoriteTap = { fav ->
                viewModel.selectPin(GeoPoint(fav.lat, fav.lng, fav.alt), fav.name, moveCamera = true, zoom = 15.0)
                Toast.makeText(context, "Selected favorite: ${fav.name}", Toast.LENGTH_SHORT).show()
            },
            routeEditorMode = uiState.routeBuilderMode,
            onWaypointDragStart = viewModel::beginWaypointDrag,
            onWaypointDrag = viewModel::updateWaypointDrag,
            onWaypointDragEnd = viewModel::endWaypointDrag,
            onInsertWaypointOnSegment = viewModel::insertWaypointAt
        )

        // TOP OVERLAY: Search Bar + Profile Strip + Warning Banners (edge-to-edge safe)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            MapSearchBar(
                query = uiState.searchQuery,
                isSearching = uiState.isSearching,
                errorText = uiState.searchError,
                results = uiState.searchResults,
                onQueryChange = viewModel::updateSearchQuery,
                onSearch = viewModel::executeSearch,
                onClear = viewModel::clearSearch,
                onPickResult = viewModel::pickSearchResult
            )

            // Custom Use-Case Profiles Strip (#54)
            if (profiles.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    profiles.forEach { profile ->
                        FilterChip(
                            selected = settings.activeUseCase.equals(profile.name, ignoreCase = true),
                            onClick = { viewModel.applyProfile(profile) },
                            label = { Text(profile.name, fontSize = 11.sp) }
                        )
                    }
                }
            }

            if (showReadinessBanner || telemetry.lastError != null) {
                ReadinessBanner(
                    message = telemetry.lastError ?: stringResource(R.string.map_readiness_default),
                    onFix = {
                        runCatching { context.startActivity(MockLocationChecker.developerOptionsIntent()) }
                            .onFailure { Toast.makeText(context, "Open Developer Options manually", Toast.LENGTH_SHORT).show() }
                    }
                )
            }

            if (settings.vpnMismatchCheckEnabled && vpnMismatch.isMismatch) {
                VpnMismatchBanner(vpnMismatch)
            }

            val cdRem = cooldown?.remainingSeconds(nowMs) ?: 0L
            if (cdRem > 0L || (travelEst != null && (travelEst?.distanceMeters ?: 0.0) > 100.0)) {
                CooldownPill(cdRem, travelEst)
            }
        }

        // RIGHT-SIDE FLOATING MAP TOOL RAIL
        MapToolRail(
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 10.dp),
            showFavoritesOnMap = settings.showFavoritesOnMap,
            showHistoryTrailOnMap = settings.showHistoryTrailOnMap,
            onManualCoords = { showManualDialog = true },
            onPasteLink = { showLinkDialog = true },
            onRandomInRadius = { showRandomDialog = true },
            onLayers = { showLayerDialog = true },
            onGeofence = { showGeofenceDialog = true },
            onPatrol = { viewModel.startPatrolAroundSelected() },
            onToggleFavoritesOverlay = {
                viewModel.updateSettings { it.copy(showFavoritesOnMap = !it.showFavoritesOnMap) }
            },
            onToggleHistoryTrail = {
                viewModel.updateSettings { it.copy(showHistoryTrailOnMap = !it.showHistoryTrailOnMap) }
            },
            onOfflineMaps = {
                offlineMapManager.refreshRegions()
                showOfflineDialog = true
            },
            onSaveFavorite = { showSaveFavDialog = true }
        )

        // BOTTOM CONTROL DOCK
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f)),
            elevation = CardDefaults.cardElevation(defaultElevation = 10.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            if (isActive) "LIVE • ${telemetry.pinName.ifBlank { uiState.selectedLabel }}" else uiState.selectedLabel,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                        )
                        val displayPt = telemetry.actualEmitted ?: uiState.selectedPin
                        Text(
                            "${CoordinateParser.formatDecimal(displayPt, 5)} • ±${String.format(Locale.US, "%.1f", telemetry.accuracyMeters)}m • ${telemetry.pollingRateMs}ms",
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        FilledTonalIconButton(
                            onClick = {
                                if (!MockLocationChecker.hasOverlayPermission(context)) {
                                    runCatching { context.startActivity(MockLocationChecker.overlaySettingsIntent(context)) }
                                        .onFailure { Toast.makeText(context, "Overlay settings unavailable on this device", Toast.LENGTH_SHORT).show() }
                                } else {
                                    viewModel.toggleJoystick(!joystickVisible)
                                }
                            }
                        ) {
                            Icon(
                                Icons.Default.Gamepad,
                                contentDescription = stringResource(R.string.map_toggle_joystick_cd),
                                tint = if (joystickVisible) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        FilledTonalIconButton(
                            onClick = {
                                if (!MockLocationChecker.hasOverlayPermission(context)) {
                                    runCatching { context.startActivity(MockLocationChecker.overlaySettingsIntent(context)) }
                                        .onFailure { Toast.makeText(context, "Overlay settings unavailable on this device", Toast.LENGTH_SHORT).show() }
                                } else {
                                    viewModel.toggleHud(!hudVisible)
                                }
                            }
                        ) {
                            Icon(
                                Icons.Default.MonitorHeart,
                                contentDescription = stringResource(R.string.map_toggle_hud_cd),
                                tint = if (hudVisible) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        FilledTonalIconButton(onClick = viewModel::toggleRouteBuilderMode) {
                            Icon(
                                Icons.AutoMirrored.Filled.AltRoute,
                                contentDescription = stringResource(R.string.map_toggle_route_editor_cd),
                                tint = if (uiState.routeBuilderMode) Color(0xFFFBBF24) else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                if (uiState.routeBuilderMode) {
                    RouteEditorSheet(
                        waypoints = uiState.waypoints,
                        snappedPoints = uiState.snappedRoute,
                        snapToRoads = uiState.snapToRoads,
                        routingProfile = uiState.routingProfile,
                        loopMode = uiState.loopMode,
                        isBuilding = uiState.isBuildingRoute,
                        canUndo = uiState.undoStack.isNotEmpty(),
                        canRedo = uiState.redoStack.isNotEmpty(),
                        defaultSpeedKmh = settings.defaultSpeedKmh,
                        onSnapToggle = viewModel::setSnapToRoads,
                        onProfileSelect = viewModel::setRoutingProfile,
                        onLoopSelect = viewModel::setLoopMode,
                        onUndo = viewModel::undoWaypoint,
                        onRedo = viewModel::redoWaypoint,
                        onReverse = viewModel::reverseWaypoints,
                        onMoveWaypoint = viewModel::moveWaypoint,
                        onDeleteWaypoint = viewModel::deleteWaypoint,
                        onUpdateWaypoint = viewModel::updateWaypointMeta,
                        onPlay = viewModel::playBuiltRoute,
                        onSave = { showSaveRouteDialog = true },
                        onClear = viewModel::clearWaypoints
                    )
                }

                // Active Route Timeline Scrubber + Stop Route button (#35)
                if (isRoutePlaying) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Progress: ${(telemetry.routeProgressFraction * 100).toInt()}%${if (telemetry.routePausedAtIntersection) " (Stop)" else ""}",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.secondary
                            )
                            Text(
                                "Rem: ${GeoMath.formatDistance(telemetry.routeRemainingMeters)}",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            TextButton(onClick = viewModel::stopRoute) {
                                Text(stringResource(R.string.action_stop_route), fontSize = 11.sp)
                            }
                        }
                        Slider(
                            value = telemetry.routeProgressFraction.toFloat(),
                            onValueChange = { viewModel.scrubRoute(it.toDouble()) },
                            valueRange = 0f..1f
                        )
                    }
                }

                // Speed Presets + Deferred Slider
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf(SpeedPreset.WALK, SpeedPreset.JOG, SpeedPreset.BIKE, SpeedPreset.DRIVE).forEach { preset ->
                        FilterChip(
                            selected = abs(speedSliderValue - preset.kmh) < 1.0,
                            onClick = {
                                speedSliderValue = preset.kmh.toFloat()
                                viewModel.setSpeed(preset.kmh)
                            },
                            label = { Text(preset.label, fontSize = 11.sp) }
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    Text(
                        "${String.format(Locale.US, "%.1f", settings.speedUnit.fromKmh(speedSliderValue.toDouble()))} ${settings.speedUnit.suffix}",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold
                    )
                }
                Slider(
                    value = speedSliderValue,
                    onValueChange = { speedSliderValue = it },
                    onValueChangeFinished = { viewModel.setSpeed(speedSliderValue.toDouble()) },
                    valueRange = 1f..140f
                )

                // Primary Action Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            viewModel.requestTeleport(uiState.selectedPin, uiState.selectedLabel, "TELEPORT")
                            showReadinessBanner = !MockLocationChecker.isMockLocationEnabled(context)
                        },
                        modifier = Modifier.weight(1.4f)
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text(if (isActive) stringResource(R.string.action_teleport) else stringResource(R.string.action_start_spoof))
                    }

                    val activeTarget = telemetry.targetPin
                    if (isActive && activeTarget != null &&
                        GeoMath.haversineDistanceMeters(activeTarget, uiState.selectedPin) > 20.0
                    ) {
                        FilledTonalButton(onClick = viewModel::walkToSelected) {
                            Text(stringResource(R.string.action_walk_here), fontSize = 11.sp)
                        }
                    }

                    if (isActive) {
                        FilledTonalIconButton(onClick = { viewModel.togglePauseResume(isPaused) }) {
                            Icon(
                                if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                                contentDescription = stringResource(if (isPaused) R.string.action_resume else R.string.action_pause)
                            )
                        }
                        Button(
                            onClick = viewModel::killSwitch,
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626))
                        ) {
                            Icon(Icons.Default.Stop, contentDescription = stringResource(R.string.map_emergency_stop_cd))
                        }
                    }
                }
            }
        }
    }

    // Dialogs
    uiState.pendingSafetyTeleport?.let { pending ->
        SafetyConfirmDialog(
            pending = pending,
            estimate = viewModel.estimateTravelTimes(pending.distanceMeters),
            onConfirm = viewModel::confirmSafetyTeleport,
            onDismiss = viewModel::dismissSafetyTeleport
        )
    }

    if (showManualDialog) {
        ManualCoordDialog(
            currentPin = uiState.selectedPin,
            onDismiss = { showManualDialog = false },
            onApply = { pt, lbl ->
                viewModel.selectPin(pt, lbl, moveCamera = true, zoom = 15.0)
                showManualDialog = false
            }
        )
    }
    if (showLinkDialog) {
        PasteMapsLinkDialog(
            onDismiss = { showLinkDialog = false },
            onResolve = { raw ->
                showLinkDialog = false
                viewModel.resolveMapsLink(raw)
            }
        )
    }
    if (showRandomDialog) {
        RandomRadiusDialog(
            center = uiState.selectedPin,
            onDismiss = { showRandomDialog = false },
            onGenerate = { pt, radius ->
                viewModel.selectPin(pt, "Random (${GeoMath.formatDistance(radius)})", moveCamera = true, zoom = 14.0)
                showRandomDialog = false
            }
        )
    }
    if (showGeofenceDialog) {
        GeofenceDialog(
            currentRadius = settings.geofenceRadiusMeters,
            onDismiss = { showGeofenceDialog = false },
            onSelect = { r ->
                viewModel.updateSettings { it.copy(geofenceRadiusMeters = r) }
                showGeofenceDialog = false
            }
        )
    }
    if (showLayerDialog) {
        LayerPickerDialog(
            current = settings.mapLayer,
            onDismiss = { showLayerDialog = false },
            onSelect = { l ->
                viewModel.updateSettings { it.copy(mapLayer = l) }
                showLayerDialog = false
            }
        )
    }
    if (showOfflineDialog) {
        OfflineMapsDialog(
            regions = offlineRegions,
            progress = offlineProgress,
            onDownloadCurrentView = { name ->
                val bounds = mapController.currentBounds()
                if (bounds == null) {
                    Toast.makeText(context, "Map still loading, try again", Toast.LENGTH_SHORT).show()
                } else {
                    val zoom = mapController.currentZoom()
                    offlineMapManager.downloadRegion(
                        name = name,
                        bounds = bounds,
                        minZoom = (zoom - 2.0).coerceAtLeast(8.0),
                        maxZoom = (zoom + 2.0).coerceAtMost(16.0),
                        pixelRatio = context.resources.displayMetrics.density,
                        layerType = settings.mapLayer
                    )
                }
            },
            onDeleteRegion = offlineMapManager::deleteRegion,
            onDismiss = { showOfflineDialog = false }
        )
    }
    if (showSaveFavDialog) {
        SaveFavoriteDialog(
            point = uiState.selectedPin,
            defaultName = uiState.selectedLabel,
            folderOptions = folders.map { it.id to it.name },
            onDismiss = { showSaveFavDialog = false },
            onSave = { name, folderId, colorHex, tagsCsv ->
                viewModel.saveFavorite(name, folderId, colorHex, tagsCsv)
                showSaveFavDialog = false
            }
        )
    }
    if (showSaveRouteDialog) {
        var rName by remember(uiState.editingRouteName) { mutableStateOf(uiState.editingRouteName) }
        AlertDialog(
            onDismissRequest = { showSaveRouteDialog = false },
            title = { Text(stringResource(if (uiState.editingRouteId != null) R.string.map_update_route_title else R.string.map_save_route_title)) },
            text = {
                OutlinedTextField(
                    value = rName,
                    onValueChange = { rName = it },
                    label = { Text(stringResource(R.string.map_route_name_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.saveBuiltRoute(rName)
                    showSaveRouteDialog = false
                }) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = { TextButton(onClick = { showSaveRouteDialog = false }) { Text(stringResource(R.string.action_cancel)) } }
        )
    }
}
