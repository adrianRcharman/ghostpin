package com.ghostpin.app.engine.tiles

import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPInputStream

/**
 * Pure Kotlin PMTiles v3 local file byte-range reader supporting Hilbert tile indexing,
 * root/leaf directories, GZIP internal compression, and JSON metadata.
 */
class PmTilesReader(file: File) : TileArchiveReader {

    data class DirEntry(val tileId: Long, val offset: Long, val length: Long, val runLength: Long)

    data class Header(
        val rootDirOffset: Long,
        val rootDirLength: Long,
        val metadataOffset: Long,
        val metadataLength: Long,
        val leafDirsOffset: Long,
        val leafDirsLength: Long,
        val tileDataOffset: Long,
        val tileDataLength: Long,
        val internalCompression: Int,
        val tileCompression: Int,
        val tileType: Int,
        val minZoom: Int,
        val maxZoom: Int,
        val minLon: Double,
        val minLat: Double,
        val maxLon: Double,
        val maxLat: Double
    )

    private val raf = RandomAccessFile(file, "r")
    private val header: Header = parseHeader(readRange(0L, HEADER_SIZE))
    private val rootEntries: List<DirEntry> = readDirectory(header.rootDirOffset, header.rootDirLength)

    override val metadata: TileArchiveMetadata = loadMetadata(file.nameWithoutExtension)

    override fun readTile(z: Int, x: Int, y: Int): TileData? {
        if (z !in header.minZoom..header.maxZoom) return null
        val tileId = zxyToTileId(z, x, y)
        val entry = findTileEntry(tileId, rootEntries, depth = 0) ?: return null
        val bytes = readRange(header.tileDataOffset + entry.offset, entry.length.toInt())
        val isGzip = header.tileCompression == COMPRESSION_GZIP ||
            (bytes.size >= 2 && bytes[0] == 0x1F.toByte() && bytes[1] == 0x8B.toByte())
        return TileData(
            bytes = bytes,
            contentType = contentTypeForTileType(header.tileType),
            isGzipped = isGzip
        )
    }

    override fun close() {
        runCatching { raf.close() }
    }

    @Synchronized
    private fun readRange(offset: Long, length: Int): ByteArray {
        require(offset >= 0L && length >= 0) { "Invalid PMTiles byte range" }
        val out = ByteArray(length)
        raf.seek(offset)
        raf.readFully(out)
        return out
    }

    private fun readDirectory(offset: Long, length: Long): List<DirEntry> {
        if (length <= 0L) return emptyList()
        val raw = readRange(offset, length.toInt())
        val decoded = if (header.internalCompression == COMPRESSION_GZIP) gunzip(raw) else raw
        return parseDirectory(decoded)
    }

    private fun findTileEntry(tileId: Long, entries: List<DirEntry>, depth: Int): DirEntry? {
        if (entries.isEmpty() || depth > 4) return null
        val found = findEntryInList(tileId, entries) ?: return null
        if (found.runLength > 0L) {
            return found
        }
        val leaf = readDirectory(header.leafDirsOffset + found.offset, found.length)
        return findTileEntry(tileId, leaf, depth + 1)
    }

    private fun loadMetadata(defaultName: String): TileArchiveMetadata {
        val rawJson = runCatching {
            if (header.metadataLength <= 0L) "{}"
            else {
                val bytes = readRange(header.metadataOffset, header.metadataLength.toInt())
                val decoded = if (header.internalCompression == COMPRESSION_GZIP) gunzip(bytes) else bytes
                String(decoded, Charsets.UTF_8)
            }
        }.getOrDefault("{}")
        val obj = runCatching { JSONObject(rawJson) }.getOrDefault(JSONObject())
        val fmt = formatForTileType(header.tileType)
        val vectorLayers = obj.optJSONArray("vector_layers")?.toString()
        return TileArchiveMetadata(
            name = obj.optString("name").ifBlank { defaultName },
            format = fmt,
            isVector = header.tileType == TILE_TYPE_MVT,
            minZoom = header.minZoom,
            maxZoom = header.maxZoom,
            bounds = listOf(header.minLon, header.minLat, header.maxLon, header.maxLat),
            attribution = obj.optString("attribution").ifBlank { "Offline PMTiles" },
            vectorLayersJson = vectorLayers
        )
    }

    companion object {
        const val HEADER_SIZE = 127
        const val COMPRESSION_GZIP = 2
        const val TILE_TYPE_MVT = 1
        const val TILE_TYPE_PNG = 2
        const val TILE_TYPE_JPEG = 3
        const val TILE_TYPE_WEBP = 4

        fun parseHeader(bytes: ByteArray): Header {
            require(bytes.size >= HEADER_SIZE) { "PMTiles header too short" }
            val magic = String(bytes, 0, 7, Charsets.US_ASCII)
            require(magic == "PMTiles") { "Invalid PMTiles magic bytes" }
            val version = bytes[7].toInt() and 0xFF
            require(version == 3) { "Unsupported PMTiles version: $version" }

            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            return Header(
                rootDirOffset = bb.getLong(8),
                rootDirLength = bb.getLong(16),
                metadataOffset = bb.getLong(24),
                metadataLength = bb.getLong(32),
                leafDirsOffset = bb.getLong(40),
                leafDirsLength = bb.getLong(48),
                tileDataOffset = bb.getLong(56),
                tileDataLength = bb.getLong(64),
                internalCompression = bytes[97].toInt() and 0xFF,
                tileCompression = bytes[98].toInt() and 0xFF,
                tileType = bytes[99].toInt() and 0xFF,
                minZoom = bytes[100].toInt() and 0xFF,
                maxZoom = bytes[101].toInt() and 0xFF,
                minLon = bb.getInt(102) / 1e7,
                minLat = bb.getInt(106) / 1e7,
                maxLon = bb.getInt(110) / 1e7,
                maxLat = bb.getInt(114) / 1e7
            )
        }

        fun parseDirectory(bytes: ByteArray): List<DirEntry> {
            val pos = IntArray(1)
            val numEntries = readVarint(bytes, pos).toInt()
            val tileIds = LongArray(numEntries)
            var lastId = 0L
            for (i in 0 until numEntries) {
                lastId += readVarint(bytes, pos)
                tileIds[i] = lastId
            }
            val runLengths = LongArray(numEntries) { readVarint(bytes, pos) }
            val lengths = LongArray(numEntries) { readVarint(bytes, pos) }
            val offsets = LongArray(numEntries)
            for (i in 0 until numEntries) {
                val tmp = readVarint(bytes, pos)
                offsets[i] = if (i > 0 && tmp == 0L) {
                    offsets[i - 1] + lengths[i - 1]
                } else {
                    tmp - 1L
                }
            }
            return List(numEntries) { i ->
                DirEntry(tileIds[i], offsets[i], lengths[i], runLengths[i])
            }
        }

        fun findEntryInList(tileId: Long, entries: List<DirEntry>): DirEntry? {
            var m = 0
            var n = entries.size - 1
            while (m <= n) {
                val k = (n + m) ushr 1
                val cmp = tileId.compareTo(entries[k].tileId)
                when {
                    cmp > 0 -> m = k + 1
                    cmp < 0 -> n = k - 1
                    else -> return entries[k]
                }
            }
            if (n >= 0) {
                val candidate = entries[n]
                if (candidate.runLength == 0L || tileId < candidate.tileId + candidate.runLength) {
                    return candidate
                }
            }
            return null
        }

        fun zxyToTileId(z: Int, x: Int, y: Int): Long {
            if (z == 0) return 0L
            val acc = (((1L shl (z * 2)) - 1L) / 3L)
            val n = 1L shl z
            var rx: Long
            var ry: Long
            var d = 0L
            var tx = x.toLong()
            var ty = y.toLong()
            var s = n / 2L
            while (s > 0L) {
                rx = if ((tx and s) > 0L) 1L else 0L
                ry = if ((ty and s) > 0L) 1L else 0L
                d += s * s * ((3L * rx) xor ry)
                val rotated = rotate(s, tx, ty, rx, ry)
                tx = rotated.first
                ty = rotated.second
                s /= 2L
            }
            return acc + d
        }

        private fun rotate(n: Long, x: Long, y: Long, rx: Long, ry: Long): Pair<Long, Long> {
            var nx = x
            var ny = y
            if (ry == 0L) {
                if (rx == 1L) {
                    nx = n - 1L - nx
                    ny = n - 1L - ny
                }
                return ny to nx
            }
            return nx to ny
        }

        private fun readVarint(bytes: ByteArray, pos: IntArray): Long {
            var result = 0L
            var shift = 0
            while (pos[0] < bytes.size) {
                val b = bytes[pos[0]++].toInt() and 0xFF
                result = result or ((b and 0x7F).toLong() shl shift)
                if ((b and 0x80) == 0) return result
                shift += 7
            }
            return result
        }

        private fun gunzip(bytes: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            GZIPInputStream(ByteArrayInputStream(bytes)).use { it.copyTo(out) }
            return out.toByteArray()
        }

        fun formatForTileType(tileType: Int): String = when (tileType) {
            TILE_TYPE_MVT -> "pbf"
            TILE_TYPE_JPEG -> "jpg"
            TILE_TYPE_WEBP -> "webp"
            else -> "png"
        }

        fun contentTypeForTileType(tileType: Int): String = when (tileType) {
            TILE_TYPE_MVT -> "application/x-protobuf"
            TILE_TYPE_JPEG -> "image/jpeg"
            TILE_TYPE_WEBP -> "image/webp"
            else -> "image/png"
        }
    }
}
