package com.ghostpin.app.data.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.ghostpin.app.domain.model.UseCasePreset

/**
 * Versioned Room schema migrations. Never drop user data on upgrade.
 */
object DatabaseMigrations {

    val MIGRATION_1_2: Migration = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            // 1. Rebuild favorites with ForeignKey(folderId -> folders.id ON DELETE SET NULL) + index
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `favorites_new` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `name` TEXT NOT NULL,
                    `lat` REAL NOT NULL,
                    `lng` REAL NOT NULL,
                    `alt` REAL NOT NULL,
                    `folderId` INTEGER,
                    `colorHex` TEXT NOT NULL,
                    `tagsCsv` TEXT NOT NULL,
                    `notes` TEXT NOT NULL,
                    `createdAt` INTEGER NOT NULL,
                    FOREIGN KEY(`folderId`) REFERENCES `folders`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                INSERT INTO `favorites_new` (`id`, `name`, `lat`, `lng`, `alt`, `folderId`, `colorHex`, `tagsCsv`, `notes`, `createdAt`)
                SELECT `id`, `name`, `lat`, `lng`, `alt`,
                       CASE WHEN `folderId` IS NOT NULL AND `folderId` IN (SELECT `id` FROM `folders`) THEN `folderId` ELSE NULL END,
                       `colorHex`, `tagsCsv`, `notes`, `createdAt`
                FROM `favorites`
                """.trimIndent()
            )
            db.execSQL("DROP TABLE `favorites`")
            db.execSQL("ALTER TABLE `favorites_new` RENAME TO `favorites`")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_favorites_folderId` ON `favorites` (`folderId`)")

            // 2. Add index on history.timestamp
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_history_timestamp` ON `history` (`timestamp`)")

            // 3. Rebuild schedules with ForeignKey(routeId -> saved_routes.id ON DELETE SET NULL) + indexes
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `schedules_new` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `name` TEXT NOT NULL,
                    `hour` INTEGER NOT NULL,
                    `minute` INTEGER NOT NULL,
                    `daysMask` INTEGER NOT NULL,
                    `actionType` TEXT NOT NULL,
                    `targetLat` REAL NOT NULL,
                    `targetLng` REAL NOT NULL,
                    `targetName` TEXT NOT NULL,
                    `routeId` INTEGER,
                    `enabled` INTEGER NOT NULL,
                    FOREIGN KEY(`routeId`) REFERENCES `saved_routes`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                INSERT INTO `schedules_new` (`id`, `name`, `hour`, `minute`, `daysMask`, `actionType`, `targetLat`, `targetLng`, `targetName`, `routeId`, `enabled`)
                SELECT `id`, `name`, `hour`, `minute`, `daysMask`, `actionType`, `targetLat`, `targetLng`, `targetName`,
                       CASE WHEN `routeId` IS NOT NULL AND `routeId` IN (SELECT `id` FROM `saved_routes`) THEN `routeId` ELSE NULL END,
                       `enabled`
                FROM `schedules`
                """.trimIndent()
            )
            db.execSQL("DROP TABLE `schedules`")
            db.execSQL("ALTER TABLE `schedules_new` RENAME TO `schedules`")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_schedules_routeId` ON `schedules` (`routeId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_schedules_enabled` ON `schedules` (`enabled`)")

            // 4. Create profiles table and seed built-in presets
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `profiles` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `name` TEXT NOT NULL,
                    `subtitle` TEXT NOT NULL,
                    `pollingRateMs` INTEGER NOT NULL,
                    `jitterEnabled` INTEGER NOT NULL,
                    `jitterMaxMeters` REAL NOT NULL,
                    `accuracyFluctuationEnabled` INTEGER NOT NULL,
                    `accuracyMinMeters` REAL NOT NULL,
                    `accuracyMaxMeters` REAL NOT NULL,
                    `autoAltitudeEnabled` INTEGER NOT NULL,
                    `manualAltitudeMeters` REAL NOT NULL,
                    `defaultSpeedKmh` REAL NOT NULL,
                    `turnSlowdownsEnabled` INTEGER NOT NULL,
                    `stopPausesEnabled` INTEGER NOT NULL,
                    `intersectionPauseSeconds` REAL NOT NULL,
                    `cooldownEnabled` INTEGER NOT NULL,
                    `vpnMismatchCheckEnabled` INTEGER NOT NULL,
                    `discreetNotification` INTEGER NOT NULL,
                    `isBuiltIn` INTEGER NOT NULL,
                    `createdAt` INTEGER NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_profiles_name` ON `profiles` (`name`)")

            seedDefaultProfiles(db)
        }
    }

    val MIGRATION_2_3: Migration = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `playlists` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `name` TEXT NOT NULL,
                    `loopPlaylist` INTEGER NOT NULL,
                    `createdAt` INTEGER NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `playlist_steps` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `playlistId` INTEGER NOT NULL,
                    `stepOrder` INTEGER NOT NULL,
                    `stepType` TEXT NOT NULL,
                    `label` TEXT NOT NULL,
                    `lat` REAL NOT NULL,
                    `lng` REAL NOT NULL,
                    `routeId` INTEGER,
                    `durationSeconds` INTEGER NOT NULL,
                    `radiusMeters` REAL NOT NULL,
                    `speedKmh` REAL NOT NULL,
                    FOREIGN KEY(`playlistId`) REFERENCES `playlists`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE,
                    FOREIGN KEY(`routeId`) REFERENCES `saved_routes`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_playlist_steps_playlistId` ON `playlist_steps` (`playlistId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_playlist_steps_routeId` ON `playlist_steps` (`routeId`)")

            // Rebuild schedules to add nullable playlistId FK + index while preserving existing rows
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `schedules_v3` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `name` TEXT NOT NULL,
                    `hour` INTEGER NOT NULL,
                    `minute` INTEGER NOT NULL,
                    `daysMask` INTEGER NOT NULL,
                    `actionType` TEXT NOT NULL,
                    `targetLat` REAL NOT NULL,
                    `targetLng` REAL NOT NULL,
                    `targetName` TEXT NOT NULL,
                    `routeId` INTEGER,
                    `playlistId` INTEGER,
                    `enabled` INTEGER NOT NULL,
                    FOREIGN KEY(`routeId`) REFERENCES `saved_routes`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL,
                    FOREIGN KEY(`playlistId`) REFERENCES `playlists`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                INSERT INTO `schedules_v3` (`id`, `name`, `hour`, `minute`, `daysMask`, `actionType`, `targetLat`, `targetLng`, `targetName`, `routeId`, `playlistId`, `enabled`)
                SELECT `id`, `name`, `hour`, `minute`, `daysMask`, `actionType`, `targetLat`, `targetLng`, `targetName`, `routeId`, NULL, `enabled`
                FROM `schedules`
                """.trimIndent()
            )
            db.execSQL("DROP TABLE `schedules`")
            db.execSQL("ALTER TABLE `schedules_v3` RENAME TO `schedules`")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_schedules_routeId` ON `schedules` (`routeId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_schedules_playlistId` ON `schedules` (`playlistId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_schedules_enabled` ON `schedules` (`enabled`)")
        }
    }

    val ALL: Array<Migration> = arrayOf(MIGRATION_1_2, MIGRATION_2_3)

    fun seedDefaultProfiles(db: SupportSQLiteDatabase) {
        val now = System.currentTimeMillis()
        UseCasePreset.entries.forEach { preset ->
            db.execSQL(
                """
                INSERT OR IGNORE INTO `profiles` (
                    `name`, `subtitle`, `pollingRateMs`, `jitterEnabled`, `jitterMaxMeters`,
                    `accuracyFluctuationEnabled`, `accuracyMinMeters`, `accuracyMaxMeters`,
                    `autoAltitudeEnabled`, `manualAltitudeMeters`, `defaultSpeedKmh`,
                    `turnSlowdownsEnabled`, `stopPausesEnabled`, `intersectionPauseSeconds`,
                    `cooldownEnabled`, `vpnMismatchCheckEnabled`, `discreetNotification`,
                    `isBuiltIn`, `createdAt`
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                arrayOf<Any>(
                    preset.label,
                    preset.subtitle,
                    preset.pollingMs,
                    if (preset.jitterEnabled) 1 else 0,
                    preset.jitterMeters,
                    if (preset.accuracyFluctuation) 1 else 0,
                    3.0,
                    12.0,
                    if (preset.autoAltitude) 1 else 0,
                    15.0,
                    preset.defaultSpeedKmh,
                    1,
                    1,
                    2.5,
                    if (preset.cooldownEnabled) 1 else 0,
                    if (preset.vpnCheckEnabled) 1 else 0,
                    if (preset.discreetNotification) 1 else 0,
                    1,
                    now
                )
            )
        }
    }

    fun builtInProfileEntities(): List<ProfileEntity> = UseCasePreset.entries.map { preset ->
        ProfileEntity(
            name = preset.label,
            subtitle = preset.subtitle,
            pollingRateMs = preset.pollingMs,
            jitterEnabled = preset.jitterEnabled,
            jitterMaxMeters = preset.jitterMeters,
            accuracyFluctuationEnabled = preset.accuracyFluctuation,
            accuracyMinMeters = 3.0f,
            accuracyMaxMeters = 12.0f,
            autoAltitudeEnabled = preset.autoAltitude,
            manualAltitudeMeters = 15.0,
            defaultSpeedKmh = preset.defaultSpeedKmh,
            turnSlowdownsEnabled = true,
            stopPausesEnabled = true,
            intersectionPauseSeconds = 2.5,
            cooldownEnabled = preset.cooldownEnabled,
            vpnMismatchCheckEnabled = preset.vpnCheckEnabled,
            discreetNotification = preset.discreetNotification,
            isBuiltIn = true
        )
    }
}
