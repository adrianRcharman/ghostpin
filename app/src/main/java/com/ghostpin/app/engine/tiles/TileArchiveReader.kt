package com.ghostpin.app.engine.tiles

import java.io.Closeable

data class TileData(
    val bytes: ByteArray,
    val contentType: String,
    val isGzipped: Boolean
)

data class TileArchiveMetadata(
    val name: String = "Local Map",
    val format: String = "png",
    val isVector: Boolean = false,
    val minZoom: Int = 0,
    val maxZoom: Int = 14,
    val bounds: List<Double> = listOf(-180.0, -85.0511, 180.0, 85.0511),
    val attribution: String = "Offline Archive",
    val vectorLayersJson: String? = null
)

interface TileArchiveReader : Closeable {
    val metadata: TileArchiveMetadata
    fun readTile(z: Int, x: Int, y: Int): TileData?
}
