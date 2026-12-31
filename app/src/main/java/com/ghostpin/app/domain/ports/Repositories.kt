package com.ghostpin.app.domain.ports

import com.ghostpin.app.data.db.FavoriteEntity
import com.ghostpin.app.data.db.FolderEntity
import com.ghostpin.app.data.db.HistoryEntity
import com.ghostpin.app.data.db.PlaylistEntity
import com.ghostpin.app.data.db.PlaylistStepEntity
import com.ghostpin.app.data.db.ProfileEntity
import com.ghostpin.app.data.db.SavedRouteEntity
import com.ghostpin.app.data.db.ScheduleEntity
import com.ghostpin.app.data.prefs.AppSettings
import com.ghostpin.app.domain.model.RoutePoint
import com.ghostpin.app.domain.model.UseCasePreset
import kotlinx.coroutines.flow.Flow

interface FoldersRepository {
    fun observeAll(): Flow<List<FolderEntity>>
    suspend fun getAll(): List<FolderEntity>
    suspend fun insert(folder: FolderEntity): Long
    suspend fun update(folder: FolderEntity)
    suspend fun deleteAndClearFavorites(folder: FolderEntity)
}

interface FavoritesRepository {
    fun observeAll(): Flow<List<FavoriteEntity>>
    suspend fun getAll(): List<FavoriteEntity>
    suspend fun getById(id: Long): FavoriteEntity?
    suspend fun insert(favorite: FavoriteEntity): Long
    suspend fun update(favorite: FavoriteEntity)
    suspend fun delete(favorite: FavoriteEntity)
}

interface RoutesRepository {
    fun observeAll(): Flow<List<SavedRouteEntity>>
    suspend fun getAll(): List<SavedRouteEntity>
    suspend fun getById(id: Long): SavedRouteEntity?
    suspend fun insert(route: SavedRouteEntity): Long
    suspend fun update(route: SavedRouteEntity)
    suspend fun deleteAndUnlinkSchedules(route: SavedRouteEntity)
    fun decodeRoutePoints(route: SavedRouteEntity): List<RoutePoint>
    fun decodeRawPoints(json: String): List<RoutePoint>
    fun encodeRoutePoints(points: List<RoutePoint>): String
}

interface SchedulesRepository {
    fun observeAll(): Flow<List<ScheduleEntity>>
    suspend fun getAll(): List<ScheduleEntity>
    suspend fun getEnabled(): List<ScheduleEntity>
    suspend fun getById(id: Long): ScheduleEntity?
    suspend fun insert(schedule: ScheduleEntity): Long
    suspend fun update(schedule: ScheduleEntity)
    suspend fun delete(schedule: ScheduleEntity)
}

interface HistoryRepository {
    fun observeAll(): Flow<List<HistoryEntity>>
    suspend fun getAll(): List<HistoryEntity>
    suspend fun insert(item: HistoryEntity): Long
    suspend fun delete(item: HistoryEntity)
    suspend fun deleteAll()
}

interface ProfilesRepository {
    fun observeAll(): Flow<List<ProfileEntity>>
    suspend fun getAll(): List<ProfileEntity>
    suspend fun getById(id: Long): ProfileEntity?
    suspend fun getByName(name: String): ProfileEntity?
    suspend fun insert(profile: ProfileEntity): Long
    suspend fun update(profile: ProfileEntity)
    suspend fun delete(profile: ProfileEntity)
    suspend fun ensureBuiltInsSeeded()
}

interface SettingsStore {
    val settingsFlow: Flow<AppSettings>
    suspend fun current(): AppSettings
    suspend fun update(transform: (AppSettings) -> AppSettings)
    suspend fun applyUseCasePreset(preset: UseCasePreset)
    suspend fun applyProfile(profile: ProfileEntity)
}

data class PlaylistWithSteps(
    val playlist: PlaylistEntity,
    val steps: List<PlaylistStepEntity>
)

interface PlaylistsRepository {
    fun observeAllWithSteps(): Flow<List<PlaylistWithSteps>>
    suspend fun getAll(): List<PlaylistEntity>
    suspend fun getAllSteps(): List<PlaylistStepEntity>
    suspend fun getWithSteps(playlistId: Long): PlaylistWithSteps?
    suspend fun saveWithSteps(playlist: PlaylistEntity, steps: List<PlaylistStepEntity>): Long
    suspend fun deleteAndUnlinkSchedules(playlist: PlaylistEntity)
}
