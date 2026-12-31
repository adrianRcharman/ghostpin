package com.ghostpin.app.ui.screens.map

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.EditLocationAlt
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun MapToolRail(
    modifier: Modifier = Modifier,
    showFavoritesOnMap: Boolean,
    showHistoryTrailOnMap: Boolean,
    onManualCoords: () -> Unit,
    onPasteLink: () -> Unit,
    onRandomInRadius: () -> Unit,
    onLayers: () -> Unit,
    onGeofence: () -> Unit,
    onPatrol: () -> Unit,
    onToggleFavoritesOverlay: () -> Unit,
    onToggleHistoryTrail: () -> Unit,
    onOfflineMaps: () -> Unit,
    onSaveFavorite: () -> Unit
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        val bg = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
        val activeBg = MaterialTheme.colorScheme.primaryContainer

        SmallFloatingActionButton(onClick = onManualCoords, containerColor = bg) {
            Icon(Icons.Default.EditLocationAlt, contentDescription = "Manual coordinates")
        }
        SmallFloatingActionButton(onClick = onPasteLink, containerColor = bg) {
            Icon(Icons.Default.Link, contentDescription = "Paste maps link")
        }
        SmallFloatingActionButton(onClick = onRandomInRadius, containerColor = bg) {
            Icon(Icons.Default.Casino, contentDescription = "Random location in radius")
        }
        SmallFloatingActionButton(onClick = onLayers, containerColor = bg) {
            Icon(Icons.Default.Layers, contentDescription = "Map layers")
        }
        SmallFloatingActionButton(onClick = onGeofence, containerColor = bg) {
            Icon(Icons.Default.Radar, contentDescription = "Geofence rings")
        }
        SmallFloatingActionButton(onClick = onPatrol, containerColor = bg) {
            Icon(Icons.Default.Explore, contentDescription = "Start geofence patrol")
        }
        SmallFloatingActionButton(
            onClick = onToggleFavoritesOverlay,
            containerColor = if (showFavoritesOnMap) activeBg else bg
        ) {
            Icon(Icons.Default.Bookmarks, contentDescription = "Toggle favorites layer on map")
        }
        SmallFloatingActionButton(
            onClick = onToggleHistoryTrail,
            containerColor = if (showHistoryTrailOnMap) activeBg else bg
        ) {
            Icon(Icons.Default.Timeline, contentDescription = "Toggle history trail on map")
        }
        SmallFloatingActionButton(onClick = onOfflineMaps, containerColor = bg) {
            Icon(Icons.Default.CloudDownload, contentDescription = "Offline maps")
        }
        SmallFloatingActionButton(onClick = onSaveFavorite, containerColor = bg) {
            Icon(Icons.Default.BookmarkAdd, contentDescription = "Save favorite spot")
        }
    }
}
