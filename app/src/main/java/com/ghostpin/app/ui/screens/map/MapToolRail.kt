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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ghostpin.app.R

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
            Icon(Icons.Default.EditLocationAlt, contentDescription = stringResource(R.string.map_tool_manual))
        }
        SmallFloatingActionButton(onClick = onPasteLink, containerColor = bg) {
            Icon(Icons.Default.Link, contentDescription = stringResource(R.string.map_tool_link))
        }
        SmallFloatingActionButton(onClick = onRandomInRadius, containerColor = bg) {
            Icon(Icons.Default.Casino, contentDescription = stringResource(R.string.map_tool_random))
        }
        SmallFloatingActionButton(onClick = onLayers, containerColor = bg) {
            Icon(Icons.Default.Layers, contentDescription = stringResource(R.string.map_tool_layers))
        }
        SmallFloatingActionButton(onClick = onGeofence, containerColor = bg) {
            Icon(Icons.Default.Radar, contentDescription = stringResource(R.string.map_tool_geofence))
        }
        SmallFloatingActionButton(onClick = onPatrol, containerColor = bg) {
            Icon(Icons.Default.Explore, contentDescription = stringResource(R.string.map_tool_patrol))
        }
        SmallFloatingActionButton(
            onClick = onToggleFavoritesOverlay,
            containerColor = if (showFavoritesOnMap) activeBg else bg
        ) {
            Icon(Icons.Default.Bookmarks, contentDescription = stringResource(R.string.map_tool_favorites))
        }
        SmallFloatingActionButton(
            onClick = onToggleHistoryTrail,
            containerColor = if (showHistoryTrailOnMap) activeBg else bg
        ) {
            Icon(Icons.Default.Timeline, contentDescription = stringResource(R.string.map_tool_history))
        }
        SmallFloatingActionButton(onClick = onOfflineMaps, containerColor = bg) {
            Icon(Icons.Default.CloudDownload, contentDescription = stringResource(R.string.map_tool_offline))
        }
        SmallFloatingActionButton(onClick = onSaveFavorite, containerColor = bg) {
            Icon(Icons.Default.BookmarkAdd, contentDescription = stringResource(R.string.map_tool_save_fav))
        }
    }
}
