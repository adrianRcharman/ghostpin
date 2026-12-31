package com.ghostpin.app.ui.screens

import android.graphics.Color as AndroidColor
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ghostpin.app.R
import com.ghostpin.app.data.db.FavoriteEntity
import com.ghostpin.app.data.db.FolderEntity
import com.ghostpin.app.domain.math.CoordinateParser
import com.ghostpin.app.domain.math.GeoMath
import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.service.SpoofingStateHolder
import com.ghostpin.app.ui.viewmodel.BookmarksUiEffect
import com.ghostpin.app.ui.viewmodel.BookmarksViewModel
import com.ghostpin.app.ui.viewmodel.FavoriteSortOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.androidx.compose.koinViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun BookmarksScreen(
    onNavigateToMap: () -> Unit,
    viewModel: BookmarksViewModel = koinViewModel()
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    val folders by viewModel.folders.collectAsState()
    val favorites by viewModel.favorites.collectAsState()
    val history by viewModel.history.collectAsState()
    val sortOrder by viewModel.sortOrder.collectAsState()
    val telemetry by SpoofingStateHolder.telemetry.collectAsState()

    var selectedFolderId by rememberSaveable { mutableStateOf<Long?>(null) }
    var search by rememberSaveable { mutableStateOf("") }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var editingFolder by remember { mutableStateOf<FolderEntity?>(null) }
    var editingFavorite by remember { mutableStateOf<FavoriteEntity?>(null) }
    var pendingExportGeoJson by rememberSaveable { mutableStateOf(false) }
    var exportMenuOpen by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is BookmarksUiEffect.Toast -> Toast.makeText(context, effect.message, Toast.LENGTH_SHORT).show()
                BookmarksUiEffect.NavigateToMap -> onNavigateToMap()
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val content = if (pendingExportGeoJson) viewModel.exportFavoritesGeoJson() else viewModel.exportFavoritesCsv()
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(content) }
                }
            }.onSuccess {
                Toast.makeText(context, "Exported favorites!", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(context, "Export failed: ${it.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
                    val isGeoJson = uri.lastPathSegment.orEmpty().lowercase(Locale.US).endsWith(".geojson") ||
                        raw.trim().startsWith("{")
                    raw to isGeoJson
                }
            }
            loaded.onSuccess { (raw, isGeoJson) -> viewModel.importFavorites(raw, isGeoJson) }
                .onFailure { Toast.makeText(context, "Import failed: ${it.message}", Toast.LENGTH_LONG).show() }
        }
    }

    Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
        TabRow(selectedTabIndex = selectedTab) {
            Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text(stringResource(R.string.bookmarks_tab_favorites, favorites.size)) })
            Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text(stringResource(R.string.bookmarks_tab_history, history.size)) })
        }

        if (selectedTab == 0) {
            Column(
                modifier = Modifier.fillMaxSize().padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = search,
                        onValueChange = { search = it },
                        placeholder = { Text(stringResource(R.string.bookmarks_search_hint)) },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { showNewFolderDialog = true }) {
                        Icon(Icons.Default.CreateNewFolder, contentDescription = "New Folder")
                    }
                    IconButton(onClick = { importLauncher.launch(arrayOf("*/*")) }) {
                        Icon(Icons.Default.Upload, contentDescription = "Import CSV/GeoJSON")
                    }
                    Box {
                        IconButton(onClick = { exportMenuOpen = true }) {
                            Icon(Icons.Default.Download, contentDescription = "Export favorites")
                        }
                        DropdownMenu(expanded = exportMenuOpen, onDismissRequest = { exportMenuOpen = false }) {
                            DropdownMenuItem(text = { Text("Export CSV") }, onClick = {
                                exportMenuOpen = false
                                pendingExportGeoJson = false
                                exportLauncher.launch("ghostpin-favorites.csv")
                            })
                            DropdownMenuItem(text = { Text("Export GeoJSON") }, onClick = {
                                exportMenuOpen = false
                                pendingExportGeoJson = true
                                exportLauncher.launch("ghostpin-favorites.geojson")
                            })
                        }
                    }
                }

                // Folder Filter Chips + Edit/Delete active folder (#32, #52)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = selectedFolderId == null,
                        onClick = { selectedFolderId = null },
                        label = { Text(stringResource(R.string.bookmarks_filter_all)) }
                    )
                    folders.forEach { folder ->
                        FilterChip(
                            selected = selectedFolderId == folder.id,
                            onClick = { selectedFolderId = folder.id },
                            label = { Text(folder.name) }
                        )
                    }
                    val activeFolder = folders.firstOrNull { it.id == selectedFolderId }
                    if (activeFolder != null) {
                        IconButton(onClick = { editingFolder = activeFolder }) {
                            Icon(Icons.Default.Edit, contentDescription = "Rename or delete folder")
                        }
                    }
                }

                // Sort Chips (#52)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FavoriteSortOrder.entries.forEach { order ->
                        FilterChip(
                            selected = sortOrder == order,
                            onClick = { viewModel.setSortOrder(order) },
                            label = { Text(order.label, fontSize = 11.sp) }
                        )
                    }
                }

                val refPin = telemetry.targetPin ?: GeoPoint(37.7749, -122.4194)
                val filtered = favorites
                    .filter { fav ->
                        val folderMatch = selectedFolderId == null || fav.folderId == selectedFolderId
                        val queryMatch = search.isBlank() ||
                            fav.name.contains(search, ignoreCase = true) ||
                            fav.tagsCsv.contains(search, ignoreCase = true) ||
                            fav.notes.contains(search, ignoreCase = true)
                        folderMatch && queryMatch
                    }
                    .let { list ->
                        when (sortOrder) {
                            FavoriteSortOrder.NEWEST -> list.sortedByDescending { it.createdAt }
                            FavoriteSortOrder.NAME -> list.sortedBy { it.name.lowercase(Locale.US) }
                            FavoriteSortOrder.NEAREST -> list.sortedBy {
                                GeoMath.haversineDistanceMeters(refPin.lat, refPin.lng, it.lat, it.lng)
                            }
                        }
                    }

                if (filtered.isEmpty()) {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            stringResource(R.string.bookmarks_empty),
                            modifier = Modifier.padding(16.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(filtered, key = { it.id }) { fav ->
                            val dotColor = runCatching { Color(AndroidColor.parseColor(fav.colorHex)) }
                                .getOrDefault(MaterialTheme.colorScheme.primary)
                            Card(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(modifier = Modifier.size(12.dp).clip(CircleShape).background(dotColor))
                                    Spacer(Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(fav.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                        Text(
                                            CoordinateParser.formatDecimal(GeoPoint(fav.lat, fav.lng), 5),
                                            fontSize = 11.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        if (fav.notes.isNotBlank()) {
                                            Text(
                                                fav.notes,
                                                fontSize = 11.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        if (fav.tagsCsv.isNotBlank()) {
                                            Row(
                                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                fav.tagsCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }.forEach { tag ->
                                                    AssistChip(onClick = { search = tag }, label = { Text("#$tag", fontSize = 10.sp) })
                                                }
                                            }
                                        }
                                    }
                                    IconButton(onClick = { editingFavorite = fav }) {
                                        Icon(Icons.Default.Edit, contentDescription = "Edit favorite")
                                    }
                                    IconButton(onClick = { viewModel.teleportTo(fav.lat, fav.lng, fav.name, "FAVORITE") }) {
                                        Icon(Icons.Default.MyLocation, contentDescription = "Teleport", tint = MaterialTheme.colorScheme.primary)
                                    }
                                    IconButton(onClick = { viewModel.deleteFavorite(fav) }) {
                                        Icon(Icons.Default.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
            val dateFmt = remember { SimpleDateFormat("MMM d, HH:mm:ss", Locale.US) }
            Column(
                modifier = Modifier.fillMaxSize().padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.bookmarks_history_title), style = MaterialTheme.typography.titleMedium)
                    OutlinedButton(onClick = viewModel::clearHistory) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.action_clear))
                    }
                }

                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(history, key = { it.id }) { entry ->
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(entry.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "${CoordinateParser.formatDecimal(GeoPoint(entry.lat, entry.lng), 5)} • ${entry.type}",
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        "${dateFmt.format(Date(entry.timestamp))}${if (entry.distanceJumpedMeters > 5.0) " • Jump ${GeoMath.formatDistance(entry.distanceJumpedMeters)}" else ""}",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(onClick = { viewModel.teleportTo(entry.lat, entry.lng, entry.name, "HISTORY") }) {
                                    Icon(Icons.Default.MyLocation, contentDescription = "Re-teleport", tint = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showNewFolderDialog) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            title = { Text(stringResource(R.string.bookmarks_new_folder)) },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.bookmarks_folder_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.createFolder(name)
                    showNewFolderDialog = false
                }) { Text(stringResource(R.string.action_create)) }
            },
            dismissButton = { TextButton(onClick = { showNewFolderDialog = false }) { Text(stringResource(R.string.action_cancel)) } }
        )
    }

    editingFolder?.let { folder ->
        var newName by remember(folder.id) { mutableStateOf(folder.name) }
        AlertDialog(
            onDismissRequest = { editingFolder = null },
            title = { Text(stringResource(R.string.bookmarks_manage_folder)) },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text(stringResource(R.string.bookmarks_folder_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.renameFolder(folder, newName)
                    editingFolder = null
                }) { Text(stringResource(R.string.action_rename)) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        viewModel.deleteFolder(folder)
                        if (selectedFolderId == folder.id) selectedFolderId = null
                        editingFolder = null
                    }) { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) }
                    TextButton(onClick = { editingFolder = null }) { Text(stringResource(R.string.action_cancel)) }
                }
            }
        )
    }

    editingFavorite?.let { fav ->
        var name by remember(fav.id) { mutableStateOf(fav.name) }
        var latText by remember(fav.id) { mutableStateOf(fav.lat.toString()) }
        var lngText by remember(fav.id) { mutableStateOf(fav.lng.toString()) }
        var tags by remember(fav.id) { mutableStateOf(fav.tagsCsv) }
        var notes by remember(fav.id) { mutableStateOf(fav.notes) }
        var folderId by remember(fav.id) { mutableStateOf(fav.folderId) }
        var colorHex by remember(fav.id) { mutableStateOf(fav.colorHex) }
        val swatches = listOf("#00D4AA" to "Teal", "#38BDF8" to "Blue", "#FBBF24" to "Amber", "#F472B6" to "Pink", "#A78BFA" to "Violet", "#FF5252" to "Red")

        AlertDialog(
            onDismissRequest = { editingFavorite = null },
            title = { Text(stringResource(R.string.bookmarks_edit_favorite)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(value = latText, onValueChange = { latText = it }, label = { Text("Lat") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = lngText, onValueChange = { lngText = it }, label = { Text("Lng") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                    OutlinedTextField(value = tags, onValueChange = { tags = it }, label = { Text("Tags (CSV)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes") }, modifier = Modifier.fillMaxWidth())
                    if (folders.isNotEmpty()) {
                        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(selected = folderId == null, onClick = { folderId = null }, label = { Text("None") })
                            folders.forEach { f ->
                                FilterChip(selected = folderId == f.id, onClick = { folderId = f.id }, label = { Text(f.name) })
                            }
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        swatches.forEach { (hex, label) ->
                            val c = Color(AndroidColor.parseColor(hex))
                            FilterChip(
                                selected = colorHex == hex,
                                onClick = { colorHex = hex },
                                label = { Text(label, fontSize = 11.sp) },
                                leadingIcon = { Box(Modifier.size(12.dp).clip(CircleShape).background(c)) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val lat = latText.toDoubleOrNull()
                    val lng = lngText.toDoubleOrNull()
                    if (lat != null && lng != null && lat in -90.0..90.0 && lng in -180.0..180.0) {
                        viewModel.updateFavorite(
                            fav.copy(
                                name = name.ifBlank { fav.name },
                                lat = lat,
                                lng = lng,
                                tagsCsv = tags,
                                notes = notes,
                                folderId = folderId,
                                colorHex = colorHex
                            )
                        )
                        editingFavorite = null
                    } else {
                        Toast.makeText(context, "Invalid coordinates", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editingFavorite = null }) { Text("Cancel") } }
        )
    }
}
