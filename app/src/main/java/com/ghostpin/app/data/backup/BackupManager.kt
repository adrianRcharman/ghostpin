package com.ghostpin.app.data.backup

import com.ghostpin.app.data.db.FavoriteEntity
import com.ghostpin.app.data.db.FolderEntity
import com.ghostpin.app.data.db.GhostPinDatabase
import com.ghostpin.app.data.db.HistoryEntity
import com.ghostpin.app.data.db.SavedRouteEntity
import com.ghostpin.app.data.db.ScheduleEntity
import com.ghostpin.app.data.prefs.AppSettings
import com.ghostpin.app.data.prefs.SettingsRepository
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class GhostPinBackupV1(
    val version: Int = 1,
    val exportedAtEpochMs: Long = System.currentTimeMillis(),
    val folders: List<FolderEntity> = emptyList(),
    val favorites: List<FavoriteEntity> = emptyList(),
    val routes: List<SavedRouteEntity> = emptyList(),
    val schedules: List<ScheduleEntity> = emptyList(),
    val history: List<HistoryEntity> = emptyList(),
    val settings: AppSettings = AppSettings()
)

class BackupManager(
    private val database: GhostPinDatabase,
    private val settingsRepository: SettingsRepository
) {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    suspend fun exportToJson(): String {
        val payload = GhostPinBackupV1(
            version = 1,
            exportedAtEpochMs = System.currentTimeMillis(),
            folders = database.folderDao().getAll(),
            favorites = database.favoriteDao().getAll(),
            routes = database.savedRouteDao().getAll(),
            schedules = database.scheduleDao().getAll(),
            history = database.historyDao().getAll(),
            settings = settingsRepository.current()
        )
        return json.encodeToString(GhostPinBackupV1.serializer(), payload)
    }

    suspend fun importFromJson(rawJson: String, replaceExisting: Boolean = false): Result<GhostPinBackupV1> =
        runCatching {
            val backup = json.decodeFromString(GhostPinBackupV1.serializer(), rawJson)
            if (replaceExisting) {
                database.favoriteDao().deleteAll()
                database.folderDao().deleteAll()
                database.savedRouteDao().deleteAll()
                database.scheduleDao().deleteAll()
                database.historyDao().deleteAll()
            }

            // Remap folder IDs cleanly when merging or replacing
            val folderIdMap = mutableMapOf<Long, Long>()
            for (folder in backup.folders) {
                val newId = database.folderDao().insert(folder.copy(id = 0L))
                folderIdMap[folder.id] = newId
            }
            for (fav in backup.favorites) {
                val mappedFolderId = fav.folderId?.let { folderIdMap[it] }
                database.favoriteDao().insert(fav.copy(id = 0L, folderId = mappedFolderId))
            }
            for (route in backup.routes) {
                database.savedRouteDao().insert(route.copy(id = 0L))
            }
            for (schedule in backup.schedules) {
                database.scheduleDao().insert(schedule.copy(id = 0L))
            }
            for (entry in backup.history.take(250)) {
                database.historyDao().insert(entry.copy(id = 0L))
            }
            settingsRepository.update { backup.settings }
            backup
        }

    companion object {
        private val codec = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }
        fun encodePayload(payload: GhostPinBackupV1): String = codec.encodeToString(GhostPinBackupV1.serializer(), payload)
        fun decodePayload(raw: String): GhostPinBackupV1 = codec.decodeFromString(GhostPinBackupV1.serializer(), raw)
    }
}
