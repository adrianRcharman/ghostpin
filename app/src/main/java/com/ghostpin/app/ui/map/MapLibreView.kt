package com.ghostpin.app.ui.map

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.PointF
import android.view.MotionEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ghostpin.app.data.db.FavoriteEntity
import com.ghostpin.app.data.db.HistoryEntity
import com.ghostpin.app.data.remote.MapStyles
import com.ghostpin.app.domain.math.GeoJsonBuilder
import com.ghostpin.app.domain.math.GeoMath
import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.MapLayerType
import com.ghostpin.app.domain.model.RoutePoint
import kotlin.math.hypot
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleOpacity
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.fillColor
import org.maplibre.android.style.layers.PropertyFactory.fillOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineDasharray
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.sources.GeoJsonSource

private const val SRC_GEOFENCE = "ghostpin-src-geofence"
private const val SRC_HISTORY_LINE = "ghostpin-src-history-line"
private const val SRC_HISTORY_POINTS = "ghostpin-src-history-points"
private const val SRC_ROUTE = "ghostpin-src-route"
private const val SRC_WAYPOINTS = "ghostpin-src-waypoints"
private const val SRC_FAVORITES = "ghostpin-src-favorites"
private const val SRC_ACTIVE_PIN = "ghostpin-src-active-pin"
private const val SRC_SELECTED_PIN = "ghostpin-src-selected-pin"

private const val LYR_GEOFENCE_FILL = "ghostpin-lyr-geofence-fill"
private const val LYR_GEOFENCE_LINE = "ghostpin-lyr-geofence-line"
private const val LYR_HISTORY_LINE = "ghostpin-lyr-history-line"
private const val LYR_HISTORY_POINTS = "ghostpin-lyr-history-points"
private const val LYR_ROUTE_LINE = "ghostpin-lyr-route-line"
private const val LYR_WAYPOINTS = "ghostpin-lyr-waypoints"
private const val LYR_FAVORITES = "ghostpin-lyr-favorites"
private const val LYR_SELECTED_PIN = "ghostpin-lyr-selected-pin"
private const val LYR_ACTIVE_PIN_HALO = "ghostpin-lyr-active-halo"
private const val LYR_ACTIVE_PIN = "ghostpin-lyr-active-pin"

data class MapCameraCommand(
    val point: GeoPoint,
    val zoom: Double = 14.0,
    val id: Long = System.nanoTime()
)

class MapController {
    internal var map: MapLibreMap? = null

    fun currentBounds(): LatLngBounds? = runCatching {
        map?.projection?.visibleRegion?.latLngBounds
    }.getOrNull()

    fun currentZoom(): Double = map?.cameraPosition?.zoom ?: 13.0

    fun moveTo(point: GeoPoint, zoom: Double = 14.0) {
        map?.animateCamera(
            CameraUpdateFactory.newLatLngZoom(LatLng(point.lat, point.lng), zoom),
            550
        )
    }
}

@Composable
fun GhostPinMapView(
    modifier: Modifier = Modifier,
    layerType: MapLayerType,
    customStyleUri: String = "",
    selectedPin: GeoPoint?,
    activePin: GeoPoint?,
    geofenceRadiusMeters: Double,
    routePoints: List<GeoPoint>,
    waypoints: List<RoutePoint>,
    favorites: List<FavoriteEntity> = emptyList(),
    showFavorites: Boolean = false,
    history: List<HistoryEntity> = emptyList(),
    showHistoryTrail: Boolean = false,
    cameraCommand: MapCameraCommand?,
    controller: MapController,
    onMapTap: (GeoPoint) -> Unit,
    onMapLongPress: (GeoPoint) -> Unit,
    onFavoriteTap: (FavoriteEntity) -> Unit = {},
    routeEditorMode: Boolean = false,
    onWaypointDragStart: (Int) -> Unit = {},
    onWaypointDrag: (Int, GeoPoint) -> Unit = { _, _ -> },
    onWaypointDragEnd: () -> Unit = {},
    onInsertWaypointOnSegment: (Int, GeoPoint) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val currentOnTap by rememberUpdatedState(onMapTap)
    val currentOnLongPress by rememberUpdatedState(onMapLongPress)
    val currentOnFavoriteTap by rememberUpdatedState(onFavoriteTap)
    val currentRouteEditorMode by rememberUpdatedState(routeEditorMode)
    val currentOnWpDragStart by rememberUpdatedState(onWaypointDragStart)
    val currentOnWpDrag by rememberUpdatedState(onWaypointDrag)
    val currentOnWpDragEnd by rememberUpdatedState(onWaypointDragEnd)
    val currentOnInsertWp by rememberUpdatedState(onInsertWaypointOnSegment)
    val currentSelectedPin by rememberUpdatedState(selectedPin)
    val currentActivePin by rememberUpdatedState(activePin)
    val currentGeofence by rememberUpdatedState(geofenceRadiusMeters)
    val currentRoutePoints by rememberUpdatedState(routePoints)
    val currentWaypoints by rememberUpdatedState(waypoints)
    val currentFavorites by rememberUpdatedState(favorites)
    val currentShowFavorites by rememberUpdatedState(showFavorites)
    val currentHistory by rememberUpdatedState(history)
    val currentShowHistory by rememberUpdatedState(showHistoryTrail)

    val mapView = remember {
        MapView(context).apply { onCreate(null) }
    }

    var mapInstance by remember { mutableStateOf<MapLibreMap?>(null) }
    var loadedStyle by remember { mutableStateOf<Style?>(null) }
    var appliedStyleKey by remember { mutableStateOf<String?>(null) }

    // Fix #17: Single-shot onDestroy guard + proper onPause/onStop/onDestroy + clear controller.map
    DisposableEffect(lifecycleOwner, mapView) {
        var destroyed = false
        val safeDestroy = {
            if (!destroyed) {
                destroyed = true
                loadedStyle = null
                controller.map = null
                runCatching { mapView.onPause() }
                runCatching { mapView.onStop() }
                runCatching { mapView.onDestroy() }
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            if (destroyed) return@LifecycleEventObserver
            when (event) {
                Lifecycle.Event.ON_START -> runCatching { mapView.onStart() }
                Lifecycle.Event.ON_RESUME -> runCatching { mapView.onResume() }
                Lifecycle.Event.ON_PAUSE -> runCatching { mapView.onPause() }
                Lifecycle.Event.ON_STOP -> runCatching { mapView.onStop() }
                Lifecycle.Event.ON_DESTROY -> safeDestroy()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            safeDestroy()
        }
    }

    // Load or switch style when layerType or customStyleUri changes
    val styleKey = "${layerType.name}|${customStyleUri.trim()}"
    LaunchedEffect(mapInstance, styleKey) {
        val map = mapInstance ?: return@LaunchedEffect
        if (appliedStyleKey == styleKey && loadedStyle != null) return@LaunchedEffect
        // Fix #17: clear loadedStyle BEFORE setStyle so ticks never hit detached Style
        loadedStyle = null
        appliedStyleKey = styleKey
        map.setStyle(MapStyles.styleBuilderFor(layerType, customStyleUri)) { style ->
            installOverlays(style)
            loadedStyle = style
            syncOverlayData(
                style = style,
                selectedPin = currentSelectedPin,
                activePin = currentActivePin,
                geofenceRadiusMeters = currentGeofence,
                routePoints = currentRoutePoints,
                waypoints = currentWaypoints,
                favorites = currentFavorites,
                showFavorites = currentShowFavorites,
                history = currentHistory,
                showHistoryTrail = currentShowHistory
            )
        }
    }

    // Keep GeoJSON sources synced reactively
    LaunchedEffect(
        loadedStyle,
        selectedPin,
        activePin,
        geofenceRadiusMeters,
        routePoints,
        waypoints,
        favorites,
        showFavorites,
        history,
        showHistoryTrail
    ) {
        val style = loadedStyle ?: return@LaunchedEffect
        syncOverlayData(
            style = style,
            selectedPin = selectedPin,
            activePin = activePin,
            geofenceRadiusMeters = geofenceRadiusMeters,
            routePoints = routePoints,
            waypoints = waypoints,
            favorites = favorites,
            showFavorites = showFavorites,
            history = history,
            showHistoryTrail = showHistoryTrail
        )
    }

    // One-shot camera moves
    LaunchedEffect(mapInstance, cameraCommand?.id) {
        val cmd = cameraCommand ?: return@LaunchedEffect
        val map = mapInstance ?: return@LaunchedEffect
        map.animateCamera(
            CameraUpdateFactory.newLatLngZoom(LatLng(cmd.point.lat, cmd.point.lng), cmd.zoom),
            550
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    AndroidView(
        modifier = modifier,
        factory = {
            var draggingIdx = -1
            val density = context.resources.displayMetrics.density
            val dragHitRadiusPx = 32f * density
            val segmentHitRadiusPx = 22f * density

            mapView.setOnTouchListener { _, event ->
                val map = mapInstance ?: return@setOnTouchListener false
                if (!currentRouteEditorMode || currentWaypoints.isEmpty()) {
                    if (draggingIdx != -1) {
                        draggingIdx = -1
                        map.uiSettings.isScrollGesturesEnabled = true
                        currentOnWpDragEnd()
                    }
                    return@setOnTouchListener false
                }
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        val hit = currentWaypoints.indices.minByOrNull { idx ->
                            val wp = currentWaypoints[idx]
                            val sp = map.projection.toScreenLocation(LatLng(wp.lat, wp.lng))
                            hypot(event.x - sp.x, event.y - sp.y)
                        }
                        if (hit != null) {
                            val wp = currentWaypoints[hit]
                            val sp = map.projection.toScreenLocation(LatLng(wp.lat, wp.lng))
                            if (hypot(event.x - sp.x, event.y - sp.y) <= dragHitRadiusPx) {
                                draggingIdx = hit
                                map.uiSettings.isScrollGesturesEnabled = false
                                currentOnWpDragStart(hit)
                                return@setOnTouchListener true
                            }
                        }
                        false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (draggingIdx >= 0) {
                            val ll = map.projection.fromScreenLocation(PointF(event.x, event.y))
                            currentOnWpDrag(draggingIdx, GeoPoint(ll.latitude, ll.longitude))
                            true
                        } else {
                            false
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (draggingIdx >= 0) {
                            draggingIdx = -1
                            map.uiSettings.isScrollGesturesEnabled = true
                            currentOnWpDragEnd()
                            true
                        } else {
                            false
                        }
                    }
                    else -> false
                }
            }

            mapView.getMapAsync { map ->
                mapInstance = map
                controller.map = map
                map.uiSettings.isRotateGesturesEnabled = true
                map.uiSettings.isCompassEnabled = true
                map.uiSettings.isAttributionEnabled = true
                map.uiSettings.isLogoEnabled = false

                val initial = currentSelectedPin ?: currentActivePin ?: GeoPoint(37.7749, -122.4194)
                map.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(initial.lat, initial.lng), 13.0))

                map.addOnMapClickListener { latLng ->
                    val tapPoint = GeoPoint(latLng.latitude, latLng.longitude)
                    if (currentRouteEditorMode && currentWaypoints.size >= 2) {
                        val tapScreen = map.projection.toScreenLocation(latLng)
                        val nearExisting = currentWaypoints.any { wp ->
                            val sp = map.projection.toScreenLocation(LatLng(wp.lat, wp.lng))
                            hypot(tapScreen.x - sp.x, tapScreen.y - sp.y) <= dragHitRadiusPx
                        }
                        if (!nearExisting) {
                            val proj = GeoMath.nearestSegmentInsertion(tapPoint, currentWaypoints)
                            if (proj != null) {
                                val projScreen = map.projection.toScreenLocation(LatLng(proj.projectedPoint.lat, proj.projectedPoint.lng))
                                if (hypot(tapScreen.x - projScreen.x, tapScreen.y - projScreen.y) <= segmentHitRadiusPx) {
                                    currentOnInsertWp(proj.insertIndex, proj.projectedPoint)
                                    return@addOnMapClickListener true
                                }
                            }
                        }
                    }
                    if (currentShowFavorites) {
                        val screenPt = map.projection.toScreenLocation(latLng)
                        val hit = runCatching {
                            map.queryRenderedFeatures(screenPt, LYR_FAVORITES)
                        }.getOrDefault(emptyList()).firstOrNull()
                        val favId = hit?.getNumberProperty("id")?.toLong()
                        val fav = favId?.let { id -> currentFavorites.firstOrNull { it.id == id } }
                        if (fav != null) {
                            currentOnFavoriteTap(fav)
                            return@addOnMapClickListener true
                        }
                    }
                    currentOnTap(tapPoint)
                    true
                }
                map.addOnMapLongClickListener { latLng ->
                    currentOnLongPress(GeoPoint(latLng.latitude, latLng.longitude))
                    true
                }
            }
            mapView
        }
    )
}

private fun installOverlays(style: Style) {
    val empty = GeoJsonBuilder.EMPTY_FEATURE_COLLECTION

    listOf(
        SRC_GEOFENCE, SRC_HISTORY_LINE, SRC_HISTORY_POINTS,
        SRC_ROUTE, SRC_WAYPOINTS, SRC_FAVORITES, SRC_SELECTED_PIN, SRC_ACTIVE_PIN
    ).forEach { id ->
        if (style.getSource(id) == null) style.addSource(GeoJsonSource(id, empty))
    }

    if (style.getLayer(LYR_GEOFENCE_FILL) == null) {
        style.addLayer(
            FillLayer(LYR_GEOFENCE_FILL, SRC_GEOFENCE).withProperties(
                fillColor(Color.parseColor("#00D4AA")),
                fillOpacity(0.11f)
            )
        )
    }
    if (style.getLayer(LYR_GEOFENCE_LINE) == null) {
        style.addLayer(
            LineLayer(LYR_GEOFENCE_LINE, SRC_GEOFENCE).withProperties(
                lineColor(Color.parseColor("#00D4AA")),
                lineWidth(2.0f),
                lineOpacity(0.75f)
            )
        )
    }
    if (style.getLayer(LYR_HISTORY_LINE) == null) {
        style.addLayer(
            LineLayer(LYR_HISTORY_LINE, SRC_HISTORY_LINE).withProperties(
                lineColor(Color.parseColor("#A78BFA")),
                lineWidth(2.2f),
                lineOpacity(0.65f),
                lineDasharray(arrayOf(2.0f, 2.0f))
            )
        )
    }
    if (style.getLayer(LYR_HISTORY_POINTS) == null) {
        style.addLayer(
            CircleLayer(LYR_HISTORY_POINTS, SRC_HISTORY_POINTS).withProperties(
                circleRadius(4.0f),
                circleColor(Color.parseColor("#A78BFA")),
                circleOpacity(0.8f),
                circleStrokeWidth(1.0f),
                circleStrokeColor(Color.WHITE)
            )
        )
    }
    if (style.getLayer(LYR_ROUTE_LINE) == null) {
        style.addLayer(
            LineLayer(LYR_ROUTE_LINE, SRC_ROUTE).withProperties(
                lineColor(Color.parseColor("#38BDF8")),
                lineWidth(4.0f),
                lineCap(Property.LINE_CAP_ROUND),
                lineJoin(Property.LINE_JOIN_ROUND),
                lineOpacity(0.92f)
            )
        )
    }
    if (style.getLayer(LYR_FAVORITES) == null) {
        style.addLayer(
            CircleLayer(LYR_FAVORITES, SRC_FAVORITES).withProperties(
                circleRadius(7.0f),
                circleColor(Expression.get("color")),
                circleStrokeWidth(2.0f),
                circleStrokeColor(Color.WHITE)
            )
        )
    }
    if (style.getLayer(LYR_WAYPOINTS) == null) {
        style.addLayer(
            CircleLayer(LYR_WAYPOINTS, SRC_WAYPOINTS).withProperties(
                circleRadius(6.5f),
                circleColor(Color.parseColor("#FBBF24")),
                circleStrokeWidth(2.0f),
                circleStrokeColor(Color.parseColor("#0B1117"))
            )
        )
    }
    if (style.getLayer(LYR_SELECTED_PIN) == null) {
        style.addLayer(
            CircleLayer(LYR_SELECTED_PIN, SRC_SELECTED_PIN).withProperties(
                circleRadius(8.0f),
                circleColor(Color.parseColor("#38BDF8")),
                circleStrokeWidth(2.5f),
                circleStrokeColor(Color.WHITE)
            )
        )
    }
    if (style.getLayer(LYR_ACTIVE_PIN_HALO) == null) {
        style.addLayer(
            CircleLayer(LYR_ACTIVE_PIN_HALO, SRC_ACTIVE_PIN).withProperties(
                circleRadius(16.0f),
                circleColor(Color.parseColor("#3300D4AA"))
            )
        )
    }
    if (style.getLayer(LYR_ACTIVE_PIN) == null) {
        style.addLayer(
            CircleLayer(LYR_ACTIVE_PIN, SRC_ACTIVE_PIN).withProperties(
                circleRadius(8.5f),
                circleColor(Color.parseColor("#00F5C4")),
                circleStrokeWidth(3.0f),
                circleStrokeColor(Color.parseColor("#041612"))
            )
        )
    }
}

private fun syncOverlayData(
    style: Style,
    selectedPin: GeoPoint?,
    activePin: GeoPoint?,
    geofenceRadiusMeters: Double,
    routePoints: List<GeoPoint>,
    waypoints: List<RoutePoint>,
    favorites: List<FavoriteEntity>,
    showFavorites: Boolean,
    history: List<HistoryEntity>,
    showHistoryTrail: Boolean
) {
    if (!style.isFullyLoaded) return
    val ringCenter = activePin ?: selectedPin
    runCatching {
        style.getSourceAs<GeoJsonSource>(SRC_GEOFENCE)
            ?.setGeoJson(GeoJsonBuilder.circlePolygon(ringCenter, geofenceRadiusMeters))
        style.getSourceAs<GeoJsonSource>(SRC_ROUTE)
            ?.setGeoJson(GeoJsonBuilder.lineString(routePoints))
        style.getSourceAs<GeoJsonSource>(SRC_WAYPOINTS)
            ?.setGeoJson(GeoJsonBuilder.numberedWaypoints(waypoints))
        style.getSourceAs<GeoJsonSource>(SRC_FAVORITES)
            ?.setGeoJson(if (showFavorites) GeoJsonBuilder.favorites(favorites) else GeoJsonBuilder.EMPTY_FEATURE_COLLECTION)
        if (showHistoryTrail) {
            val (lineJson, ptsJson) = GeoJsonBuilder.historyTrail(history)
            style.getSourceAs<GeoJsonSource>(SRC_HISTORY_LINE)?.setGeoJson(lineJson)
            style.getSourceAs<GeoJsonSource>(SRC_HISTORY_POINTS)?.setGeoJson(ptsJson)
        } else {
            val empty = GeoJsonBuilder.EMPTY_FEATURE_COLLECTION
            style.getSourceAs<GeoJsonSource>(SRC_HISTORY_LINE)?.setGeoJson(empty)
            style.getSourceAs<GeoJsonSource>(SRC_HISTORY_POINTS)?.setGeoJson(empty)
        }
        style.getSourceAs<GeoJsonSource>(SRC_SELECTED_PIN)
            ?.setGeoJson(GeoJsonBuilder.point(selectedPin))
        style.getSourceAs<GeoJsonSource>(SRC_ACTIVE_PIN)
            ?.setGeoJson(GeoJsonBuilder.point(activePin))
    }
}
