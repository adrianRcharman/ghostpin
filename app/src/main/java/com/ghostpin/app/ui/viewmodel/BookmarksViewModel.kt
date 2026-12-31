package com.ghostpin.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ghostpin.app.data.db.FavoriteEntity
import com.ghostpin.app.data.db.FolderEntity
import com.ghostpin.app.data.db.HistoryEntity
import com.ghostpin.app.domain.geo.CsvFavoritesCodec
import com.ghostpin.app.domain.geo.GeoJsonFormatCodec
import com.ghostpin.app.domain.ports.FavoritesRepository
import com.ghostpin.app.domain.ports.FoldersRepository
import com.ghostpin.app.domain.ports.HistoryRepository
import com.ghostpin.app.service.SpoofCommand
import com.ghostpin.app.service.SpoofingCommandDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class FavoriteSortOrder(val label: String) {
    NEWEST("Newest"),
    NAME("Name A-Z"),
    NEAREST("Nearest to Pin")
}

sealed class BookmarksUiEffect {
    data class Toast(val message: String) : BookmarksUiEffect()
    data object NavigateToMap : BookmarksUiEffect()
}

class BookmarksViewModel(
    private val foldersRepository: FoldersRepository,
    private val favoritesRepository: FavoritesRepository,
    private val historyRepository: HistoryRepository,
    private val dispatcher: SpoofingCommandDispatcher
) : ViewModel() {

    val folders: StateFlow<List<FolderEntity>> = foldersRepository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val favorites: StateFlow<List<FavoriteEntity>> = favoritesRepository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val history: StateFlow<List<HistoryEntity>> = historyRepository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _sortOrder = MutableStateFlow(FavoriteSortOrder.NEWEST)
    val sortOrder: StateFlow<FavoriteSortOrder> = _sortOrder.asStateFlow()

    private val _effects = MutableSharedFlow<BookmarksUiEffect>(extraBufferCapacity = 8)
    val effects = _effects.asSharedFlow()

    fun setSortOrder(order: FavoriteSortOrder) {
        _sortOrder.value = order
    }

    fun teleportTo(lat: Double, lng: Double, name: String, sourceType: String) {
        viewModelScope.launch {
            val res = dispatcher.dispatch(SpoofCommand.Teleport(lat, lng, name, sourceType))
            if (res.ok) _effects.tryEmit(BookmarksUiEffect.NavigateToMap)
            else _effects.tryEmit(BookmarksUiEffect.Toast(res.message))
        }
    }

    fun createFolder(name: String, colorHex: String = "#00D4AA") {
        if (name.isBlank()) return
        viewModelScope.launch {
            foldersRepository.insert(FolderEntity(name = name.trim(), colorHex = colorHex))
        }
    }

    fun renameFolder(folder: FolderEntity, newName: String) {
        if (newName.isBlank()) return
        viewModelScope.launch {
            foldersRepository.update(folder.copy(name = newName.trim()))
            _effects.tryEmit(BookmarksUiEffect.Toast("Renamed folder"))
        }
    }

    fun deleteFolder(folder: FolderEntity) {
        viewModelScope.launch {
            foldersRepository.deleteAndClearFavorites(folder)
            _effects.tryEmit(BookmarksUiEffect.Toast("Deleted folder '${folder.name}'"))
        }
    }

    fun updateFavorite(favorite: FavoriteEntity) {
        viewModelScope.launch {
            favoritesRepository.update(favorite)
            _effects.tryEmit(BookmarksUiEffect.Toast("Updated '${favorite.name}'"))
        }
    }

    fun deleteFavorite(favorite: FavoriteEntity) {
        viewModelScope.launch { favoritesRepository.delete(favorite) }
    }

    fun clearHistory() {
        viewModelScope.launch {
            historyRepository.deleteAll()
            _effects.tryEmit(BookmarksUiEffect.Toast("History cleared"))
        }
    }

    fun exportFavoritesCsv(): String = CsvFavoritesCodec.export(favorites.value)
    fun exportFavoritesGeoJson(): String = GeoJsonFormatCodec.exportFavorites(favorites.value)

    fun importFavorites(raw: String, isGeoJson: Boolean) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                if (isGeoJson) GeoJsonFormatCodec.parseFavorites(raw) else CsvFavoritesCodec.parse(raw)
            }
            res.onSuccess { list ->
                list.forEach { favoritesRepository.insert(it) }
                _effects.tryEmit(BookmarksUiEffect.Toast("Imported ${list.size} favorites"))
            }.onFailure { err ->
                _effects.tryEmit(BookmarksUiEffect.Toast("Import failed: ${err.message}"))
            }
        }
    }
}
