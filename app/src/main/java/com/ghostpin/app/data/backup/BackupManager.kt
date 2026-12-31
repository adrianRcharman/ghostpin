package com.ghostpin.app.data.backup

import androidx.room.withTransaction
import com.ghostpin.app.automation.ScheduleManager
import com.ghostpin.app.data.db.GhostPinDatabase
import com.ghostpin.app.data.db.ScheduleEntity
import com.ghostpin.app.domain.ports.SettingsStore
import kotlinx.serialization.json.Json

class BackupManager(
    private val database: GhostPinDatabase,
    private val settingsRepository: SettingsStore,
    private val scheduleManager: ScheduleManager? = null
) {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    suspend fun exportToJson(options: BackupExportOptions = BackupExportOptions()): String {
        val rawSettings = if (options.includeSettings) {
            val s = settingsRepository.current()
            if (options.excludeSecrets) {
                s.copy(
                    automationApiKey = "",
                    localApiToken = "",
                    wasActiveBeforeShutdown = false,
                    localApiEnabled = false
                )
            } else {
                s.copy(
                    wasActiveBeforeShutdown = false,
                    localApiEnabled = false
                )
            }
        } else null

        val payload = GhostPinBackupV2(
            version = GhostPinBackupV2.CURRENT_SCHEMA_VERSION,
            exportedAtEpochMs = System.currentTimeMillis(),
            folders = if (options.includeFavoritesAndFolders) database.folderDao().getAll() else emptyList(),
            favorites = if (options.includeFavoritesAndFolders) database.favoriteDao().getAll() else emptyList(),
            routes = if (options.includeRoutes) database.savedRouteDao().getAll() else emptyList(),
            schedules = if (options.includeSchedules) database.scheduleDao().getAll() else emptyList(),
            playlists = if (options.includeRoutes) database.playlistDao().getAll() else emptyList(),
            playlistSteps = if (options.includeRoutes) database.playlistDao().getAllSteps() else emptyList(),
            profiles = if (options.includeProfiles) database.profileDao().getAll().filter { !it.isBuiltIn } else emptyList(),
            history = if (options.includeHistory) database.historyDao().getAll() else emptyList(),
            settings = rawSettings
        )
        val encoded = json.encodeToString(GhostPinBackupV2.serializer(), payload)
        return if (options.passphrase.isNotBlank()) {
            BackupCrypto.encrypt(encoded, options.passphrase)
        } else {
            encoded
        }
    }

    suspend fun importFromJson(
        rawJson: String,
        replaceExisting: Boolean = false
    ): Result<GhostPinBackupV2> = importFromJson(rawJson, BackupImportOptions(replaceExisting = replaceExisting))

    suspend fun importFromJson(
        rawInput: String,
        options: BackupImportOptions
    ): Result<GhostPinBackupV2> = runCatching {
        val decryptedJson = if (BackupCrypto.isEncrypted(rawInput)) {
            BackupCrypto.decrypt(rawInput, options.passphrase).getOrThrow()
        } else {
            rawInput
        }

        val backup = BackupMigrator.migrateToLatest(decryptedJson)
        val obsoleteScheduleIds = mutableListOf<Long>()
        val restoredSchedules = mutableListOf<ScheduleEntity>()

        database.withTransaction {
            if (options.replaceExisting) {
                if (options.includeSchedules) {
                    obsoleteScheduleIds.addAll(database.scheduleDao().getAll().map { it.id })
                    database.scheduleDao().deleteAll()
                }
                if (options.includeFavoritesAndFolders) {
                    database.favoriteDao().deleteAll()
                    database.folderDao().deleteAll()
                }
                if (options.includeRoutes) {
                    database.playlistDao().deleteAllSteps()
                    database.playlistDao().deleteAll()
                    database.savedRouteDao().deleteAll()
                }
                if (options.includeProfiles) {
                    database.profileDao().getAll()
                        .filter { !it.isBuiltIn }
                        .forEach { database.profileDao().delete(it) }
                }
                if (options.includeHistory) {
                    database.historyDao().deleteAll()
                }
            }

            // Remap folder IDs cleanly when merging or replacing
            val folderIdMap = mutableMapOf<Long, Long>()
            if (options.includeFavoritesAndFolders) {
                for (folder in backup.folders) {
                    val newId = database.folderDao().insert(folder.copy(id = 0L))
                    folderIdMap[folder.id] = newId
                }
                for (fav in backup.favorites) {
                    val mappedFolderId = fav.folderId?.let { folderIdMap[it] }
                    database.favoriteDao().insert(fav.copy(id = 0L, folderId = mappedFolderId))
                }
            }

            // Remap route IDs so ScheduleEntity.routeId stays valid
            val routeIdMap = mutableMapOf<Long, Long>()
            if (options.includeRoutes) {
                for (route in backup.routes) {
                    val newId = database.savedRouteDao().insert(route.copy(id = 0L))
                    routeIdMap[route.id] = newId
                }
            }

            val playlistIdMap = mutableMapOf<Long, Long>()
            if (options.includeRoutes && backup.playlists.isNotEmpty()) {
                for (pl in backup.playlists) {
                    val newPlId = database.playlistDao().insert(pl.copy(id = 0L))
                    playlistIdMap[pl.id] = newPlId
                }
                val remappedSteps = backup.playlistSteps.mapNotNull { step ->
                    val newPlId = playlistIdMap[step.playlistId] ?: return@mapNotNull null
                    step.copy(
                        id = 0L,
                        playlistId = newPlId,
                        routeId = step.routeId?.let { routeIdMap[it] }
                    )
                }
                if (remappedSteps.isNotEmpty()) {
                    database.playlistDao().insertSteps(remappedSteps)
                }
            }

            if (options.includeSchedules) {
                for (schedule in backup.schedules) {
                    val mappedRouteId = if (schedule.actionType == "START_ROUTE") {
                        schedule.routeId?.let { routeIdMap[it] }
                    } else {
                        null
                    }
                    val mappedPlaylistId = if (schedule.actionType == "START_PLAYLIST") {
                        schedule.playlistId?.let { playlistIdMap[it] }
                    } else {
                        null
                    }
                    val safeEnabled = when {
                        schedule.actionType == "START_ROUTE" && mappedRouteId == null -> false
                        schedule.actionType == "START_PLAYLIST" && mappedPlaylistId == null -> false
                        else -> schedule.enabled
                    }
                    val inserted = schedule.copy(
                        id = 0L,
                        routeId = mappedRouteId,
                        playlistId = mappedPlaylistId,
                        enabled = safeEnabled
                    )
                    val newId = database.scheduleDao().insert(inserted)
                    restoredSchedules.add(inserted.copy(id = newId))
                }
            }

            if (options.includeProfiles) {
                for (profile in backup.profiles) {
                    val existing = database.profileDao().getByName(profile.name)
                    if (existing == null || !existing.isBuiltIn) {
                        database.profileDao().insert(profile.copy(id = existing?.id ?: 0L, isBuiltIn = false))
                    }
                }
            }

            if (options.includeHistory) {
                for (entry in backup.history.take(500)) {
                    database.historyDao().insert(entry.copy(id = 0L))
                }
                database.historyDao().trimToLimit(500)
            }
        }

        // Settings update happens after DB transaction succeeds
        if (options.includeSettings && backup.settings != null) {
            settingsRepository.update { current ->
                backup.settings.copy(
                    // Preserve local secrets if backup redacted them
                    automationApiKey = backup.settings.automationApiKey.ifEmpty { current.automationApiKey },
                    localApiToken = backup.settings.localApiToken.ifEmpty { current.localApiToken },
                    wasActiveBeforeShutdown = false,
                    localApiEnabled = false
                )
            }
        }

        // Cancel obsolete alarms and re-arm restored enabled schedules
        scheduleManager?.let { mgr ->
            obsoleteScheduleIds.forEach { mgr.cancel(it) }
            restoredSchedules.filter { it.enabled }.forEach { mgr.schedule(it) }
        }

        backup
    }

    companion object {
        private val codec = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }
        fun encodePayload(payload: GhostPinBackupV1): String = codec.encodeToString(GhostPinBackupV1.serializer(), payload)
        fun encodePayloadV2(payload: GhostPinBackupV2): String = codec.encodeToString(GhostPinBackupV2.serializer(), payload)
        fun decodePayload(raw: String): GhostPinBackupV1 = codec.decodeFromString(GhostPinBackupV1.serializer(), raw)
        fun decodePayloadV2(raw: String): GhostPinBackupV2 = BackupMigrator.migrateToLatest(raw)
    }
}
