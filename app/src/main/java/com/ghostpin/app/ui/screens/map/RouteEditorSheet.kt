package com.ghostpin.app.ui.screens.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ghostpin.app.R
import com.ghostpin.app.domain.math.GeoMath
import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.LoopMode
import com.ghostpin.app.domain.model.RoutePoint
import com.ghostpin.app.domain.model.RoutingProfile
import java.util.Locale

@Composable
fun RouteEditorSheet(
    waypoints: List<RoutePoint>,
    snappedPoints: List<GeoPoint>,
    snapToRoads: Boolean,
    routingProfile: RoutingProfile,
    loopMode: LoopMode,
    isBuilding: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    defaultSpeedKmh: Double,
    onSnapToggle: (Boolean) -> Unit,
    onProfileSelect: (RoutingProfile) -> Unit,
    onLoopSelect: (LoopMode) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onReverse: () -> Unit,
    onMoveWaypoint: (Int, Int) -> Unit,
    onDeleteWaypoint: (Int) -> Unit,
    onUpdateWaypoint: (Int, String, Double, Double?) -> Unit,
    onPlay: () -> Unit,
    onSave: () -> Unit,
    onClear: () -> Unit
) {
    var editingIndex by remember { mutableStateOf<Int?>(null) }
    var showWaypointList by remember { mutableStateOf(false) }

    val previewPts = if (snappedPoints.size >= 2) snappedPoints else waypoints.map { it.toGeoPoint() }
    val totalDist = remember(previewPts) {
        var d = 0.0
        for (i in 1 until previewPts.size) d += GeoMath.haversineDistanceMeters(previewPts[i - 1], previewPts[i])
        d
    }
    val etaSeconds = if (defaultSpeedKmh > 0.1) ((totalDist / (defaultSpeedKmh / 3.6))).toLong() else 0L

    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    val pinsText = pluralStringResource(R.plurals.plural_pins, waypoints.size, waypoints.size)
                    val snapSuffix = if (isBuilding) stringResource(R.string.map_snapping_suffix) else ""
                    Text(
                        stringResource(R.string.map_route_editor_title, pinsText, snapSuffix),
                        style = MaterialTheme.typography.labelLarge,
                        color = Color(0xFFFBBF24)
                    )
                    if (totalDist > 0.0) {
                        Text(
                            "${GeoMath.formatDistance(totalDist)} • ETA ${GeoMath.formatDuration(etaSeconds)}",
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.map_roads_label), fontSize = 11.sp)
                    Spacer(Modifier.width(4.dp))
                    Switch(checked = snapToRoads, onCheckedChange = onSnapToggle)
                }
            }

            // Undo / Redo / Reverse / Manage Waypoints toolbar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row {
                    IconButton(onClick = onUndo, enabled = canUndo) {
                        Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo waypoint")
                    }
                    IconButton(onClick = onRedo, enabled = canRedo) {
                        Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = "Redo waypoint")
                    }
                    IconButton(onClick = onReverse, enabled = waypoints.size >= 2) {
                        Icon(Icons.Default.SwapVert, contentDescription = "Reverse route")
                    }
                }
                TextButton(onClick = { showWaypointList = !showWaypointList }, enabled = waypoints.isNotEmpty()) {
                    Text(
                        if (showWaypointList) stringResource(R.string.map_hide_pins)
                        else stringResource(R.string.map_edit_pins, waypoints.size),
                        fontSize = 11.sp
                    )
                }
            }

            if (showWaypointList && waypoints.isNotEmpty()) {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 140.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    itemsIndexed(waypoints) { idx, wp ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                "${idx + 1}. ${wp.name.ifBlank { String.format(Locale.US, "%.4f, %.4f", wp.lat, wp.lng) }}" +
                                    (if (wp.pauseSeconds > 0) " • ⏸${wp.pauseSeconds}s" else "") +
                                    (if (wp.speedKmhOverride != null) " • ${wp.speedKmhOverride}km/h" else ""),
                                fontSize = 11.sp,
                                modifier = Modifier.weight(1f)
                            )
                            Row {
                                IconButton(onClick = { onMoveWaypoint(idx, idx - 1) }, enabled = idx > 0) {
                                    Icon(Icons.Default.ArrowUpward, contentDescription = "Move up")
                                }
                                IconButton(onClick = { onMoveWaypoint(idx, idx + 1) }, enabled = idx < waypoints.lastIndex) {
                                    Icon(Icons.Default.ArrowDownward, contentDescription = "Move down")
                                }
                                IconButton(onClick = { editingIndex = idx }) {
                                    Icon(Icons.Default.Edit, contentDescription = "Edit waypoint")
                                }
                                IconButton(onClick = { onDeleteWaypoint(idx) }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete waypoint", tint = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }

            // Elevation sparkline when points have varying altitude
            if (waypoints.size >= 2 && waypoints.any { kotlin.math.abs(it.alt) > 0.1 }) {
                ElevationSparkline(points = waypoints, modifier = Modifier.fillMaxWidth().height(36.dp))
            }

            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                RoutingProfile.entries.forEach { prof ->
                    FilterChip(
                        selected = routingProfile == prof,
                        onClick = { onProfileSelect(prof) },
                        label = { Text(prof.label, fontSize = 11.sp) }
                    )
                }
                LoopMode.entries.forEach { mode ->
                    FilterChip(
                        selected = loopMode == mode,
                        onClick = { onLoopSelect(mode) },
                        label = { Text(mode.label, fontSize = 11.sp) }
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(
                    onClick = onPlay,
                    enabled = waypoints.size >= 2,
                    modifier = Modifier.weight(1f)
                ) { Text(stringResource(R.string.action_play_route)) }
                OutlinedButton(onClick = onSave, enabled = waypoints.size >= 2) {
                    Icon(Icons.Default.Save, contentDescription = stringResource(R.string.action_save))
                }
                OutlinedButton(onClick = onClear) { Text(stringResource(R.string.action_clear)) }
            }
        }
    }

    editingIndex?.let { idx ->
        val wp = waypoints.getOrNull(idx) ?: return@let
        var name by remember(idx) { mutableStateOf(wp.name) }
        var pauseText by remember(idx) { mutableStateOf(if (wp.pauseSeconds > 0.0) wp.pauseSeconds.toString() else "0") }
        var speedText by remember(idx) { mutableStateOf(wp.speedKmhOverride?.toString().orEmpty()) }
        AlertDialog(
            onDismissRequest = { editingIndex = null },
            title = { Text("Waypoint #${idx + 1}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Label") }, singleLine = true)
                    OutlinedTextField(value = pauseText, onValueChange = { pauseText = it }, label = { Text("Pause Duration (sec)") }, singleLine = true)
                    OutlinedTextField(value = speedText, onValueChange = { speedText = it }, label = { Text("Speed Override (km/h, optional)") }, singleLine = true)
                }
            },
            confirmButton = {
                Button(onClick = {
                    onUpdateWaypoint(
                        idx,
                        name,
                        pauseText.toDoubleOrNull() ?: 0.0,
                        speedText.toDoubleOrNull()
                    )
                    editingIndex = null
                }) { Text("Apply") }
            },
            dismissButton = { TextButton(onClick = { editingIndex = null }) { Text("Cancel") } }
        )
    }
}

@Composable
fun ElevationSparkline(points: List<RoutePoint>, modifier: Modifier = Modifier) {
    val lineColor = MaterialTheme.colorScheme.primary
    val gridColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.25f)
    Canvas(modifier = modifier) {
        if (points.size < 2) return@Canvas
        val minAlt = points.minOf { it.alt }
        val maxAlt = points.maxOf { it.alt }
        val span = (maxAlt - minAlt).coerceAtLeast(1.0)
        drawLine(gridColor, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1f)
        val path = Path()
        points.forEachIndexed { idx, pt ->
            val x = (idx.toFloat() / (points.size - 1)) * size.width
            val norm = ((pt.alt - minAlt) / span).toFloat()
            val y = size.height - (norm * (size.height - 6f)) - 3f
            if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color = lineColor, style = Stroke(width = 3f))
    }
}
