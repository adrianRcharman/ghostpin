package com.ghostpin.app.engine.tiles

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Locale

/**
 * Loopback-only (`127.0.0.1`) Ktor CIO tile server streaming offline `.mbtiles` and `.pmtiles`
 * archives to MapLibre Native Android with auto-generated TileJSON and style JSON.
 */
class LocalTileServer {

    private val mutex = Mutex()
    private var server: EmbeddedServer<*, *>? = null
    private var reader: TileArchiveReader? = null
    private var activeFilePath: String = ""
    @Volatile
    var styleUrl: String = ""
        private set

    val isRunning: Boolean get() = server != null

    suspend fun startForFile(filePath: String): Result<String> = mutex.withLock {
        val clean = filePath.removePrefix("file://").removePrefix("mbtiles://").trim()
        if (clean == activeFilePath && server != null && styleUrl.isNotEmpty()) {
            return@withLock Result.success(styleUrl)
        }
        stopLocked()

        runCatching {
            val file = File(clean)
            require(file.exists() && file.canRead()) { "Archive file not found: $clean" }
            val newReader: TileArchiveReader = when (file.extension.lowercase(Locale.US)) {
                "pmtiles" -> PmTilesReader(file)
                "mbtiles" -> MbTilesReader(file)
                else -> error("Unsupported tile archive extension: ${file.extension}")
            }
            val port = ServerSocket(0, 1, InetAddress.getByName(LOOPBACK_HOST)).use { it.localPort }
            val baseUrl = "http://$LOOPBACK_HOST:$port"
            val embedded = embeddedServer(CIO, host = LOOPBACK_HOST, port = port) {
                configureTileServerRoutes(newReader, baseUrl)
            }.start(wait = false)

            reader = newReader
            server = embedded
            activeFilePath = clean
            styleUrl = "$baseUrl/style.json"
            styleUrl
        }
    }

    suspend fun stop() = mutex.withLock {
        stopLocked()
    }

    private fun stopLocked() {
        runCatching { server?.stop(100, 250) }
        server = null
        runCatching { reader?.close() }
        reader = null
        activeFilePath = ""
        styleUrl = ""
    }

    companion object {
        const val LOOPBACK_HOST = "127.0.0.1"

        fun isSupportedArchive(path: String): Boolean {
            val lower = path.trim().lowercase(Locale.US)
            return lower.endsWith(".mbtiles") || lower.endsWith(".pmtiles")
        }

        fun buildTileJson(meta: TileArchiveMetadata, baseUrl: String): String {
            val obj = JSONObject()
                .put("tilejson", "3.0.0")
                .put("name", meta.name)
                .put("scheme", "xyz")
                .put("tiles", JSONArray().put("$baseUrl/tiles/{z}/{x}/{y}.${meta.format}"))
                .put("minzoom", meta.minZoom)
                .put("maxzoom", meta.maxZoom)
                .put("bounds", JSONArray(meta.bounds))
                .put("attribution", meta.attribution)
            if (meta.vectorLayersJson != null) {
                runCatching { obj.put("vector_layers", JSONArray(meta.vectorLayersJson)) }
            }
            return obj.toString()
        }

        fun buildStyleJson(meta: TileArchiveMetadata, baseUrl: String): String {
            val sourceDef = JSONObject()
                .put("type", if (meta.isVector) "vector" else "raster")
                .put("url", "$baseUrl/tilejson.json")
            if (!meta.isVector) {
                sourceDef.put("tileSize", 256)
            }
            val layers = JSONArray()
            if (meta.isVector) {
                layers.put(
                    JSONObject()
                        .put("id", "bg")
                        .put("type", "background")
                        .put("paint", JSONObject().put("background-color", "#0b1117"))
                )
                val sourceLayer = meta.vectorLayersJson?.let { raw ->
                    runCatching { JSONArray(raw).optJSONObject(0)?.optString("id") }.getOrNull()
                }?.takeIf { it.isNotBlank() } ?: "water"
                layers.put(
                    JSONObject()
                        .put("id", "local-vector-fill")
                        .put("type", "fill")
                        .put("source", "local")
                        .put("source-layer", sourceLayer)
                        .put("paint", JSONObject().put("fill-color", "#1f3344"))
                )
            } else {
                layers.put(
                    JSONObject()
                        .put("id", "local-raster")
                        .put("type", "raster")
                        .put("source", "local")
                        .put("minzoom", meta.minZoom)
                        .put("maxzoom", meta.maxZoom)
                )
            }
            return JSONObject()
                .put("version", 8)
                .put("name", meta.name)
                .put("sources", JSONObject().put("local", sourceDef))
                .put("layers", layers)
                .toString()
        }
    }
}

fun Application.configureTileServerRoutes(
    reader: TileArchiveReader,
    baseUrl: String
) {
    routing {
        get("/tilejson.json") {
            call.respondText(LocalTileServer.buildTileJson(reader.metadata, baseUrl), ContentType.Application.Json)
        }
        get("/style.json") {
            call.respondText(LocalTileServer.buildStyleJson(reader.metadata, baseUrl), ContentType.Application.Json)
        }
        get("/tiles/{z}/{x}/{y}") {
            val z = call.parameters["z"]?.toIntOrNull()
            val x = call.parameters["x"]?.toIntOrNull()
            val yRaw = call.parameters["y"]?.substringBefore('.')
            val y = yRaw?.toIntOrNull()
            if (z == null || x == null || y == null) {
                call.respond(HttpStatusCode.BadRequest)
                return@get
            }
            val tile = reader.readTile(z, x, y)
            if (tile == null) {
                call.respond(HttpStatusCode.NoContent)
                return@get
            }
            if (tile.isGzipped) {
                call.response.header(HttpHeaders.ContentEncoding, "gzip")
            }
            call.respondBytes(tile.bytes, ContentType.parse(tile.contentType), HttpStatusCode.OK)
        }
    }
}
