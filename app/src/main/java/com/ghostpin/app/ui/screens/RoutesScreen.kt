package com.ghostpin.app.ui.screens

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ghostpin.app.GhostPinApp
import com.ghostpin.app.data.db.SavedRouteEntity
import com.ghostpin.app.data.prefs.AppSettings
import com.ghostpin.app.domain.gpx.GpxCodec
import com.ghostpin.app.domain.math.GeoMath
import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.LoopMode
import com.ghostpin.app.domain.model.RoutePoint
import com.ghostpin.app.service.SpoofingForegroundService
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

@Composable
fun RoutesScreen(
    app: GhostPinApp,
    settings: AppSettings,
    onNavigateToMap: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val routes by app.database.savedRouteDao().observeAll().collectAsState(initial = emptyList())
    val recording by app.gpsRecorder.state.collectAsState()
    var pendingExportRoute by remember { mutableStateOf<SavedRouteEntity?>(null) }

    val importGpxLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val xml = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
            GpxCodec.parse(xml).getOrThrow()
        }.onSuccess { parsed ->
            val pts = parsed.points.map { it.toGeoPoint() }
            var totalDist = 0.0
            for (i in 1 until pts.size) totalDist += GeoMath.haversineDistanceMeters(pts[i - 1], pts[i])
            scope.launch {
                app.database.savedRouteDao().insert(
                    SavedRouteEntity(
                        name = parsed.name,
                        waypointsJson = Json.encodeToString(ListSerializer(GeoPoint.serializer()), pts),
                        snappedPointsJson = Json.encodeToString(ListSerializer(GeoPoint.serializer()), pts),
                        totalDistanceMeters = totalDist,
                        defaultSpeedKmh = settings.defaultSpeedKmh,
                        loopMode = LoopMode.STOP.name,
                        routingProfile = "FOOT",
                        snapToRoads = false
                    )
                )
            }
            Toast.makeText(context, "Imported '${parsed.name}' (${pts.size} points)", Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(context, "GPX import failed: ${it.message}", Toast.LENGTH_LONG).show()
        }
    }

    val exportGpxLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/gpx+xml")
    ) { uri ->
        val route = pendingExportRoute ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        val pts = runCatching {
            Json.decodeFromString(
                ListSerializer(GeoPoint.serializer()),
                route.snappedPointsJson.ifBlank { route.waypointsJson }
            )
        }.getOrDefault(emptyList())
        val xml = GpxCodec.export(route.name, pts.map { RoutePoint(it.lat, it.lng, it.alt) })
        runCatching {
            context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(xml) }
        }.onSuccess {
            Toast.makeText(context, "Exported ${route.name}.gpx", Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(context, "Export failed: ${it.message}", Toast.LENGTH_LONG).show()
        }
        pendingExportRoute = null
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Routes & GPX", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            OutlinedButton(onClick = { importGpxLauncher.launch(arrayOf("*/*")) }) {
                Icon(Icons.Default.FileUpload, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Import GPX")
            }
        }

        // Real GPS Path Recorder Card
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Real GPS Path Recorder", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    if (recording.isRecording) {
                        "Recording live GPS... ${recording.points.size} pts • ${GeoMath.formatDistance(recording.totalDistanceMeters)}"
                    } else {
                        "Record a real walk or drive using hardware GPS, then save it as a mock replay route or export to .gpx."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!recording.isRecording) {
                        Button(onClick = {
                            // Pause mock spoofing before reading real hardware GPS
                            SpoofingForegroundService.sendAction(context, SpoofingForegroundService.ACTION_KILL_SWITCH)
                            val res = app.gpsRecorder.start()
                            if (res.isFailure) {
                                Toast.makeText(context, res.exceptionOrNull()?.message ?: "Failed", Toast.LENGTH_LONG).show()
                            }
                        }) {
                            Icon(Icons.Default.FiberManualRecord, contentDescription = null, tint = Color(0xFFFF5252))
                            Spacer(Modifier.width(6.dp))
                            Text("Start Recording")
                        }
                    } else {
                        Button(
                            onClick = {
                                val finished = app.gpsRecorder.stop()
                                if (finished.points.size >= 2) {
                                    val pts = finished.points.map { it.toGeoPoint() }
                                    scope.launch {
                                        app.database.savedRouteDao().insert(
                                            SavedRouteEntity(
                                                name = "Recorded Walk (${GeoMath.formatDistance(finished.totalDistanceMeters)})",
                                                waypointsJson = Json.encodeToString(ListSerializer(GeoPoint.serializer()), pts),
                                                snappedPointsJson = Json.encodeToString(ListSerializer(GeoPoint.serializer()), pts),
                                                totalDistanceMeters = finished.totalDistanceMeters,
                                                defaultSpeedKmh = settings.defaultSpeedKmh,
                                                loopMode = LoopMode.STOP.name,
                                                routingProfile = "FOOT",
                                                snapToRoads = false
                                            )
                                        )
                                        Toast.makeText(context, "Saved recorded route!", Toast.LENGTH_SHORT).show()
                                    }
                                } else {
                                    Toast.makeText(context, "Need at least 2 GPS points to save", Toast.LENGTH_SHORT).show()
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626))
                        ) {
                            Icon(Icons.Default.Stop, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Stop & Save")
                        }
                    }
                }
            }
        }

        Text("Saved Route Library (${routes.size})", style = MaterialTheme.typography.titleMedium)

        if (routes.isEmpty()) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text(
                        "No saved routes yet. Use the Route Builder on the Map tab, import a .gpx file, or record a real walk above.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(routes, key = { it.id }) { route ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(route.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    "${GeoMath.formatDistance(route.totalDistanceMeters)} • ${String.format(java.util.Locale.US, "%.1f", settings.speedUnit.fromKmh(route.defaultSpeedKmh))} ${settings.speedUnit.suffix} • ${route.loopMode}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Row {
                                IconButton(onClick = {
                                    val pts = runCatching {
                                        Json.decodeFromString(
                                            ListSerializer(GeoPoint.serializer()),
                                            route.snappedPointsJson.ifBlank { route.waypointsJson }
                                        )
                                    }.getOrDefault(emptyList())
                                    val mode = runCatching { LoopMode.valueOf(route.loopMode) }.getOrDefault(LoopMode.STOP)
                                    if (pts.size >= 2) {
                                        SpoofingForegroundService.sendStartRoute(context, route.name, pts, mode, route.defaultSpeedKmh)
                                        onNavigateToMap()
                                    }
                                }) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = "Play", tint = MaterialTheme.colorScheme.primary)
                                }
                                IconButton(onClick = {
                                    pendingExportRoute = route
                                    exportGpxLauncher.launch("${route.name.replace(' ', '_')}.gpx")
                                }) {
                                    Icon(Icons.Default.FileDownload, contentDescription = "Export GPX")
                                }
                                IconButton(onClick = {
                                    scope.launch { app.database.savedRouteDao().delete(route) }
                                }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
