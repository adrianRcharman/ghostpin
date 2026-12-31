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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ghostpin.app.domain.math.GeoMath
import com.ghostpin.app.engine.RealGpsRecorder
import com.ghostpin.app.service.GpsRecorderForegroundService
import com.ghostpin.app.ui.screens.map.ElevationSparkline
import com.ghostpin.app.ui.viewmodel.RoutesUiEffect
import com.ghostpin.app.ui.viewmodel.RoutesViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import java.util.Locale

@Composable
fun RoutesScreen(
    onNavigateToMap: () -> Unit,
    viewModel: RoutesViewModel = koinViewModel(),
    gpsRecorder: RealGpsRecorder = koinInject()
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val routes by viewModel.routes.collectAsState()
    val recording by viewModel.recording.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val singlePointPrompt by viewModel.singlePointPrompt.collectAsState()

    // Fix #29: persist export target across configuration changes / SAF recreation
    var pendingExportRouteId by rememberSaveable { mutableStateOf<Long?>(null) }
    var pendingExportFormat by rememberSaveable { mutableStateOf("gpx") }

    LaunchedEffect(Unit) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is RoutesUiEffect.Toast -> Toast.makeText(context, effect.message, Toast.LENGTH_SHORT).show()
                RoutesUiEffect.NavigateToMap -> onNavigateToMap()
            }
        }
    }

    val importRouteLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    val fileName = uri.lastPathSegment.orEmpty()
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: error("Unable to read file")
                    fileName to bytes
                }
            }
            loaded.onSuccess { (name, bytes) -> viewModel.importRouteBytes(name, bytes) }
                .onFailure { Toast.makeText(context, "Import error: ${it.message}", Toast.LENGTH_LONG).show() }
        }
    }

    val exportRouteLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        val routeId = pendingExportRouteId ?: return@rememberLauncherForActivityResult
        val fmt = pendingExportFormat
        pendingExportRouteId = null
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val built = viewModel.buildExportContent(routeId, fmt) ?: return@launch
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(built.second) }
                }
            }
            res.onSuccess {
                Toast.makeText(context, "Exported ${built.first}.$fmt", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(context, "Export failed: ${it.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().statusBarsPadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Routes & Geo Files", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            OutlinedButton(onClick = { importRouteLauncher.launch(arrayOf("*/*")) }) {
                Icon(Icons.Default.FileUpload, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Import")
            }
        }

        // Playback physics toggles (#50, #53)
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Replay Original GPX Timestamps", style = MaterialTheme.typography.bodySmall)
                    Switch(checked = settings.gpxOriginalTimingReplay, onCheckedChange = viewModel::toggleOriginalTimingReplay)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Elevation-Aware Speed (slower uphill)", style = MaterialTheme.typography.bodySmall)
                    Switch(checked = settings.elevationSpeedModulation, onCheckedChange = viewModel::toggleElevationModulation)
                }
            }
        }

        // Real GPS Path Recorder Card (#12 — foreground service)
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Real GPS Path Recorder", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    if (recording.isRecording) {
                        "Recording live GPS in background… ${recording.points.size} pts • ${GeoMath.formatDistance(recording.totalDistanceMeters)}"
                    } else {
                        "Record a real walk/drive with screen off (foreground service), save timestamps, and export GPX/KML/GeoJSON."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!recording.isRecording) {
                        Button(onClick = {
                            GpsRecorderForegroundService.start(context).onFailure {
                                Toast.makeText(context, it.message ?: "Failed to start recorder", Toast.LENGTH_LONG).show()
                            }
                        }) {
                            Icon(Icons.Default.FiberManualRecord, contentDescription = null, tint = Color(0xFFFF5252))
                            Spacer(Modifier.width(6.dp))
                            Text("Start Recording")
                        }
                    } else {
                        Button(
                            onClick = {
                                val finished = gpsRecorder.stop()
                                GpsRecorderForegroundService.stop(context)
                                viewModel.saveFinishedRecording(finished)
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
                        "No saved routes yet. Use the Route Editor on the Map tab, import GPX/KML/KMZ/GeoJSON/TCX, or record a walk above.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(routes, key = { it.id }) { route ->
                    val decodedPts = remember(route.snappedPointsJson, route.waypointsJson) {
                        viewModel.decodePoints(route)
                    }
                    var exportMenuOpen by remember { mutableStateOf(false) }

                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(route.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        "${GeoMath.formatDistance(route.totalDistanceMeters)} • ${String.format(Locale.US, "%.1f", settings.speedUnit.fromKmh(route.defaultSpeedKmh))} ${settings.speedUnit.suffix} • ${route.loopMode}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Row {
                                    IconButton(onClick = { viewModel.playRoute(route) }) {
                                        Icon(Icons.Default.PlayArrow, contentDescription = "Play route", tint = MaterialTheme.colorScheme.primary)
                                    }
                                    IconButton(onClick = { viewModel.editRouteOnMap(route) }) {
                                        Icon(Icons.Default.Edit, contentDescription = "Edit on Map")
                                    }
                                    IconButton(onClick = { exportMenuOpen = true }) {
                                        Icon(Icons.Default.FileDownload, contentDescription = "Export route")
                                        DropdownMenu(expanded = exportMenuOpen, onDismissRequest = { exportMenuOpen = false }) {
                                            listOf("gpx" to "Export GPX", "kml" to "Export KML", "geojson" to "Export GeoJSON").forEach { (fmt, lbl) ->
                                                DropdownMenuItem(
                                                    text = { Text(lbl) },
                                                    onClick = {
                                                        exportMenuOpen = false
                                                        pendingExportRouteId = route.id
                                                        pendingExportFormat = fmt
                                                        exportRouteLauncher.launch("${route.name.replace(' ', '_')}.$fmt")
                                                    }
                                                )
                                            }
                                        }
                                    }
                                    IconButton(onClick = { viewModel.deleteRoute(route) }) {
                                        Icon(Icons.Default.Delete, contentDescription = "Delete route", tint = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                            if (decodedPts.size >= 2 && decodedPts.any { kotlin.math.abs(it.alt) > 0.1 }) {
                                Spacer(Modifier.height(6.dp))
                                ElevationSparkline(points = decodedPts, modifier = Modifier.fillMaxWidth().height(28.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    singlePointPrompt?.let { (name, pt) ->
        AlertDialog(
            onDismissRequest = viewModel::dismissSinglePointPrompt,
            title = { Text("Single Waypoint File") },
            text = {
                Text("'$name' contains only 1 coordinate (${String.format(Locale.US, "%.5f, %.5f", pt.lat, pt.lng)}). Routes require at least 2 points. Save it as a Favorite instead?")
            },
            confirmButton = {
                Button(onClick = viewModel::confirmSaveSinglePointAsFavorite) { Text("Save as Favorite") }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissSinglePointPrompt) { Text("Dismiss") }
            }
        )
    }
}
