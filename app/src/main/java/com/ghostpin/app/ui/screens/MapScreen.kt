package com.ghostpin.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.EditLocationAlt
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.NearMe
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ghostpin.app.GhostPinApp
import com.ghostpin.app.data.db.FavoriteEntity
import com.ghostpin.app.data.db.SavedRouteEntity
import com.ghostpin.app.data.prefs.AppSettings
import com.ghostpin.app.domain.math.CoordinateParser
import com.ghostpin.app.domain.math.GeoMath
import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.LoopMode
import com.ghostpin.app.domain.model.RoutePoint
import com.ghostpin.app.domain.model.RoutingProfile
import com.ghostpin.app.domain.model.SearchPlace
import com.ghostpin.app.domain.model.SpeedPreset
import com.ghostpin.app.domain.model.SpoofStatus
import com.ghostpin.app.domain.model.UseCasePreset
import com.ghostpin.app.engine.MockLocationChecker
import com.ghostpin.app.service.SpoofingForegroundService
import com.ghostpin.app.service.SpoofingStateHolder
import com.ghostpin.app.ui.map.GhostPinMapView
import com.ghostpin.app.ui.map.MapCameraCommand
import com.ghostpin.app.ui.map.MapController
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.util.Locale

@Composable
fun MapScreen(
    app: GhostPinApp,
    settings: AppSettings
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val telemetry by SpoofingStateHolder.telemetry.collectAsState()
    val cooldown by SpoofingStateHolder.cooldown.collectAsState()
    val travelEst by SpoofingStateHolder.lastTravelEstimate.collectAsState()
    val vpnMismatch by SpoofingStateHolder.vpnMismatch.collectAsState()
    val activeRoutePoints by SpoofingStateHolder.activeRoutePoints.collectAsState()
    val joystickVisible by SpoofingStateHolder.joystickVisible.collectAsState()
    val hudVisible by SpoofingStateHolder.hudVisible.collectAsState()
    val pendingShared by SpoofingStateHolder.pendingSharedLocation.collectAsState()
    val offlineRegions by app.offlineMapManager.regions.collectAsState()
    val offlineProgress by app.offlineMapManager.progress.collectAsState()
    val folders by app.database.folderDao().observeAll().collectAsState(initial = emptyList())

    val mapController = remember { MapController() }
    var selectedPin by remember { mutableStateOf(GeoPoint(settings.lastLat, settings.lastLng)) }
    var selectedLabel by remember { mutableStateOf(settings.lastName) }
    var cameraCommand by remember { mutableStateOf<MapCameraCommand?>(null) }

    // Search state
    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<SearchPlace>>(emptyList()) }
    var isSearching by remember { mutableStateOf(false) }

    // Route builder state
    var routeBuilderMode by remember { mutableStateOf(false) }
    var waypoints by remember { mutableStateOf<List<RoutePoint>>(emptyList()) }
    var snappedRoute by remember { mutableStateOf<List<GeoPoint>>(emptyList()) }
    var snapToRoads by remember { mutableStateOf(true) }
    var loopMode by remember { mutableStateOf(LoopMode.STOP) }
    var routingProfile by remember { mutableStateOf(RoutingProfile.FOOT) }
    var isBuildingRoute by remember { mutableStateOf(false) }
    var showSaveRouteDialog by remember { mutableStateOf(false) }

    // Dialog toggles
    var showManualDialog by remember { mutableStateOf(false) }
    var showLinkDialog by remember { mutableStateOf(false) }
    var showRandomDialog by remember { mutableStateOf(false) }
    var showGeofenceDialog by remember { mutableStateOf(false) }
    var showLayerDialog by remember { mutableStateOf(false) }
    var showOfflineDialog by remember { mutableStateOf(false) }
    var showSaveFavDialog by remember { mutableStateOf(false) }
    var showReadinessBanner by remember { mutableStateOf(!MockLocationChecker.isMockLocationEnabled(context)) }

    // Consume shared intents from Google Maps / geo: URIs
    LaunchedEffect(pendingShared) {
        val shared = pendingShared ?: return@LaunchedEffect
        selectedPin = shared.first
        selectedLabel = shared.second.ifBlank { "Shared Pin" }
        cameraCommand = MapCameraCommand(shared.first, 15.0)
        Toast.makeText(context, "Loaded shared location: $selectedLabel", Toast.LENGTH_SHORT).show()
        SpoofingStateHolder.consumeSharedLocation()
    }

    // Live countdown ticker for cooldown display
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
        snappedRoute.isNotEmpty() -> snappedRoute
        else -> waypoints.map { it.toGeoPoint() }
    }

    fun rebuildPreviewRoute(newWaypoints: List<RoutePoint>) {
        if (newWaypoints.size < 2) {
            snappedRoute = emptyList()
            return
        }
        if (!snapToRoads) {
            snappedRoute = newWaypoints.map { it.toGeoPoint() }
            return
        }
        scope.launch {
            isBuildingRoute = true
            val res = app.osrmRoutingClient.snapRoute(newWaypoints, routingProfile)
            snappedRoute = res.getOrElse { newWaypoints.map { p -> p.toGeoPoint() } }
            isBuildingRoute = false
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Fullscreen MapLibre Map
        GhostPinMapView(
            modifier = Modifier.fillMaxSize(),
            layerType = settings.mapLayer,
            selectedPin = selectedPin,
            activePin = telemetry.actualEmitted ?: telemetry.targetPin,
            geofenceRadiusMeters = settings.geofenceRadiusMeters,
            routePoints = displayedRoute,
            waypoints = waypoints,
            cameraCommand = cameraCommand,
            controller = mapController,
            onMapTap = { pt ->
                if (routeBuilderMode) {
                    val updated = waypoints + RoutePoint(pt.lat, pt.lng)
                    waypoints = updated
                    rebuildPreviewRoute(updated)
                } else {
                    selectedPin = pt
                    selectedLabel = CoordinateParser.formatDecimal(pt, 5)
                }
            },
            onMapLongPress = { pt ->
                selectedPin = pt
                selectedLabel = CoordinateParser.formatDecimal(pt, 5)
                SpoofingForegroundService.sendTeleport(context, pt.lat, pt.lng, selectedLabel, "MAP_HOLD")
                showReadinessBanner = !MockLocationChecker.isMockLocationEnabled(context)
            }
        )

        // TOP OVERLAY: Search Bar + Quick Preset Strip + Warning Banners
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Search Bar
            Surface(
                shape = RoundedCornerShape(16.dp),
                tonalElevation = 6.dp,
                shadowElevation = 6.dp,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search city, place, or paste coords...") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        Row {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = ""; searchResults = emptyList() }) {
                                    Icon(Icons.Default.Close, contentDescription = "Clear")
                                }
                            }
                            IconButton(onClick = {
                                val direct = CoordinateParser.parse(searchQuery)
                                if (direct != null) {
                                    selectedPin = direct
                                    selectedLabel = CoordinateParser.formatDecimal(direct, 5)
                                    cameraCommand = MapCameraCommand(direct, 15.0)
                                    searchResults = emptyList()
                                } else if (searchQuery.length >= 2) {
                                    scope.launch {
                                        isSearching = true
                                        searchResults = app.nominatimClient.search(searchQuery).getOrDefault(emptyList())
                                        isSearching = false
                                    }
                                }
                            }) {
                                Icon(Icons.Default.NearMe, contentDescription = "Go")
                            }
                        }
                    },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color.Transparent,
                        unfocusedBorderColor = Color.Transparent
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // Search Results Dropdown
            if (searchResults.isNotEmpty()) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f))
                ) {
                    LazyColumn(modifier = Modifier.height(minOf(searchResults.size * 56, 220).dp)) {
                        items(searchResults) { place ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        val pt = GeoPoint(place.lat, place.lng)
                                        selectedPin = pt
                                        selectedLabel = place.shortName
                                        cameraCommand = MapCameraCommand(pt, 14.5)
                                        searchResults = emptyList()
                                        searchQuery = place.shortName
                                    }
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                            ) {
                                Text(place.shortName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    place.displayName,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            // Use-case Quick Presets Strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                UseCasePreset.entries.forEach { preset ->
                    FilterChip(
                        selected = settings.activeUseCase == preset.name,
                        onClick = {
                            scope.launch { app.settingsRepository.applyUseCasePreset(preset) }
                            Toast.makeText(context, "${preset.label}: ${preset.subtitle}", Toast.LENGTH_SHORT).show()
                        },
                        label = { Text(preset.label, fontSize = 11.sp) }
                    )
                }
            }

            // Mock Location Not Selected Warning Banner
            if (showReadinessBanner || telemetry.lastError != null) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xEE7F1D1D)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Warning, contentDescription = null, tint = Color(0xFFFDE047), modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                telemetry.lastError ?: "Select GhostPin in Developer Options → Mock location app",
                                color = Color.White,
                                fontSize = 11.sp
                            )
                        }
                        TextButton(onClick = {
                            runCatching { context.startActivity(MockLocationChecker.developerOptionsIntent()) }
                            showReadinessBanner = false
                        }) {
                            Text("Fix", color = Color(0xFFFDE047))
                        }
                    }
                }
            }

            // VPN / IP Country Mismatch Warning Banner
            if (settings.vpnMismatchCheckEnabled && vpnMismatch.isMismatch) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xEE78350F)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Warning, contentDescription = null, tint = Color(0xFFFBBF24), modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "IP Mismatch: Public IP is ${vpnMismatch.ipCountryCode} (${vpnMismatch.ipCity}), spoof pin is ${vpnMismatch.spoofCountryCode}. Enable matching VPN!",
                            color = Color.White,
                            fontSize = 11.sp
                        )
                    }
                }
            }

            // Smart Cooldown & Real Travel-Time Pill
            val cdRem = cooldown?.remainingSeconds(nowMs) ?: 0L
            if (cdRem > 0L || (travelEst != null && (travelEst?.distanceMeters ?: 0.0) > 100.0)) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (cdRem > 0L) {
                            Text(
                                "Cooldown: ${GeoMath.formatDuration(cdRem)}",
                                color = Color(0xFFFBBF24),
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                        } else {
                            Text(
                                "Last Jump: ${GeoMath.formatDistance(travelEst?.distanceMeters ?: 0.0)}",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        travelEst?.let { est ->
                            Text(
                                "Drive ${GeoMath.formatDuration(est.driveSeconds)} • Fly ${GeoMath.formatDuration(est.flightSeconds)}",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        // RIGHT-SIDE FLOATING MAP TOOL BUTTONS
        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SmallFloatingActionButton(
                onClick = { showManualDialog = true },
                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
            ) { Icon(Icons.Default.EditLocationAlt, contentDescription = "Manual Lat/Lng") }

            SmallFloatingActionButton(
                onClick = { showLinkDialog = true },
                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
            ) { Icon(Icons.Default.Link, contentDescription = "Paste Maps Link") }

            SmallFloatingActionButton(
                onClick = { showRandomDialog = true },
                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
            ) { Icon(Icons.Default.Casino, contentDescription = "Random in Radius") }

            SmallFloatingActionButton(
                onClick = { showLayerDialog = true },
                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
            ) { Icon(Icons.Default.Layers, contentDescription = "Map Layers") }

            SmallFloatingActionButton(
                onClick = { showGeofenceDialog = true },
                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
            ) { Icon(Icons.Default.Radar, contentDescription = "Geofence Rings") }

            SmallFloatingActionButton(
                onClick = {
                    app.offlineMapManager.refreshRegions()
                    showOfflineDialog = true
                },
                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
            ) { Icon(Icons.Default.CloudDownload, contentDescription = "Offline Maps") }

            SmallFloatingActionButton(
                onClick = { showSaveFavDialog = true },
                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
            ) { Icon(Icons.Default.BookmarkAdd, contentDescription = "Save Favorite") }
        }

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
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Header: Active pin coords + live speed/bearing status
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            if (isActive) "LIVE • ${telemetry.pinName.ifBlank { selectedLabel }}" else selectedLabel,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                        )
                        val displayPt = telemetry.actualEmitted ?: selectedPin
                        Text(
                            "${CoordinateParser.formatDecimal(displayPt, 5)} • ±${String.format(Locale.US, "%.1f", telemetry.accuracyMeters)}m • ${telemetry.pollingRateMs}ms",
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    // Overlay Toggles: Joystick & Telemetry HUD & Route Mode
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        FilledTonalIconButton(
                            onClick = {
                                if (!MockLocationChecker.hasOverlayPermission(context)) {
                                    context.startActivity(MockLocationChecker.overlaySettingsIntent(context))
                                    Toast.makeText(context, "Grant Display over other apps permission", Toast.LENGTH_LONG).show()
                                } else {
                                    SpoofingForegroundService.sendToggleJoystick(context, !joystickVisible)
                                }
                            }
                        ) {
                            Icon(
                                Icons.Default.Gamepad,
                                contentDescription = "Joystick",
                                tint = if (joystickVisible) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        FilledTonalIconButton(
                            onClick = {
                                if (!MockLocationChecker.hasOverlayPermission(context)) {
                                    context.startActivity(MockLocationChecker.overlaySettingsIntent(context))
                                } else {
                                    SpoofingForegroundService.sendToggleHud(context, !hudVisible)
                                }
                            }
                        ) {
                            Icon(
                                Icons.Default.MonitorHeart,
                                contentDescription = "HUD",
                                tint = if (hudVisible) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        FilledTonalIconButton(
                            onClick = { routeBuilderMode = !routeBuilderMode }
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.AltRoute,
                                contentDescription = "Route Builder",
                                tint = if (routeBuilderMode) Color(0xFFFBBF24) else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // Route Builder Panel (Multi-waypoint + OSRM Snap + Loop + Save)
                if (routeBuilderMode) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "Route Builder (${waypoints.size} pins)${if (isBuildingRoute) " • Snapping..." else ""}",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = Color(0xFFFBBF24)
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("OSRM Roads", fontSize = 11.sp)
                                    Spacer(Modifier.width(4.dp))
                                    Switch(
                                        checked = snapToRoads,
                                        onCheckedChange = {
                                            snapToRoads = it
                                            rebuildPreviewRoute(waypoints)
                                        }
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                RoutingProfile.entries.forEach { prof ->
                                    FilterChip(
                                        selected = routingProfile == prof,
                                        onClick = {
                                            routingProfile = prof
                                            rebuildPreviewRoute(waypoints)
                                        },
                                        label = { Text(prof.label, fontSize = 11.sp) }
                                    )
                                }
                                LoopMode.entries.forEach { mode ->
                                    FilterChip(
                                        selected = loopMode == mode,
                                        onClick = { loopMode = mode },
                                        label = { Text(mode.label, fontSize = 11.sp) }
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Button(
                                    onClick = {
                                        val pts = if (snappedRoute.size >= 2) snappedRoute else waypoints.map { it.toGeoPoint() }
                                        if (pts.size >= 2) {
                                            SpoofingForegroundService.sendStartRoute(
                                                context,
                                                "Custom Route",
                                                pts,
                                                loopMode,
                                                settings.defaultSpeedKmh
                                            )
                                        }
                                    },
                                    enabled = waypoints.size >= 2,
                                    modifier = Modifier.weight(1f)
                                ) { Text("Play Route") }
                                OutlinedButton(
                                    onClick = { showSaveRouteDialog = true },
                                    enabled = waypoints.size >= 2
                                ) { Icon(Icons.Default.Save, contentDescription = "Save") }
                                OutlinedButton(
                                    onClick = { waypoints = emptyList(); snappedRoute = emptyList() }
                                ) { Text("Clear") }
                            }
                        }
                    }
                }

                // Active Route Timeline Scrubber
                if (isRoutePlaying) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                "Route Progress: ${(telemetry.routeProgressFraction * 100).toInt()}%${if (telemetry.routePausedAtIntersection) " (Intersection Stop)" else ""}",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.secondary
                            )
                            Text(
                                "Rem: ${GeoMath.formatDistance(telemetry.routeRemainingMeters)}",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Slider(
                            value = telemetry.routeProgressFraction.toFloat(),
                            onValueChange = { SpoofingForegroundService.sendScrubRoute(context, it.toDouble()) },
                            valueRange = 0f..1f
                        )
                    }
                }

                // Speed Presets + Live Slider
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf(SpeedPreset.WALK, SpeedPreset.JOG, SpeedPreset.BIKE, SpeedPreset.DRIVE).forEach { preset ->
                        FilterChip(
                            selected = kotlin.math.abs(settings.defaultSpeedKmh - preset.kmh) < 1.0,
                            onClick = {
                                scope.launch { app.settingsRepository.update { it.copy(defaultSpeedKmh = preset.kmh) } }
                                SpoofingForegroundService.sendSetSpeed(context, preset.kmh)
                            },
                            label = { Text(preset.label, fontSize = 11.sp) }
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    Text(
                        "${String.format(Locale.US, "%.1f", settings.speedUnit.fromKmh(settings.defaultSpeedKmh))} ${settings.speedUnit.suffix}",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold
                    )
                }
                Slider(
                    value = settings.defaultSpeedKmh.toFloat().coerceIn(1f, 140f),
                    onValueChange = { kmh ->
                        scope.launch { app.settingsRepository.update { it.copy(defaultSpeedKmh = kmh.toDouble()) } }
                        SpoofingForegroundService.sendSetSpeed(context, kmh.toDouble())
                    },
                    valueRange = 1f..140f
                )

                // Primary Action Row: Teleport/Start • Direct Walk • Pause/Resume • Kill Switch
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            SpoofingForegroundService.sendTeleport(
                                context,
                                selectedPin.lat,
                                selectedPin.lng,
                                selectedLabel,
                                "TELEPORT"
                            )
                            showReadinessBanner = !MockLocationChecker.isMockLocationEnabled(context)
                        },
                        modifier = Modifier.weight(1.4f)
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text(if (isActive) "Teleport" else "Start Spoof")
                    }

                    // Point-to-Point Direct Move from current spoofed pin to selectedPin
                    if (isActive && telemetry.targetPin != null &&
                        GeoMath.haversineDistanceMeters(telemetry.targetPin!!, selectedPin) > 20.0
                    ) {
                        FilledTonalButton(
                            onClick = {
                                val start = telemetry.targetPin!!
                                val dest = selectedPin
                                scope.launch {
                                    val pts = if (snapToRoads) {
                                        app.osrmRoutingClient.snapRoute(
                                            listOf(RoutePoint(start.lat, start.lng), RoutePoint(dest.lat, dest.lng)),
                                            routingProfile
                                        ).getOrElse { listOf(start, dest) }
                                    } else {
                                        listOf(start, dest)
                                    }
                                    SpoofingForegroundService.sendStartRoute(
                                        context,
                                        "Move to $selectedLabel",
                                        pts,
                                        LoopMode.STOP,
                                        settings.defaultSpeedKmh
                                    )
                                }
                            }
                        ) {
                            Text("Walk Here", fontSize = 11.sp)
                        }
                    }

                    if (isActive) {
                        FilledTonalIconButton(onClick = {
                            SpoofingForegroundService.sendAction(
                                context,
                                if (isPaused) SpoofingForegroundService.ACTION_RESUME else SpoofingForegroundService.ACTION_PAUSE
                            )
                        }) {
                            Icon(if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause, contentDescription = "Pause/Resume")
                        }

                        Button(
                            onClick = {
                                SpoofingForegroundService.sendAction(context, SpoofingForegroundService.ACTION_KILL_SWITCH)
                                Toast.makeText(context, "Real GPS restored safely", Toast.LENGTH_SHORT).show()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626))
                        ) {
                            Icon(Icons.Default.Stop, contentDescription = "Kill Switch")
                        }
                    }
                }
            }
        }
    }

    // DIALOGS
    if (showManualDialog) {
        ManualCoordDialog(
            currentPin = selectedPin,
            onDismiss = { showManualDialog = false },
            onApply = { pt, lbl ->
                selectedPin = pt
                selectedLabel = lbl.ifBlank { CoordinateParser.formatDecimal(pt, 5) }
                cameraCommand = MapCameraCommand(pt, 15.0)
                showManualDialog = false
            }
        )
    }

    if (showLinkDialog) {
        PasteMapsLinkDialog(
            onDismiss = { showLinkDialog = false },
            onResolve = { raw ->
                showLinkDialog = false
                scope.launch {
                    val resolved = app.mapsRedirectResolver.resolveAndParse(raw)
                    if (resolved != null) {
                        selectedPin = resolved.point
                        selectedLabel = resolved.label.ifBlank { CoordinateParser.formatDecimal(resolved.point, 5) }
                        cameraCommand = MapCameraCommand(resolved.point, 15.0)
                        Toast.makeText(context, "Extracted: $selectedLabel", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, "Could not parse coordinates from that link", Toast.LENGTH_LONG).show()
                    }
                }
            }
        )
    }

    if (showRandomDialog) {
        RandomRadiusDialog(
            center = selectedPin,
            onDismiss = { showRandomDialog = false },
            onGenerate = { pt, radius ->
                selectedPin = pt
                selectedLabel = "Random (${GeoMath.formatDistance(radius)})"
                cameraCommand = MapCameraCommand(pt, 14.0)
                showRandomDialog = false
            }
        )
    }

    if (showGeofenceDialog) {
        GeofenceDialog(
            currentRadius = settings.geofenceRadiusMeters,
            onDismiss = { showGeofenceDialog = false },
            onSelect = { r ->
                scope.launch { app.settingsRepository.update { it.copy(geofenceRadiusMeters = r) } }
                showGeofenceDialog = false
            }
        )
    }

    if (showLayerDialog) {
        LayerPickerDialog(
            current = settings.mapLayer,
            onDismiss = { showLayerDialog = false },
            onSelect = { l ->
                scope.launch { app.settingsRepository.update { it.copy(mapLayer = l) } }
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
                    app.offlineMapManager.downloadRegion(
                        name = name,
                        bounds = bounds,
                        minZoom = (zoom - 2.0).coerceAtLeast(8.0),
                        maxZoom = (zoom + 2.0).coerceAtMost(16.0),
                        pixelRatio = context.resources.displayMetrics.density,
                        layerType = settings.mapLayer
                    )
                }
            },
            onDeleteRegion = { app.offlineMapManager.deleteRegion(it) },
            onDismiss = { showOfflineDialog = false }
        )
    }

    if (showSaveFavDialog) {
        SaveFavoriteDialog(
            point = selectedPin,
            defaultName = selectedLabel,
            folderOptions = folders.map { it.id to it.name },
            onDismiss = { showSaveFavDialog = false },
            onSave = { name, folderId, colorHex, tagsCsv ->
                scope.launch {
                    app.database.favoriteDao().insert(
                        FavoriteEntity(
                            name = name,
                            lat = selectedPin.lat,
                            lng = selectedPin.lng,
                            alt = selectedPin.alt,
                            folderId = folderId,
                            colorHex = colorHex,
                            tagsCsv = tagsCsv
                        )
                    )
                    Toast.makeText(context, "Saved '$name' to favorites", Toast.LENGTH_SHORT).show()
                }
                showSaveFavDialog = false
            }
        )
    }

    if (showSaveRouteDialog) {
        var rName by remember { mutableStateOf("My Route") }
        AlertDialog(
            onDismissRequest = { showSaveRouteDialog = false },
            title = { Text("Save Route to Library") },
            text = {
                OutlinedTextField(
                    value = rName,
                    onValueChange = { rName = it },
                    label = { Text("Route Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    val pts = if (snappedRoute.size >= 2) snappedRoute else waypoints.map { it.toGeoPoint() }
                    var totalDist = 0.0
                    for (i in 1 until pts.size) totalDist += GeoMath.haversineDistanceMeters(pts[i - 1], pts[i])
                    scope.launch {
                        app.database.savedRouteDao().insert(
                            SavedRouteEntity(
                                name = rName.ifBlank { "Saved Route" },
                                waypointsJson = Json.encodeToString(ListSerializer(GeoPoint.serializer()), waypoints.map { it.toGeoPoint() }),
                                snappedPointsJson = Json.encodeToString(ListSerializer(GeoPoint.serializer()), pts),
                                totalDistanceMeters = totalDist,
                                defaultSpeedKmh = settings.defaultSpeedKmh,
                                loopMode = loopMode.name,
                                routingProfile = routingProfile.name,
                                snapToRoads = snapToRoads
                            )
                        )
                        Toast.makeText(context, "Route saved!", Toast.LENGTH_SHORT).show()
                    }
                    showSaveRouteDialog = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showSaveRouteDialog = false }) { Text("Cancel") } }
        )
    }
}
