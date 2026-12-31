package com.ghostpin.app.data.backup

import com.ghostpin.app.data.db.FavoriteEntity
import com.ghostpin.app.data.db.FolderEntity
import com.ghostpin.app.data.db.HistoryEntity
import com.ghostpin.app.data.db.PlaylistEntity
import com.ghostpin.app.data.db.PlaylistStepEntity
import com.ghostpin.app.data.db.ProfileEntity
import com.ghostpin.app.data.db.SavedRouteEntity
import com.ghostpin.app.data.db.ScheduleEntity
import com.ghostpin.app.data.prefs.AppSettings
import kotlinx.serialization.Serializable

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

@Serializable
data class GhostPinBackupV2(
    val version: Int = CURRENT_SCHEMA_VERSION,
    val exportedAtEpochMs: Long = System.currentTimeMillis(),
    val folders: List<FolderEntity> = emptyList(),
    val favorites: List<FavoriteEntity> = emptyList(),
    val routes: List<SavedRouteEntity> = emptyList(),
    val schedules: List<ScheduleEntity> = emptyList(),
    val playlists: List<PlaylistEntity> = emptyList(),
    val playlistSteps: List<PlaylistStepEntity> = emptyList(),
    val profiles: List<ProfileEntity> = emptyList(),
    val history: List<HistoryEntity> = emptyList(),
    val settings: AppSettings? = null
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 2
    }
}

data class BackupExportOptions(
    val includeFavoritesAndFolders: Boolean = true,
    val includeRoutes: Boolean = true,
    val includeSchedules: Boolean = true,
    val includeProfiles: Boolean = true,
    val includeHistory: Boolean = true,
    val includeSettings: Boolean = true,
    val excludeSecrets: Boolean = true,
    val passphrase: String = ""
)

data class BackupImportOptions(
    val replaceExisting: Boolean = false,
    val includeFavoritesAndFolders: Boolean = true,
    val includeRoutes: Boolean = true,
    val includeSchedules: Boolean = true,
    val includeProfiles: Boolean = true,
    val includeHistory: Boolean = true,
    val includeSettings: Boolean = true,
    val passphrase: String = ""
)
