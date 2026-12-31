package com.ghostpin.app.ui.map

import android.graphics.Color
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
import com.ghostpin.app.data.remote.MapStyles
import com.ghostpin.app.domain.math.GeoJsonBuilder
import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.MapLayerType
import com.ghostpin.app.domain.model.RoutePoint
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.fillColor
import org.maplibre.android.style.layers.PropertyFactory.fillOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.sources.GeoJsonSource

private const val SRC_GEOFENCE = "ghostpin-src-geofence"
private const val SRC_ROUTE = "ghostpin-src-route"
private const val SRC_WAYPOINTS = "ghostpin-src-waypoints"
private const val SRC_ACTIVE_PIN = "ghostpin-src-active-pin"
private const val SRC_SELECTED_PIN = "ghostpin-src-selected-pin"

private const val LYR_GEOFENCE_FILL = "ghostpin-lyr-geofence-fill"
private const val LYR_GEOFENCE_LINE = "ghostpin-lyr-geofence-line"
private const val LYR_ROUTE_LINE = "ghostpin-lyr-route-line"
private const val LYR_WAYPOINTS = "ghostpin-lyr-waypoints"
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
    selectedPin: GeoPoint?,
    activePin: GeoPoint?,
    geofenceRadiusMeters: Double,
    routePoints: List<GeoPoint>,
    waypoints: List<RoutePoint>,
    cameraCommand: MapCameraCommand?,
    controller: MapController,
    onMapTap: (GeoPoint) -> Unit,
    onMapLongPress: (GeoPoint) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnTap by rememberUpdatedState(onMapTap)
    val currentOnLongPress by rememberUpdatedState(onMapLongPress)

    val mapView = remember {
        MapView(context).apply { onCreate(null) }
    }

    var mapInstance by remember { mutableStateOf<MapLibreMap?>(null) }
    var loadedStyle by remember { mutableStateOf<Style?>(null) }
    var appliedLayer by remember { mutableStateOf<MapLayerType?>(null) }

    DisposableEffect(lifecycleOwner, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                Lifecycle.Event.ON_DESTROY -> mapView.onDestroy()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            mapView.onStop()
            mapView.onDestroy()
        }
    }

    // Load or switch style when layerType changes
    LaunchedEffect(mapInstance, layerType) {
        val map = mapInstance ?: return@LaunchedEffect
        if (appliedLayer == layerType && loadedStyle != null) return@LaunchedEffect
        appliedLayer = layerType
        map.setStyle(MapStyles.styleBuilderFor(layerType)) { style ->
            installOverlays(style)
            loadedStyle = style
            syncOverlayData(
                style = style,
                selectedPin = selectedPin,
                activePin = activePin,
                geofenceRadiusMeters = geofenceRadiusMeters,
                routePoints = routePoints,
                waypoints = waypoints
            )
        }
    }

    // Keep GeoJSON sources synced reactively
    LaunchedEffect(loadedStyle, selectedPin, activePin, geofenceRadiusMeters, routePoints, waypoints) {
        val style = loadedStyle ?: return@LaunchedEffect
        syncOverlayData(style, selectedPin, activePin, geofenceRadiusMeters, routePoints, waypoints)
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

    AndroidView(
        modifier = modifier,
        factory = {
            mapView.getMapAsync { map ->
                mapInstance = map
                controller.map = map
                map.uiSettings.isRotateGesturesEnabled = true
                map.uiSettings.isCompassEnabled = true
                map.uiSettings.isAttributionEnabled = true
                map.uiSettings.isLogoEnabled = false

                val initial = selectedPin ?: activePin ?: GeoPoint(37.7749, -122.4194)
                map.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(initial.lat, initial.lng), 13.0))

                map.addOnMapClickListener { latLng ->
                    currentOnTap(GeoPoint(latLng.latitude, latLng.longitude))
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
    val empty = GeoJsonBuilder.emptyFeatureCollection()

    if (style.getSource(SRC_GEOFENCE) == null) {
        style.addSource(GeoJsonSource(SRC_GEOFENCE, empty))
    }
    if (style.getSource(SRC_ROUTE) == null) {
        style.addSource(GeoJsonSource(SRC_ROUTE, empty))
    }
    if (style.getSource(SRC_WAYPOINTS) == null) {
        style.addSource(GeoJsonSource(SRC_WAYPOINTS, empty))
    }
    if (style.getSource(SRC_SELECTED_PIN) == null) {
        style.addSource(GeoJsonSource(SRC_SELECTED_PIN, empty))
    }
    if (style.getSource(SRC_ACTIVE_PIN) == null) {
        style.addSource(GeoJsonSource(SRC_ACTIVE_PIN, empty))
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
    waypoints: List<RoutePoint>
) {
    val ringCenter = activePin ?: selectedPin
    style.getSourceAs<GeoJsonSource>(SRC_GEOFENCE)
        ?.setGeoJson(GeoJsonBuilder.circlePolygon(ringCenter, geofenceRadiusMeters))
    style.getSourceAs<GeoJsonSource>(SRC_ROUTE)
        ?.setGeoJson(GeoJsonBuilder.lineString(routePoints))
    style.getSourceAs<GeoJsonSource>(SRC_WAYPOINTS)
        ?.setGeoJson(GeoJsonBuilder.numberedWaypoints(waypoints))
    style.getSourceAs<GeoJsonSource>(SRC_SELECTED_PIN)
        ?.setGeoJson(GeoJsonBuilder.point(selectedPin))
    style.getSourceAs<GeoJsonSource>(SRC_ACTIVE_PIN)
        ?.setGeoJson(GeoJsonBuilder.point(activePin))
}
