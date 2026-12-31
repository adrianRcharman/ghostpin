package com.ghostpin.app

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import com.ghostpin.app.engine.tiles.LocalTileServer
import com.ghostpin.app.engine.tiles.MbTilesReader
import com.ghostpin.app.engine.tiles.PmTilesReader
import com.ghostpin.app.engine.tiles.TileArchiveMetadata
import com.ghostpin.app.engine.tiles.TileArchiveReader
import com.ghostpin.app.engine.tiles.TileData
import com.ghostpin.app.engine.tiles.configureTileServerRoutes
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class LocalTileServerTest {

    @Test
    fun mbTilesReader_flipsTmsYCoordinateAndReadsMetadata() {
        val temp = File.createTempFile("test_map", ".mbtiles")
        try {
            val db = SQLiteDatabase.openOrCreateDatabase(temp, null)
            db.execSQL("CREATE TABLE metadata (name TEXT, value TEXT)")
            db.execSQL("CREATE TABLE tiles (zoom_level INTEGER, tile_column INTEGER, tile_row INTEGER, tile_data BLOB)")
            db.execSQL("INSERT INTO metadata VALUES ('name', 'Test MBTiles')")
            db.execSQL("INSERT INTO metadata VALUES ('format', 'png')")
            db.execSQL("INSERT INTO metadata VALUES ('minzoom', '0')")
            db.execSQL("INSERT INTO metadata VALUES ('maxzoom', '5')")
            // z=2, x=1, xyzY=1 => tmsY = (1<<2)-1-1 = 2
            val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
            val stmt = db.compileStatement("INSERT INTO tiles VALUES (?, ?, ?, ?)")
            stmt.bindLong(1, 2)
            stmt.bindLong(2, 1)
            stmt.bindLong(3, 2)
            stmt.bindBlob(4, pngBytes)
            stmt.executeInsert()
            db.close()

            assertEquals(2, MbTilesReader.tmsYFromXyz(2, 1))

            MbTilesReader(temp).use { reader ->
                assertEquals("Test MBTiles", reader.metadata.name)
                assertEquals("png", reader.metadata.format)
                val tile = reader.readTile(2, 1, 1)
                assertNotNull(tile)
                assertArrayEquals(pngBytes, tile!!.bytes)
                assertEquals("image/png", tile.contentType)
                assertNull(reader.readTile(2, 1, 2))
            }
        } finally {
            temp.delete()
        }
    }

    @Test
    fun pmTilesReader_parsesV3HeaderDirectoryAndReadsTileBytes() {
        val tilePayload = byteArrayOf(1, 2, 3, 4, 5, 6)
        val rootDirRaw = encodeSingleEntryDir(tileId = 0L, offset = 0L, length = tilePayload.size.toLong())
        val rootDirGz = gzip(rootDirRaw)
        val metaGz = gzip("""{"name":"Test PMTiles","attribution":"QA"}""".toByteArray(Charsets.UTF_8))

        val rootOffset = 127L
        val metaOffset = rootOffset + rootDirGz.size
        val tileOffset = metaOffset + metaGz.size

        val header = ByteArray(127)
        val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        "PMTiles".toByteArray(Charsets.US_ASCII).copyInto(header, 0)
        header[7] = 3
        bb.putLong(8, rootOffset)
        bb.putLong(16, rootDirGz.size.toLong())
        bb.putLong(24, metaOffset)
        bb.putLong(32, metaGz.size.toLong())
        bb.putLong(56, tileOffset)
        bb.putLong(64, tilePayload.size.toLong())
        header[97] = PmTilesReader.COMPRESSION_GZIP.toByte()
        header[98] = 1 // none
        header[99] = PmTilesReader.TILE_TYPE_PNG.toByte()
        header[100] = 0 // minZoom
        header[101] = 4 // maxZoom

        val temp = File.createTempFile("test_map", ".pmtiles")
        try {
            temp.outputStream().use { out ->
                out.write(header)
                out.write(rootDirGz)
                out.write(metaGz)
                out.write(tilePayload)
            }
            assertEquals(0L, PmTilesReader.zxyToTileId(0, 0, 0))
            assertTrue(PmTilesReader.zxyToTileId(1, 0, 0) >= 1L)

            PmTilesReader(temp).use { reader ->
                assertEquals("Test PMTiles", reader.metadata.name)
                val tile = reader.readTile(0, 0, 0)
                assertNotNull(tile)
                assertArrayEquals(tilePayload, tile!!.bytes)
                assertEquals("image/png", tile.contentType)
                assertNull(reader.readTile(5, 0, 0))
            }
        } finally {
            temp.delete()
        }
    }

    @Test
    fun tileServerRoutes_serveTileJsonStyleJsonAndTiles() = testApplication {
        val sampleBytes = byteArrayOf(0x1F.toByte(), 0x8B.toByte(), 0x08, 0x00)
        val fakeReader = object : TileArchiveReader {
            override val metadata = TileArchiveMetadata(
                name = "Offline Vector",
                format = "pbf",
                isVector = true,
                minZoom = 0,
                maxZoom = 12,
                vectorLayersJson = """[{"id":"roads"}]"""
            )
            override fun readTile(z: Int, x: Int, y: Int): TileData? =
                if (z == 0 && x == 0 && y == 0) TileData(sampleBytes, "application/x-protobuf", true) else null
            override fun close() = Unit
        }
        application {
            configureTileServerRoutes(fakeReader, "http://127.0.0.1:9999")
        }

        val tj = client.get("/tilejson.json")
        assertEquals(HttpStatusCode.OK, tj.status)
        val tjObj = JSONObject(tj.bodyAsText())
        assertEquals("Offline Vector", tjObj.getString("name"))
        assertTrue(tjObj.getJSONArray("tiles").getString(0).startsWith("http://127.0.0.1:9999/tiles/"))

        val style = client.get("/style.json")
        assertEquals(HttpStatusCode.OK, style.status)
        val styleObj = JSONObject(style.bodyAsText())
        assertEquals(8, styleObj.getInt("version"))
        assertEquals("vector", styleObj.getJSONObject("sources").getJSONObject("local").getString("type"))

        val hit = client.get("/tiles/0/0/0.pbf")
        assertEquals(HttpStatusCode.OK, hit.status)
        assertEquals("gzip", hit.headers[HttpHeaders.ContentEncoding])
        assertArrayEquals(sampleBytes, hit.bodyAsBytes())

        val miss = client.get("/tiles/1/0/0.pbf")
        assertEquals(HttpStatusCode.NoContent, miss.status)
    }

    @Test
    fun localTileServer_bindsStrictlyToLoopback() {
        assertEquals("127.0.0.1", LocalTileServer.LOOPBACK_HOST)
        assertTrue(LocalTileServer.isSupportedArchive("/data/city.mbtiles"))
        assertTrue(LocalTileServer.isSupportedArchive("/data/world.pmtiles"))
    }

    private fun encodeSingleEntryDir(tileId: Long, offset: Long, length: Long): ByteArray {
        val out = ByteArrayOutputStream()
        writeVarint(out, 1L) // 1 entry
        writeVarint(out, tileId)
        writeVarint(out, 1L) // runLength = 1
        writeVarint(out, length)
        writeVarint(out, offset + 1L) // offset encoded as +1
        return out.toByteArray()
    }

    private fun writeVarint(out: ByteArrayOutputStream, value: Long) {
        var v = value
        while (true) {
            if ((v and 0x7FL.inv()) == 0L) {
                out.write(v.toInt())
                return
            }
            out.write(((v.toInt() and 0x7F) or 0x80))
            v = v ushr 7
        }
    }

    private fun gzip(bytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(bytes) }
        return out.toByteArray()
    }
}
