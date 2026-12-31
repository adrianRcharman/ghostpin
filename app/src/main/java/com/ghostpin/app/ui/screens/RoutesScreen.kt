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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ghostpin.app.R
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
    val playlists by viewModel.playlists.collectAsState()
    val recording by viewModel.recording.collectAsState()
    val sessionRecording by viewModel.sessionRecording.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val singlePointPrompt by viewModel.singlePointPrompt.collectAsState()
    val telemetry by com.ghostpin.app.service.SpoofingStateHolder.telemetry.collectAsState()

    var showPlaylistEditor by remember { mutableStateOf(false) }
    var editingPlaylist by remember { mutableStateOf<com.ghostpin.app.domain.ports.PlaylistWithSteps?>(null) }

    // Fix #29: persist export target across configuration changes / SAF recreation
    var pendingExportRouteId by rememberSaveable { mutableStateOf<Long?>(null) }
    var pendingExportFormat by rememberSaveable { mutableStateOf("gpx") }
    var pendingSessionExportFormat by rememberSaveable { mutableStateOf("gpx") }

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

    val exportSessionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        val fmt = pendingSessionExportFormat
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val built = viewModel.buildSessionExportContent(fmt) ?: return@launch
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
            Text(stringResource(R.string.routes_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            OutlinedButton(onClick = { importRouteLauncher.launch(arrayOf("*/*")) }) {
                Icon(Icons.Default.FileUpload, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.action_import))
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
                    Text(stringResource(R.string.routes_replay_timestamps), style = MaterialTheme.typography.bodySmall)
                    Switch(checked = settings.gpxOriginalTimingReplay, onCheckedChange = viewModel::toggleOriginalTimingReplay)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.routes_elevation_speed), style = MaterialTheme.typography.bodySmall)
                    Switch(checked = settings.elevationSpeedModulation, onCheckedChange = viewModel::toggleElevationModulation)
                }
            }
        }

        // Real GPS Path Recorder Card (#12 — foreground service)
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.routes_gps_recorder_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    if (recording.isRecording) {
                        "Recording live GPS in background… ${recording.points.size} pts • ${GeoMath.formatDistance(recording.totalDistanceMeters)}"
                    } else {
                        stringResource(R.string.routes_gps_recorder_idle)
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
                            Text(stringResource(R.string.routes_start_recording))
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
                            Text(stringResource(R.string.routes_stop_and_save))
                        }
                    }
                }
            }
        }

        // Spoofed Session QA Recorder Card (#69 — NMEA 0183 & GPX)
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.routes_qa_recorder_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                val qaFixText = pluralStringResource(R.plurals.plural_fixes, sessionRecording.fixCount, sessionRecording.fixCount)
                Text(
                    if (sessionRecording.isRecording) {
                        "Capturing… $qaFixText"
                    } else if (sessionRecording.hasRecordedFixes) {
                        "$qaFixText (GPX 1.1 / NMEA 0183)"
                    } else {
                        stringResource(R.string.routes_qa_recorder_idle)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (!sessionRecording.isRecording) {
                        Button(onClick = viewModel::startSpoofSessionRecording) {
                            Icon(Icons.Default.FiberManualRecord, contentDescription = null, tint = Color(0xFFFF5252))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.routes_record_fixes), fontSize = 11.sp)
                        }
                    } else {
                        Button(
                            onClick = viewModel::stopSpoofSessionRecording,
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626))
                        ) {
                            Icon(Icons.Default.Stop, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.action_stop), fontSize = 11.sp)
                        }
                    }
                    if (!sessionRecording.isRecording && sessionRecording.hasRecordedFixes) {
                        OutlinedButton(onClick = {
                            pendingSessionExportFormat = "gpx"
                            exportSessionLauncher.launch("ghostpin_qa_session.gpx")
                        }) { Text("GPX", fontSize = 11.sp) }
                        OutlinedButton(onClick = {
                            pendingSessionExportFormat = "nmea"
                            exportSessionLauncher.launch("ghostpin_qa_session.nmea")
                        }) { Text("NMEA", fontSize = 11.sp) }
                        OutlinedButton(onClick = viewModel::replayRecordedSession) {
                            Text(stringResource(R.string.routes_replay), fontSize = 11.sp)
                        }
                    }
                }
            }
        }

        // Playlists & Chained Itineraries (#70)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(stringResource(R.string.routes_playlists_title, playlists.size), style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (telemetry.activePlaylistStepCount > 0) {
                    OutlinedButton(onClick = viewModel::stopPlaylist) {
                        Text(stringResource(R.string.routes_stop_active), fontSize = 11.sp)
                    }
                }
                OutlinedButton(onClick = {
                    editingPlaylist = null
                    showPlaylistEditor = true
                }) {
                    Text(stringResource(R.string.routes_new_playlist), fontSize = 11.sp)
                }
            }
        }
        if (playlists.isNotEmpty()) {
            playlists.forEach { plWithSteps ->
                val pl = plWithSteps.playlist
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(pl.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text(
                                pluralStringResource(R.plurals.plural_steps, plWithSteps.steps.size, plWithSteps.steps.size) +
                                    (if (pl.loopPlaylist) " • Loop" else ""),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row {
                            IconButton(onClick = { viewModel.playPlaylist(pl.id) }) {
                                Icon(Icons.Default.PlayArrow, contentDescription = "Play playlist", tint = MaterialTheme.colorScheme.primary)
                            }
                            IconButton(onClick = {
                                editingPlaylist = plWithSteps
                                showPlaylistEditor = true
                            }) {
                                Icon(Icons.Default.Edit, contentDescription = "Edit playlist")
                            }
                            IconButton(onClick = { viewModel.deletePlaylist(pl) }) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete playlist", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }

        Text(stringResource(R.string.routes_library_title, routes.size), style = MaterialTheme.typography.titleMedium)

        if (routes.isEmpty()) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text(
                        stringResource(R.string.routes_library_empty),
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
            title = { Text(stringResource(R.string.routes_single_waypoint_title)) },
            text = {
                Text("'$name' contains only 1 coordinate (${String.format(Locale.US, "%.5f, %.5f", pt.lat, pt.lng)}). Routes require at least 2 points. Save it as a Favorite instead?")
            },
            confirmButton = {
                Button(onClick = viewModel::confirmSaveSinglePointAsFavorite) { Text(stringResource(R.string.routes_save_as_favorite)) }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissSinglePointPrompt) { Text(stringResource(R.string.routes_dismiss)) }
            }
        )
    }

    if (showPlaylistEditor) {
        PlaylistEditorDialog(
            initial = editingPlaylist,
            routes = routes,
            defaultLat = settings.lastLat,
            defaultLng = settings.lastLng,
            onSave = { pl, steps ->
                viewModel.savePlaylist(pl, steps)
                showPlaylistEditor = false
            },
            onDismiss = { showPlaylistEditor = false }
        )
    }
}

@Composable
private fun PlaylistEditorDialog(
    initial: com.ghostpin.app.domain.ports.PlaylistWithSteps?,
    routes: List<com.ghostpin.app.data.db.SavedRouteEntity>,
    defaultLat: Double,
    defaultLng: Double,
    onSave: (com.ghostpin.app.data.db.PlaylistEntity, List<com.ghostpin.app.data.db.PlaylistStepEntity>) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember(initial) { mutableStateOf(initial?.playlist?.name ?: "Daily Itinerary") }
    var loop by remember(initial) { mutableStateOf(initial?.playlist?.loopPlaylist ?: false) }
    var steps by remember(initial) {
        mutableStateOf(
            initial?.steps ?: listOf(
                com.ghostpin.app.data.db.PlaylistStepEntity(
                    playlistId = 0L,
                    stepOrder = 0,
                    stepType = "TELEPORT",
                    label = "Start Pin",
                    lat = defaultLat,
                    lng = defaultLng,
                    durationSeconds = 0L
                )
            )
        )
    }
    var newStepType by remember { mutableStateOf("WAIT") }
    var newStepDuration by remember { mutableStateOf("60") }
    var newStepRouteId by remember(routes) { mutableStateOf(routes.firstOrNull()?.id) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial != null) "Edit Playlist" else "New Playlist") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Playlist Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Loop Playlist", style = MaterialTheme.typography.bodySmall)
                    Switch(checked = loop, onCheckedChange = { loop = it })
                }
                Text("Steps (${steps.size})", style = MaterialTheme.typography.labelMedium)
                steps.forEachIndexed { idx, step ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        val routeName = step.routeId?.let { id -> routes.firstOrNull { it.id == id }?.name }
                        Text(
                            "${idx + 1}. ${step.stepType}" + (routeName?.let { ": $it" } ?: if (step.durationSeconds > 0) " (${step.durationSeconds}s)" else ""),
                            fontSize = 11.sp,
                            modifier = Modifier.weight(1f)
                        )
                        Row {
                            TextButton(
                                onClick = {
                                    if (idx > 0) {
                                        steps = steps.toMutableList().apply {
                                            val item = removeAt(idx)
                                            add(idx - 1, item)
                                        }
                                    }
                                },
                                enabled = idx > 0
                            ) { Text("↑", fontSize = 12.sp) }
                            TextButton(
                                onClick = {
                                    steps = steps.toMutableList().apply { removeAt(idx) }
                                }
                            ) { Text("✕", fontSize = 12.sp) }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf("TELEPORT", "ROUTE", "PATROL", "WAIT").forEach { t ->
                        androidx.compose.material3.FilterChip(
                            selected = newStepType == t,
                            onClick = { newStepType = t },
                            label = { Text(t.take(4), fontSize = 10.sp) }
                        )
                    }
                }
                if (newStepType != "ROUTE") {
                    androidx.compose.material3.OutlinedTextField(
                        value = newStepDuration,
                        onValueChange = { newStepDuration = it.filter(Char::isDigit).take(5) },
                        label = { Text("Duration (sec)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else if (routes.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        routes.take(3).forEach { rt ->
                            androidx.compose.material3.FilterChip(
                                selected = newStepRouteId == rt.id,
                                onClick = { newStepRouteId = rt.id },
                                label = { Text(rt.name.take(10), fontSize = 10.sp) }
                            )
                        }
                    }
                }
                OutlinedButton(
                    onClick = {
                        steps = steps + com.ghostpin.app.data.db.PlaylistStepEntity(
                            playlistId = initial?.playlist?.id ?: 0L,
                            stepOrder = steps.size,
                            stepType = newStepType,
                            label = newStepType,
                            lat = defaultLat,
                            lng = defaultLng,
                            routeId = if (newStepType == "ROUTE") newStepRouteId else null,
                            durationSeconds = newStepDuration.toLongOrNull() ?: 60L,
                            radiusMeters = 250.0,
                            speedKmh = 5.0
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Add Step") }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val pl = (initial?.playlist ?: com.ghostpin.app.data.db.PlaylistEntity(name = name.trim()))
                        .copy(name = name.trim(), loopPlaylist = loop)
                    onSave(pl, steps.mapIndexed { i, s -> s.copy(stepOrder = i) })
                },
                enabled = name.isNotBlank() && steps.isNotEmpty()
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
