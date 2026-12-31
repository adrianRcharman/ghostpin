package com.ghostpin.app.data.repository

import androidx.room.withTransaction
import com.ghostpin.app.data.db.DatabaseMigrations
import com.ghostpin.app.data.db.FavoriteEntity
import com.ghostpin.app.data.db.FolderEntity
import com.ghostpin.app.data.db.GhostPinDatabase
import com.ghostpin.app.data.db.HistoryEntity
import com.ghostpin.app.data.db.ProfileEntity
import com.ghostpin.app.data.db.SavedRouteEntity
import com.ghostpin.app.data.db.ScheduleEntity
import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.RoutePoint
import com.ghostpin.app.domain.ports.FavoritesRepository
import com.ghostpin.app.domain.ports.FoldersRepository
import com.ghostpin.app.domain.ports.HistoryRepository
import com.ghostpin.app.domain.ports.ProfilesRepository
import com.ghostpin.app.domain.ports.RoutesRepository
import com.ghostpin.app.domain.ports.SchedulesRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

class RoomFoldersRepository(private val database: GhostPinDatabase) : FoldersRepository {
    override fun observeAll(): Flow<List<FolderEntity>> = database.folderDao().observeAll()
    override suspend fun getAll(): List<FolderEntity> = database.folderDao().getAll()
    override suspend fun insert(folder: FolderEntity): Long = database.folderDao().insert(folder)
    override suspend fun update(folder: FolderEntity) = database.folderDao().update(folder)

    override suspend fun deleteAndClearFavorites(folder: FolderEntity) {
        database.withTransaction {
            database.favoriteDao().clearFolder(folder.id)
            database.folderDao().delete(folder)
        }
    }
}

class RoomFavoritesRepository(private val database: GhostPinDatabase) : FavoritesRepository {
    override fun observeAll(): Flow<List<FavoriteEntity>> = database.favoriteDao().observeAll()
    override suspend fun getAll(): List<FavoriteEntity> = database.favoriteDao().getAll()
    override suspend fun getById(id: Long): FavoriteEntity? = database.favoriteDao().getById(id)
    override suspend fun insert(favorite: FavoriteEntity): Long = database.favoriteDao().insert(favorite)
    override suspend fun update(favorite: FavoriteEntity) = database.favoriteDao().update(favorite)
    override suspend fun delete(favorite: FavoriteEntity) = database.favoriteDao().delete(favorite)
}

class RoomRoutesRepository(private val database: GhostPinDatabase) : RoutesRepository {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override fun observeAll(): Flow<List<SavedRouteEntity>> = database.savedRouteDao().observeAll()
    override suspend fun getAll(): List<SavedRouteEntity> = database.savedRouteDao().getAll()
    override suspend fun getById(id: Long): SavedRouteEntity? = database.savedRouteDao().getById(id)
    override suspend fun insert(route: SavedRouteEntity): Long = database.savedRouteDao().insert(route)
    override suspend fun update(route: SavedRouteEntity) = database.savedRouteDao().update(route)

    override suspend fun deleteAndUnlinkSchedules(route: SavedRouteEntity) {
        database.withTransaction {
            database.scheduleDao().clearRouteAndDisable(route.id)
            database.savedRouteDao().delete(route)
        }
    }

    /**
     * SINGLE canonical route point decoder for the entire codebase.
     * Supports both RoutePoint JSON (preserving pauseSeconds, name, timestampEpochMs, speedKmhOverride)
     * and legacy GeoPoint JSON transparently.
     */
    override fun decodeRoutePoints(route: SavedRouteEntity): List<RoutePoint> {
        val raw = route.snappedPointsJson.ifBlank { route.waypointsJson }
        val decoded = decodeRawPoints(raw)
        if (decoded.isNotEmpty()) return decoded
        return decodeRawPoints(route.waypointsJson)
    }

    override fun decodeRawPoints(jsonStr: String): List<RoutePoint> {
        if (jsonStr.isBlank()) return emptyList()
        val routePoints = runCatching {
            json.decodeFromString(ListSerializer(RoutePoint.serializer()), jsonStr)
        }.getOrNull()
        val parsed = if (routePoints != null) {
            routePoints
        } else {
            runCatching {
                json.decodeFromString(ListSerializer(GeoPoint.serializer()), jsonStr)
                    .map { RoutePoint(lat = it.lat, lng = it.lng, alt = it.alt) }
            }.getOrDefault(emptyList())
        }
        return parsed.filter {
            it.lat.isFinite() && it.lng.isFinite() &&
                it.lat in -90.0..90.0 && it.lng in -180.0..180.0
        }
    }

    override fun encodeRoutePoints(points: List<RoutePoint>): String =
        json.encodeToString(ListSerializer(RoutePoint.serializer()), points)
}

class RoomSchedulesRepository(private val database: GhostPinDatabase) : SchedulesRepository {
    override fun observeAll(): Flow<List<ScheduleEntity>> = database.scheduleDao().observeAll()
    override suspend fun getAll(): List<ScheduleEntity> = database.scheduleDao().getAll()
    override suspend fun getEnabled(): List<ScheduleEntity> = database.scheduleDao().getEnabled()
    override suspend fun getById(id: Long): ScheduleEntity? = database.scheduleDao().getById(id)
    override suspend fun insert(schedule: ScheduleEntity): Long = database.scheduleDao().insert(schedule)
    override suspend fun update(schedule: ScheduleEntity) = database.scheduleDao().update(schedule)
    override suspend fun delete(schedule: ScheduleEntity) = database.scheduleDao().delete(schedule)
}

class RoomHistoryRepository(private val database: GhostPinDatabase) : HistoryRepository {
    override fun observeAll(): Flow<List<HistoryEntity>> = database.historyDao().observeAll()
    override suspend fun getAll(): List<HistoryEntity> = database.historyDao().getAll()

    override suspend fun insert(item: HistoryEntity): Long = database.withTransaction {
        val id = database.historyDao().insert(item)
        database.historyDao().trimToLimit(MAX_HISTORY_ROWS)
        id
    }

    override suspend fun delete(item: HistoryEntity) = database.historyDao().delete(item)
    override suspend fun deleteAll() = database.historyDao().deleteAll()

    companion object {
        const val MAX_HISTORY_ROWS = 500
    }
}

class RoomProfilesRepository(private val database: GhostPinDatabase) : ProfilesRepository {
    override fun observeAll(): Flow<List<ProfileEntity>> = database.profileDao().observeAll()
    override suspend fun getAll(): List<ProfileEntity> = database.profileDao().getAll()
    override suspend fun getById(id: Long): ProfileEntity? = database.profileDao().getById(id)
    override suspend fun getByName(name: String): ProfileEntity? = database.profileDao().getByName(name)
    override suspend fun insert(profile: ProfileEntity): Long = database.profileDao().insert(profile)
    override suspend fun update(profile: ProfileEntity) = database.profileDao().update(profile)
    override suspend fun delete(profile: ProfileEntity) = database.profileDao().delete(profile)

    override suspend fun ensureBuiltInsSeeded() {
        val existingNames = database.profileDao().getAll().map { it.name.lowercase() }.toSet()
        DatabaseMigrations.builtInProfileEntities()
            .filter { it.name.lowercase() !in existingNames }
            .forEach { database.profileDao().insert(it) }
    }
}
