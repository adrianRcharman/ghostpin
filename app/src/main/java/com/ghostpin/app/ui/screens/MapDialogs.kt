package com.ghostpin.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ghostpin.app.R
import com.ghostpin.app.domain.math.CoordinateParser
import com.ghostpin.app.domain.math.GeoMath
import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.MapLayerType
import com.ghostpin.app.domain.model.OfflineDownloadProgress
import com.ghostpin.app.domain.model.OfflineRegionInfo

@Composable
fun ManualCoordDialog(
    currentPin: GeoPoint?,
    onDismiss: () -> Unit,
    onApply: (GeoPoint, String) -> Unit
) {
    val initialText = currentPin?.let { CoordinateParser.formatDecimal(it, 6) }.orEmpty()
    var input by remember { mutableStateOf(initialText) }
    var label by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.map_manual_coords_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Supports Decimal (37.7749, -122.4194), DMS (37°46'29.6\"N 122°25'09.8\"W), and DDM.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it; error = null },
                    label = { Text("Latitude, Longitude") },
                    isError = error != null,
                    supportingText = {
                        if (error != null) Text(error!!)
                        else CoordinateParser.parse(input)?.let {
                            Text("DMS: ${CoordinateParser.formatDms(it)}")
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Optional label") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = {
                val parsed = CoordinateParser.parse(input)
                if (parsed == null) {
                    error = "Invalid coordinate format or out of range."
                } else {
                    onApply(parsed, label.trim())
                }
            }) { Text(stringResource(R.string.map_set_pin)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}

@Composable
fun PasteMapsLinkDialog(
    onDismiss: () -> Unit,
    onResolve: (String) -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var text by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.map_paste_link_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Supports Google Maps, maps.app.goo.gl short links, Apple Maps, OpenStreetMap, and geo: URIs.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Link or geo: URI") },
                    trailingIcon = {
                        IconButton(onClick = {
                            text = clipboard.getText()?.text.orEmpty()
                        }) {
                            Icon(Icons.Default.ContentPaste, contentDescription = "Paste")
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { if (text.isNotBlank()) onResolve(text.trim()) },
                enabled = text.isNotBlank()
            ) { Text(stringResource(R.string.map_extract_pin)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}

@Composable
fun RandomRadiusDialog(
    center: GeoPoint,
    onDismiss: () -> Unit,
    onGenerate: (GeoPoint, Double) -> Unit
) {
    var radiusMeters by remember { mutableDoubleStateOf(1000.0) }
    val presets = listOf(100.0, 500.0, 1000.0, 5000.0, 25000.0)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.map_random_radius_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Center: ${CoordinateParser.formatDecimal(center, 4)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text("Radius: ${GeoMath.formatDistance(radiusMeters)}", style = MaterialTheme.typography.titleMedium)
                Slider(
                    value = radiusMeters.toFloat(),
                    onValueChange = { radiusMeters = it.toDouble() },
                    valueRange = 50f..50000f
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    presets.forEach { p ->
                        FilterChip(
                            selected = kotlin.math.abs(radiusMeters - p) < 10.0,
                            onClick = { radiusMeters = p },
                            label = { Text(if (p < 1000) "${p.toInt()}m" else "${(p / 1000).toInt()}km") }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                val pt = GeoMath.randomPointInRadius(center, radiusMeters)
                onGenerate(pt, radiusMeters)
            }) { Text(stringResource(R.string.map_roll_pin)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
    )
}

@Composable
fun GeofenceDialog(
    currentRadius: Double,
    onDismiss: () -> Unit,
    onSelect: (Double) -> Unit
) {
    val options = listOf(
        0.0 to "Off",
        100.0 to "100 m",
        500.0 to "500 m",
        1000.0 to "1 km",
        5000.0 to "5 km",
        25000.0 to "25 km"
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.map_geofence_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                options.forEach { (r, label) ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(r) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(label, style = MaterialTheme.typography.bodyLarge)
                            if (kotlin.math.abs(currentRadius - r) < 1.0) {
                                Text(stringResource(R.string.status_active), color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } }
    )
}

@Composable
fun LayerPickerDialog(
    current: MapLayerType,
    onDismiss: () -> Unit,
    onSelect: (MapLayerType) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.map_layer_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                MapLayerType.entries.forEach { layer ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(layer) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(layer.displayName, style = MaterialTheme.typography.bodyLarge)
                            if (layer == current) {
                                Text(stringResource(R.string.map_selected_label), color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } }
    )
}

@Composable
fun OfflineMapsDialog(
    regions: List<OfflineRegionInfo>,
    progress: OfflineDownloadProgress,
    onDownloadCurrentView: (String) -> Unit,
    onDeleteRegion: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    var regionName by remember { mutableStateOf("Cached Area") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.map_offline_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = regionName,
                    onValueChange = { regionName = it },
                    label = { Text("Region Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = { onDownloadCurrentView(regionName.ifBlank { "Cached Area" }) },
                    enabled = !progress.isDownloading,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Download, contentDescription = null)
                    Spacer(Modifier.height(0.dp))
                    Text("  " + stringResource(R.string.map_cache_current_view))
                }

                if (progress.isDownloading) {
                    LinearProgressIndicator(
                        progress = { progress.progressPercent / 100f },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "Downloading ${progress.regionName}: ${progress.progressPercent}% (${progress.completedResources}/${progress.requiredResources})",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                progress.error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }

                Text("Saved Regions (${regions.size})", style = MaterialTheme.typography.titleSmall)
                if (regions.isEmpty()) {
                    Text(stringResource(R.string.map_no_offline_regions), style = MaterialTheme.typography.bodySmall)
                } else {
                    LazyColumn(
                        modifier = Modifier.height(180.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(regions, key = { it.id }) { region ->
                            Card(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(region.name, style = MaterialTheme.typography.bodyMedium)
                                        val mb = region.completedBytes / (1024.0 * 1024.0)
                                        Text(
                                            "${region.completedResources} tiles • ${String.format(java.util.Locale.US, "%.1f", mb)} MB • z${region.minZoom.toInt()}-${region.maxZoom.toInt()}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(onClick = { onDeleteRegion(region.id) }) {
                                        Icon(Icons.Default.Delete, contentDescription = "Delete")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_done)) } }
    )
}

@Composable
fun SaveFavoriteDialog(
    point: GeoPoint,
    defaultName: String,
    folderOptions: List<Pair<Long, String>>,
    onDismiss: () -> Unit,
    onSave: (name: String, folderId: Long?, colorHex: String, tagsCsv: String) -> Unit
) {
    var name by remember { mutableStateOf(defaultName.ifBlank { CoordinateParser.formatDecimal(point, 4) }) }
    var tags by remember { mutableStateOf("") }
    var selectedFolderId by remember { mutableStateOf<Long?>(null) }
    val colorSwatches = listOf(
        "#00D4AA" to "Teal",
        "#38BDF8" to "Sky Blue",
        "#FBBF24" to "Amber",
        "#F472B6" to "Pink",
        "#A78BFA" to "Violet",
        "#FF5252" to "Red"
    )
    var selectedColor by remember { mutableStateOf(colorSwatches.first().first) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.map_save_fav_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    CoordinateParser.formatDecimal(point, 6),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Spot Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = tags,
                    onValueChange = { tags = it },
                    label = { Text("Tags (comma-separated)") },
                    placeholder = { Text("park, testing, cafe") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (folderOptions.isNotEmpty()) {
                    Text("Folder", style = MaterialTheme.typography.labelMedium)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = selectedFolderId == null,
                            onClick = { selectedFolderId = null },
                            label = { Text("None") }
                        )
                        folderOptions.forEach { (id, fName) ->
                            FilterChip(
                                selected = selectedFolderId == id,
                                onClick = { selectedFolderId = id },
                                label = { Text(fName) }
                            )
                        }
                    }
                }
                Text("Color", style = MaterialTheme.typography.labelMedium)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    colorSwatches.forEach { (hex, label) ->
                        val c = androidx.compose.ui.graphics.Color(android.graphics.Color.parseColor(hex))
                        FilterChip(
                            selected = selectedColor == hex,
                            onClick = { selectedColor = hex },
                            label = { Text(label) },
                            leadingIcon = {
                                Box(
                                    modifier = Modifier
                                        .size(12.dp)
                                        .clip(CircleShape)
                                        .background(c)
                                )
                            }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(name.ifBlank { "Saved Pin" }, selectedFolderId, selectedColor, tags) }
            ) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
    )
}
