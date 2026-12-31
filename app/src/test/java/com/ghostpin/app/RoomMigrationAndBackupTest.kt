package com.ghostpin.app

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.ghostpin.app.data.backup.BackupExportOptions
import com.ghostpin.app.data.backup.BackupImportOptions
import com.ghostpin.app.data.backup.BackupManager
import com.ghostpin.app.data.db.DatabaseMigrations
import com.ghostpin.app.data.db.FavoriteEntity
import com.ghostpin.app.data.db.FolderEntity
import com.ghostpin.app.data.db.GhostPinDatabase
import com.ghostpin.app.data.db.HistoryEntity
import com.ghostpin.app.data.db.ProfileEntity
import com.ghostpin.app.data.db.SavedRouteEntity
import com.ghostpin.app.data.db.ScheduleEntity
import com.ghostpin.app.data.prefs.AppSettings
import com.ghostpin.app.data.repository.RoomHistoryRepository
import com.ghostpin.app.domain.model.UseCasePreset
import com.ghostpin.app.domain.ports.SettingsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.stopKoin
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class RoomMigrationAndBackupTest {

    private lateinit var db: GhostPinDatabase
    private lateinit var settingsFlow: MutableStateFlow<AppSettings>
    private lateinit var fakeSettings: SettingsStore

    @Before
    fun setup() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(ctx, GhostPinDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        settingsFlow = MutableStateFlow(
            AppSettings(automationApiKey = "SECRET_KEY_123", localApiToken = "SECRET_TOK_456")
        )
        fakeSettings = object : SettingsStore {
            override val settingsFlow: StateFlow<AppSettings> = this@RoomMigrationAndBackupTest.settingsFlow
            override suspend fun current(): AppSettings = this@RoomMigrationAndBackupTest.settingsFlow.value
            override suspend fun update(transform: (AppSettings) -> AppSettings) {
                this@RoomMigrationAndBackupTest.settingsFlow.value = transform(this@RoomMigrationAndBackupTest.settingsFlow.value)
            }
            override suspend fun applyUseCasePreset(preset: UseCasePreset) = Unit
            override suspend fun applyProfile(profile: ProfileEntity) = Unit
        }
    }

    @After
    fun teardown() {
        db.close()
        stopKoin()
    }

    @Test
    fun backupManager_redactsSecretsAndRemapsFolderAndRouteForeignKeys() = runTest {
        val folderId = db.folderDao().insert(FolderEntity(name = "Work"))
        db.favoriteDao().insert(FavoriteEntity(name = "Office", lat = 37.7, lng = -122.4, folderId = folderId))
        val routeId = db.savedRouteDao().insert(
            SavedRouteEntity(
                name = "Commute",
                waypointsJson = "[]",
                snappedPointsJson = "[]",
                totalDistanceMeters = 1000.0
            )
        )
        db.scheduleDao().insert(
            ScheduleEntity(
                name = "Morning Run",
                hour = 8,
                minute = 0,
                actionType = "START_ROUTE",
                routeId = routeId,
                enabled = true
            )
        )

        val mgr = BackupManager(db, fakeSettings, scheduleManager = null)
        val exported = mgr.exportToJson(BackupExportOptions(excludeSecrets = true, passphrase = "pw123"))
        assertFalse(exported.contains("SECRET_KEY_123"))
        assertFalse(exported.contains("SECRET_TOK_456"))

        // Import with replaceExisting=true into fresh tables
        val restored = mgr.importFromJson(exported, BackupImportOptions(replaceExisting = true, passphrase = "pw123"))
        assertTrue(restored.isSuccess)

        val newFolders = db.folderDao().getAll()
        val newFavs = db.favoriteDao().getAll()
        val newRoutes = db.savedRouteDao().getAll()
        val newSchedules = db.scheduleDao().getAll()

        assertEquals(1, newFolders.size)
        assertEquals(newFolders.first().id, newFavs.first().folderId)
        assertEquals(1, newRoutes.size)
        assertNotNull(newSchedules.first().routeId)
        assertEquals(newRoutes.first().id, newSchedules.first().routeId)
        assertTrue(newSchedules.first().enabled)
    }

    @Test
    fun historyRepository_trimsRowsToLimit() = runTest {
        val repo = RoomHistoryRepository(db)
        repeat(510) { idx ->
            repo.insert(HistoryEntity(name = "Jump $idx", lat = 37.0, lng = -122.0, timestamp = idx.toLong()))
        }
        val rows = db.historyDao().getAll()
        assertEquals(RoomHistoryRepository.MAX_HISTORY_ROWS, rows.size)
    }

    @Test
    fun migration1To2_preservesDataAddsIndexesAndSeedsProfiles() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_v1_to_v2_test.db"
        ctx.deleteDatabase(dbName)

        val callback = object : SupportSQLiteOpenHelper.Callback(1) {
            override fun onCreate(sqlDb: SupportSQLiteDatabase) {
                sqlDb.execSQL("CREATE TABLE IF NOT EXISTS `folders` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `colorHex` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)")
                sqlDb.execSQL("CREATE TABLE IF NOT EXISTS `favorites` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `lat` REAL NOT NULL, `lng` REAL NOT NULL, `alt` REAL NOT NULL, `folderId` INTEGER, `colorHex` TEXT NOT NULL, `tagsCsv` TEXT NOT NULL, `notes` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)")
                sqlDb.execSQL("CREATE TABLE IF NOT EXISTS `history` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `lat` REAL NOT NULL, `lng` REAL NOT NULL, `type` TEXT NOT NULL, `distanceJumpedMeters` REAL NOT NULL, `timestamp` INTEGER NOT NULL)")
                sqlDb.execSQL("CREATE TABLE IF NOT EXISTS `saved_routes` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `waypointsJson` TEXT NOT NULL, `snappedPointsJson` TEXT NOT NULL, `totalDistanceMeters` REAL NOT NULL, `defaultSpeedKmh` REAL NOT NULL, `loopMode` TEXT NOT NULL, `routingProfile` TEXT NOT NULL, `snapToRoads` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL)")
                sqlDb.execSQL("CREATE TABLE IF NOT EXISTS `schedules` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `hour` INTEGER NOT NULL, `minute` INTEGER NOT NULL, `daysMask` INTEGER NOT NULL, `actionType` TEXT NOT NULL, `targetLat` REAL NOT NULL, `targetLng` REAL NOT NULL, `targetName` TEXT NOT NULL, `routeId` INTEGER, `enabled` INTEGER NOT NULL)")
                sqlDb.execSQL("INSERT INTO `folders` (`id`, `name`, `colorHex`, `createdAt`) VALUES (1, 'Home', '#00FF00', 100)")
                sqlDb.execSQL("INSERT INTO `favorites` (`id`, `name`, `lat`, `lng`, `alt`, `folderId`, `colorHex`, `tagsCsv`, `notes`, `createdAt`) VALUES (10, 'Park', 37.7, -122.4, 5.0, 1, '#FF0000', 'tag', 'note', 101)")
                sqlDb.execSQL("INSERT INTO `favorites` (`id`, `name`, `lat`, `lng`, `alt`, `folderId`, `colorHex`, `tagsCsv`, `notes`, `createdAt`) VALUES (11, 'Orphan', 37.8, -122.5, 0.0, 999, '#0000FF', '', '', 102)")
                sqlDb.execSQL("INSERT INTO `history` (`id`, `name`, `lat`, `lng`, `type`, `distanceJumpedMeters`, `timestamp`) VALUES (20, 'Jump1', 37.7, -122.4, 'TELEPORT', 500.0, 200)")
                sqlDb.execSQL("INSERT INTO `saved_routes` (`id`, `name`, `waypointsJson`, `snappedPointsJson`, `totalDistanceMeters`, `defaultSpeedKmh`, `loopMode`, `routingProfile`, `snapToRoads`, `createdAt`) VALUES (30, 'Loop', '[]', '[]', 1200.0, 5.0, 'STOP', 'FOOT', 1, 300)")
                sqlDb.execSQL("INSERT INTO `schedules` (`id`, `name`, `hour`, `minute`, `daysMask`, `actionType`, `targetLat`, `targetLng`, `targetName`, `routeId`, `enabled`) VALUES (40, 'AM', 7, 30, 127, 'START_ROUTE', 37.7, -122.4, 'Loop', 30, 1)")
                sqlDb.execSQL("INSERT INTO `schedules` (`id`, `name`, `hour`, `minute`, `daysMask`, `actionType`, `targetLat`, `targetLng`, `targetName`, `routeId`, `enabled`) VALUES (41, 'OrphanSched', 8, 0, 127, 'START_ROUTE', 0.0, 0.0, '', 888, 0)")
            }

            override fun onUpgrade(sqlDb: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }

        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(ctx)
                .name(dbName)
                .callback(callback)
                .build()
        )
        val sqlDb = helper.writableDatabase
        DatabaseMigrations.MIGRATION_1_2.migrate(sqlDb)

        // Verify rows survived and dangling FKs were nulled cleanly
        sqlDb.query("SELECT id, name, folderId FROM favorites ORDER BY id").use { c ->
            assertEquals(2, c.count)
            c.moveToFirst()
            assertEquals(10L, c.getLong(0))
            assertEquals("Park", c.getString(1))
            assertEquals(1L, c.getLong(2))
            c.moveToNext()
            assertEquals(11L, c.getLong(0))
            assertEquals("Orphan", c.getString(1))
            assertTrue(c.isNull(2))
        }

        sqlDb.query("SELECT id, name FROM history").use { c ->
            assertEquals(1, c.count)
            c.moveToFirst()
            assertEquals("Jump1", c.getString(1))
        }

        sqlDb.query("SELECT id, routeId FROM schedules ORDER BY id").use { c ->
            assertEquals(2, c.count)
            c.moveToFirst()
            assertEquals(30L, c.getLong(1))
            c.moveToNext()
            assertTrue(c.isNull(1))
        }

        // Verify indexes exist
        val indexNames = mutableSetOf<String>()
        sqlDb.query("SELECT name FROM sqlite_master WHERE type='index'").use { c ->
            while (c.moveToNext()) indexNames += c.getString(0)
        }
        assertTrue(indexNames.contains("index_favorites_folderId"))
        assertTrue(indexNames.contains("index_history_timestamp"))
        assertTrue(indexNames.contains("index_schedules_routeId"))
        assertTrue(indexNames.contains("index_schedules_enabled"))
        assertTrue(indexNames.contains("index_profiles_name"))

        // Verify 5 built-in profiles were seeded
        sqlDb.query("SELECT COUNT(*) FROM profiles WHERE isBuiltIn = 1").use { c ->
            c.moveToFirst()
            assertEquals(UseCasePreset.entries.size, c.getInt(0))
        }

        helper.close()
        ctx.deleteDatabase(dbName)
    }

    @Test
    fun migration2To3_createsPlaylistsTablesAndAddsSchedulePlaylistFk() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_v2_to_v3_test.db"
        ctx.deleteDatabase(dbName)

        val callback = object : SupportSQLiteOpenHelper.Callback(2) {
            override fun onCreate(sqlDb: SupportSQLiteDatabase) {
                sqlDb.execSQL("CREATE TABLE IF NOT EXISTS `saved_routes` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `waypointsJson` TEXT NOT NULL, `snappedPointsJson` TEXT NOT NULL, `totalDistanceMeters` REAL NOT NULL, `defaultSpeedKmh` REAL NOT NULL, `loopMode` TEXT NOT NULL, `routingProfile` TEXT NOT NULL, `snapToRoads` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL)")
                sqlDb.execSQL("CREATE TABLE IF NOT EXISTS `schedules` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `hour` INTEGER NOT NULL, `minute` INTEGER NOT NULL, `daysMask` INTEGER NOT NULL, `actionType` TEXT NOT NULL, `targetLat` REAL NOT NULL, `targetLng` REAL NOT NULL, `targetName` TEXT NOT NULL, `routeId` INTEGER, `enabled` INTEGER NOT NULL, FOREIGN KEY(`routeId`) REFERENCES `saved_routes`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL)")
                sqlDb.execSQL("INSERT INTO `schedules` (`id`, `name`, `hour`, `minute`, `daysMask`, `actionType`, `targetLat`, `targetLng`, `targetName`, `routeId`, `enabled`) VALUES (1, 'Daily', 9, 0, 127, 'START_PIN', 37.7, -122.4, 'SF', NULL, 1)")
            }

            override fun onUpgrade(sqlDb: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }

        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(ctx)
                .name(dbName)
                .callback(callback)
                .build()
        )
        val sqlDb = helper.writableDatabase
        DatabaseMigrations.MIGRATION_2_3.migrate(sqlDb)

        sqlDb.query("SELECT id, name, playlistId FROM schedules").use { c ->
            assertEquals(1, c.count)
            c.moveToFirst()
            assertEquals(1L, c.getLong(0))
            assertEquals("Daily", c.getString(1))
            assertTrue(c.isNull(2))
        }

        val indexNames = mutableSetOf<String>()
        sqlDb.query("SELECT name FROM sqlite_master WHERE type='index'").use { c ->
            while (c.moveToNext()) indexNames += c.getString(0)
        }
        assertTrue(indexNames.contains("index_playlist_steps_playlistId"))
        assertTrue(indexNames.contains("index_playlist_steps_routeId"))
        assertTrue(indexNames.contains("index_schedules_playlistId"))

        helper.close()
        ctx.deleteDatabase(dbName)
    }
}
