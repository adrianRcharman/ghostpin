package com.ghostpin.app

import com.ghostpin.app.automation.ScheduleManager
import com.ghostpin.app.data.backup.BackupCrypto
import com.ghostpin.app.data.backup.BackupManager
import com.ghostpin.app.data.backup.BackupMigrator
import com.ghostpin.app.data.backup.GhostPinBackupV1
import com.ghostpin.app.data.db.FavoriteEntity
import com.ghostpin.app.data.db.FolderEntity
import com.ghostpin.app.data.prefs.AppSettings
import com.ghostpin.app.domain.math.GeoJsonBuilder
import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.ZoneOffset
import java.time.ZonedDateTime

class BackupAndScheduleTest {

    @Test
    fun backupJson_v1MigratesCleanlyToV2AndStripsRuntimeFlags() {
        val payload = GhostPinBackupV1(
            version = 1,
            exportedAtEpochMs = 1_700_000_000_000L,
            folders = listOf(FolderEntity(id = 1, name = "Testing", colorHex = "#00D4AA")),
            favorites = listOf(FavoriteEntity(id = 1, name = "HQ", lat = 37.422, lng = -122.084, folderId = 1, tagsCsv = "dev,qa")),
            settings = AppSettings(themeMode = ThemeMode.OLED_BLACK, pollingRateMs = 500L, wasActiveBeforeShutdown = true, localApiEnabled = true)
        )
        val encoded = BackupManager.encodePayload(payload)
        val migrated = BackupMigrator.migrateToLatest(encoded)

        assertEquals(2, migrated.version)
        assertEquals("Testing", migrated.folders.first().name)
        assertEquals("HQ", migrated.favorites.first().name)
        assertEquals(500L, migrated.settings?.pollingRateMs)
        assertEquals(ThemeMode.OLED_BLACK, migrated.settings?.themeMode)
        assertFalse(migrated.settings!!.wasActiveBeforeShutdown)
        assertFalse(migrated.settings!!.localApiEnabled)
    }

    @Test
    fun backupCrypto_encryptDecryptRoundTripAndWrongPassphraseFails() {
        val secretJson = """{"version":2,"folders":[],"favorites":[]}"""
        val encrypted = BackupCrypto.encrypt(secretJson, "correct horse battery staple")
        assertTrue(BackupCrypto.isEncrypted(encrypted))

        val ok = BackupCrypto.decrypt(encrypted, "correct horse battery staple")
        assertTrue(ok.isSuccess)
        assertEquals(secretJson, ok.getOrThrow())

        val bad = BackupCrypto.decrypt(encrypted, "wrong-password")
        assertTrue(bad.isFailure)
    }

    @Test
    fun scheduleNextTrigger_handlesAllWeekdaysAndWrapAround() {
        // Explicit Wednesday 2026-03-04 08:30 UTC (fixes old Calendar.MONDAY=March bug)
        val wednesday = ZonedDateTime.of(2026, 3, 4, 8, 30, 0, 0, ZoneOffset.UTC)
        val nowMs = wednesday.toInstant().toEpochMilli()

        val sameDay = ScheduleManager.computeNextTriggerMillis(9, 0, daysMask = 0b1111111, nowMillis = nowMs, zoneId = ZoneOffset.UTC)
        assertNotNull(sameDay)
        assertEquals(30 * 60 * 1000L, sameDay!! - nowMs)

        // Monday-only mask (bit 0) should wrap forward 5 days to Monday 2026-03-09
        val nextMonday = ScheduleManager.computeNextTriggerMillis(9, 0, daysMask = 1 shl 0, nowMillis = nowMs, zoneId = ZoneOffset.UTC)
        assertNotNull(nextMonday)
        val monZdt = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(nextMonday!!), ZoneOffset.UTC)
        assertEquals(DayOfWeek.MONDAY, monZdt.dayOfWeek)
        assertEquals(9, monZdt.dayOfMonth)

        // Sunday-only mask (bit 6) should pick Sunday 2026-03-08
        val nextSunday = ScheduleManager.computeNextTriggerMillis(9, 0, daysMask = 1 shl 6, nowMillis = nowMs, zoneId = ZoneOffset.UTC)
        val sunZdt = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(nextSunday!!), ZoneOffset.UTC)
        assertEquals(DayOfWeek.SUNDAY, sunZdt.dayOfWeek)
        assertEquals(8, sunZdt.dayOfMonth)

        // Disabled mask returns null
        assertNull(ScheduleManager.computeNextTriggerMillis(9, 0, daysMask = 0, nowMillis = nowMs, zoneId = ZoneOffset.UTC))
    }

    @Test
    fun geoJsonBuilder_producesValidFeatureCollections() {
        val ptJson = GeoJsonBuilder.point(GeoPoint(37.7749, -122.4194))
        assertTrue(ptJson.contains(""""type":"FeatureCollection""""))
        assertTrue(ptJson.contains(""""type":"Point""""))

        val circleJson = GeoJsonBuilder.circlePolygon(GeoPoint(37.7749, -122.4194), 500.0)
        assertTrue(circleJson.contains(""""type":"Polygon""""))

        val lineJson = GeoJsonBuilder.lineString(listOf(GeoPoint(37.0, -122.0), GeoPoint(37.1, -122.1)))
        assertTrue(lineJson.contains(""""type":"LineString""""))
    }
}
