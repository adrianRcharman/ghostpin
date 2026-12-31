package com.ghostpin.app

import android.app.Application
import com.ghostpin.app.data.db.FavoriteEntity
import com.ghostpin.app.domain.geo.CsvFavoritesCodec
import com.ghostpin.app.domain.geo.GeoJsonFormatCodec
import com.ghostpin.app.domain.geo.KmlFormatCodec
import com.ghostpin.app.domain.geo.TcxFormatCodec
import com.ghostpin.app.domain.gpx.GpxCodec
import com.ghostpin.app.domain.model.RoutePoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class GeoFormatCodecsTest {

    @Test
    fun gpxCodec_rejectsDoctypeAndXxe() {
        val malicious = """
            <?xml version="1.0"?>
            <!DOCTYPE foo [ <!ENTITY xxe SYSTEM "file:///etc/passwd"> ]>
            <gpx version="1.1"><trk><name>&xxe;</name><trkseg><trkpt lat="37.0" lon="-122.0"/></trkseg></trk></gpx>
        """.trimIndent()
        val res = GpxCodec.parse(malicious)
        assertTrue(res.isFailure)
    }

    @Test
    fun gpxCodec_preservesRouteNameTimestampsAndPauseSeconds() {
        val points = listOf(
            RoutePoint(37.7749, -122.4194, 15.0, pauseSeconds = 0.0, name = "Start", timestampEpochMs = 1_700_000_000_000L),
            RoutePoint(37.7759, -122.4184, 25.0, pauseSeconds = 4.5, name = "Stop", timestampEpochMs = 1_700_000_030_000L)
        )
        val xml = GpxCodec.export("Morning Loop", points)
        val parsed = GpxCodec.parse(xml).getOrThrow()

        assertEquals("Morning Loop", parsed.name)
        assertEquals(2, parsed.points.size)
        assertEquals(1_700_000_000_000L, parsed.points[0].timestampEpochMs)
        assertEquals(4.5, parsed.points[1].pauseSeconds, 1e-2)
        assertEquals("Stop", parsed.points[1].name)
    }

    @Test
    fun kmlAndKmz_roundTripWorks() {
        val pts = listOf(
            RoutePoint(37.7749, -122.4194, 10.0),
            RoutePoint(37.7800, -122.4100, 30.0)
        )
        val kml = KmlFormatCodec.exportRoute("KML Test", pts)
        val parsedKml = KmlFormatCodec.parseRoute(kml).getOrThrow()
        assertEquals("KML Test", parsedKml.name)
        assertEquals(2, parsedKml.points.size)

        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("doc.kml"))
            zos.write(kml.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        val parsedKmz = KmlFormatCodec.parseKmzBytes(baos.toByteArray()).getOrThrow()
        assertEquals("kmz", parsedKmz.formatId)
        assertEquals(2, parsedKmz.points.size)
    }

    @Test
    fun geoJsonAndCsvFavorites_roundTripWorks() {
        val favs = listOf(
            FavoriteEntity(name = "Cafe, Downtown", lat = 37.78, lng = -122.41, alt = 12.0, colorHex = "#00D4AA", tagsCsv = "coffee,wifi", notes = "Said \"hi\"")
        )
        val csv = CsvFavoritesCodec.export(favs)
        val parsedCsv = CsvFavoritesCodec.parse(csv).getOrThrow()
        assertEquals(1, parsedCsv.size)
        assertEquals("Cafe, Downtown", parsedCsv[0].name)
        assertEquals("Said \"hi\"", parsedCsv[0].notes)

        val geoJson = GeoJsonFormatCodec.exportFavorites(favs)
        val parsedGj = GeoJsonFormatCodec.parseFavorites(geoJson).getOrThrow()
        assertEquals(1, parsedGj.size)
        assertEquals("Cafe, Downtown", parsedGj[0].name)
    }

    @Test
    fun tcx_parsesTrackpoints() {
        val tcx = """
            <TrainingCenterDatabase>
              <Activities><Activity><Id>Run1</Id><Lap><Track>
                <Trackpoint><Time>2026-01-01T10:00:00Z</Time><Position><LatitudeDegrees>37.77</LatitudeDegrees><LongitudeDegrees>-122.42</LongitudeDegrees></Position><AltitudeMeters>15</AltitudeMeters></Trackpoint>
                <Trackpoint><Time>2026-01-01T10:01:00Z</Time><Position><LatitudeDegrees>37.78</LatitudeDegrees><LongitudeDegrees>-122.41</LongitudeDegrees></Position><AltitudeMeters>20</AltitudeMeters></Trackpoint>
              </Track></Lap></Activity></Activities>
            </TrainingCenterDatabase>
        """.trimIndent()
        val parsed = TcxFormatCodec.parseRoute(tcx).getOrThrow()
        assertEquals(2, parsed.points.size)
        assertEquals(15.0, parsed.points[0].alt, 1e-3)
    }
}
