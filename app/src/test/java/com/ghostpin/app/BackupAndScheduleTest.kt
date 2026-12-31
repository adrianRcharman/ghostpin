package com.ghostpin.app

import com.ghostpin.app.automation.ScheduleManager
import com.ghostpin.app.data.backup.BackupManager
import com.ghostpin.app.data.backup.GhostPinBackupV1
import com.ghostpin.app.data.db.FavoriteEntity
import com.ghostpin.app.data.db.FolderEntity
import com.ghostpin.app.data.prefs.AppSettings
import com.ghostpin.app.domain.math.GeoJsonBuilder
import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class BackupAndScheduleTest {

    @Test
    fun backupJson_roundTripPreservesFoldersFavoritesAndSettings() {
        val payload = GhostPinBackupV1(
            version = 1,
            exportedAtEpochMs = 1_700_000_000_000L,
            folders = listOf(FolderEntity(id = 1, name = "Testing", colorHex = "#00D4AA")),
            favorites = listOf(FavoriteEntity(id = 1, name = "HQ", lat = 37.422, lng = -122.084, folderId = 1, tagsCsv = "dev,qa")),
            settings = AppSettings(themeMode = ThemeMode.OLED_BLACK, pollingRateMs = 500L)
        )
        val encoded = BackupManager.encodePayload(payload)
        val decoded = BackupManager.decodePayload(encoded)

        assertEquals(1, decoded.version)
        assertEquals("Testing", decoded.folders.first().name)
        assertEquals("HQ", decoded.favorites.first().name)
        assertEquals(500L, decoded.settings.pollingRateMs)
        assertEquals(ThemeMode.OLED_BLACK, decoded.settings.themeMode)
    }

    @Test
    fun scheduleNextTrigger_computesFutureTimestamp() {
        val now = Calendar.getInstance().apply {
            set(2026, Calendar.MONDAY, 4, 8, 30, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val next = ScheduleManager.computeNextTriggerMillis(9, 0, daysMask = 0b1111111, nowMillis = now)
        assertNotNull(next)
        assertTrue(next!! > now)
        assertEquals(30 * 60 * 1000L, next - now)

        assertNull(ScheduleManager.computeNextTriggerMillis(9, 0, daysMask = 0, nowMillis = now))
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
