package com.ghostpin.app.engine.tiles

import android.database.sqlite.SQLiteDatabase
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Read-only SQLite MBTiles archive reader with TMS-to-XYZ Y-coordinate flip.
 */
class MbTilesReader(file: File) : TileArchiveReader {

    private val db: SQLiteDatabase = SQLiteDatabase.openDatabase(
        file.absolutePath,
        null,
        SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS
    )

    override val metadata: TileArchiveMetadata = loadMetadata(file.nameWithoutExtension)

    override fun readTile(z: Int, x: Int, y: Int): TileData? {
        if (z !in 0..22) return null
        val tmsY = tmsYFromXyz(z, y)
        val sql = "SELECT tile_data FROM tiles WHERE zoom_level = ? AND tile_column = ? AND tile_row = ? LIMIT 1"
        val args = arrayOf(z.toString(), x.toString(), tmsY.toString())
        val bytes = db.rawQuery(sql, args).use { cursor ->
            if (cursor.moveToFirst()) cursor.getBlob(0) else null
        } ?: return null
        val gzipped = bytes.size >= 2 && bytes[0] == 0x1F.toByte() && bytes[1] == 0x8B.toByte()
        return TileData(
            bytes = bytes,
            contentType = contentTypeForFormat(metadata.format),
            isGzipped = gzipped
        )
    }

    override fun close() {
        runCatching { db.close() }
    }

    private fun loadMetadata(defaultName: String): TileArchiveMetadata {
        val map = mutableMapOf<String, String>()
        runCatching {
            db.rawQuery("SELECT name, value FROM metadata", null).use { cursor ->
                while (cursor.moveToNext()) {
                    val k = cursor.getString(0)?.lowercase(Locale.US) ?: continue
                    val v = cursor.getString(1).orEmpty()
                    map[k] = v
                }
            }
        }
        val fmt = map["format"]?.lowercase(Locale.US).orEmpty().ifBlank { "png" }
        val isVector = fmt == "pbf" || fmt == "mvt"
        val bounds = map["bounds"]?.split(",")?.mapNotNull { it.trim().toDoubleOrNull() }
            ?.takeIf { it.size == 4 }
            ?: listOf(-180.0, -85.0511, 180.0, 85.0511)
        val vectorLayers = map["json"]?.let { raw ->
            runCatching { JSONObject(raw).optJSONArray("vector_layers")?.toString() }.getOrNull()
        }
        return TileArchiveMetadata(
            name = map["name"].orEmpty().ifBlank { defaultName },
            format = fmt,
            isVector = isVector,
            minZoom = map["minzoom"]?.toIntOrNull()?.coerceIn(0, 22) ?: 0,
            maxZoom = map["maxzoom"]?.toIntOrNull()?.coerceIn(0, 22) ?: 14,
            bounds = bounds,
            attribution = map["attribution"].orEmpty().ifBlank { "Offline MBTiles" },
            vectorLayersJson = vectorLayers
        )
    }

    companion object {
        fun tmsYFromXyz(z: Int, xyzY: Int): Int = (1 shl z) - 1 - xyzY

        fun contentTypeForFormat(format: String): String = when (format.lowercase(Locale.US)) {
            "pbf", "mvt" -> "application/x-protobuf"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            else -> "image/png"
        }
    }
}
