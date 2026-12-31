package com.ghostpin.app

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ghostpin.app.data.db.DatabaseMigrations
import com.ghostpin.app.data.db.GhostPinDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DatabaseMigrationInstrumentedTest {

    private val testDb = "migration-test-ghostpin"

    @get:Rule
    val helper: MigrationTestHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        GhostPinDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory()
    )

    @Test
    fun migrate1To2_preservesExistingDataAndCreatesProfiles() {
        helper.createDatabase(testDb, 1).apply {
            execSQL("INSERT INTO `folders` (`id`, `name`, `colorHex`, `createdAt`) VALUES (1, 'Work', '#00D4AA', 100)")
            execSQL("INSERT INTO `favorites` (`id`, `name`, `lat`, `lng`, `alt`, `folderId`, `colorHex`, `tagsCsv`, `notes`, `createdAt`) VALUES (10, 'HQ', 37.77, -122.42, 0.0, 1, '#00D4AA', '', '', 101)")
            close()
        }

        val db = helper.runMigrationsAndValidate(testDb, 2, true, DatabaseMigrations.MIGRATION_1_2)
        db.query("SELECT name, folderId FROM favorites WHERE id = 10").use { c ->
            assertEquals(1, c.count)
            c.moveToFirst()
            assertEquals("HQ", c.getString(0))
            assertEquals(1L, c.getLong(1))
        }
        db.query("SELECT COUNT(*) FROM profiles WHERE isBuiltIn = 1").use { c ->
            c.moveToFirst()
            assertTrue(c.getInt(0) >= 5)
        }
        db.close()
    }

    @Test
    fun migrate2To3_createsPlaylistTablesAndSchedulePlaylistColumn() {
        helper.createDatabase(testDb, 2).apply {
            execSQL("INSERT INTO `saved_routes` (`id`, `name`, `waypointsJson`, `snappedPointsJson`, `totalDistanceMeters`, `defaultSpeedKmh`, `loopMode`, `routingProfile`, `snapToRoads`, `createdAt`) VALUES (1, 'Loop', '[]', '[]', 500.0, 5.0, 'STOP', 'FOOT', 1, 100)")
            execSQL("INSERT INTO `schedules` (`id`, `name`, `hour`, `minute`, `daysMask`, `actionType`, `targetLat`, `targetLng`, `targetName`, `routeId`, `enabled`) VALUES (2, 'AM', 8, 30, 127, 'START_ROUTE', 0.0, 0.0, '', 1, 1)")
            close()
        }

        val db = helper.runMigrationsAndValidate(testDb, 3, true, DatabaseMigrations.MIGRATION_2_3)
        db.query("SELECT name, playlistId FROM schedules WHERE id = 2").use { c ->
            assertEquals(1, c.count)
            c.moveToFirst()
            assertEquals("AM", c.getString(0))
            assertTrue(c.isNull(1))
        }
        db.close()
    }

    @Test
    fun migrateAll_1To3_opensCleanlyWithRoom() {
        helper.createDatabase(testDb, 1).close()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        Room.databaseBuilder(context, GhostPinDatabase::class.java, testDb)
            .addMigrations(DatabaseMigrations.MIGRATION_1_2, DatabaseMigrations.MIGRATION_2_3)
            .build().apply {
                openHelper.writableDatabase.close()
                close()
            }
    }
}
