package com.ghostpin.app.domain.geo

import com.ghostpin.app.data.db.FavoriteEntity
import com.ghostpin.app.domain.gpx.GpxCodec
import com.ghostpin.app.domain.model.RoutePoint
import org.json.JSONArray
import org.json.JSONObject
import org.xml.sax.EntityResolver
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import java.io.ByteArrayInputStream
import java.io.StringReader
import java.util.Locale
import java.util.zip.ZipInputStream

data class ParsedGeoRoute(
    val name: String,
    val points: List<RoutePoint>,
    val formatId: String
)

interface GeoFormatCodec {
    val formatId: String
    val extensions: Set<String>
    val mimeType: String
    fun canParse(fileName: String, content: String): Boolean
    fun parseRoute(content: String): Result<ParsedGeoRoute>
    fun exportRoute(name: String, points: List<RoutePoint>): String
}

object GpxFormatCodec : GeoFormatCodec {
    override val formatId = "gpx"
    override val extensions = setOf("gpx", "xml")
    override val mimeType = "application/gpx+xml"

    override fun canParse(fileName: String, content: String): Boolean =
        fileName.lowercase(Locale.US).endsWith(".gpx") || content.contains("<gpx", ignoreCase = true)

    override fun parseRoute(content: String): Result<ParsedGeoRoute> =
        GpxCodec.parse(content).map { ParsedGeoRoute(it.name, it.points, formatId) }

    override fun exportRoute(name: String, points: List<RoutePoint>): String =
        GpxCodec.export(name, points)
}

object KmlFormatCodec : GeoFormatCodec {
    override val formatId = "kml"
    override val extensions = setOf("kml")
    override val mimeType = "application/vnd.google-earth.kml+xml"

    override fun canParse(fileName: String, content: String): Boolean =
        fileName.lowercase(Locale.US).endsWith(".kml") || content.contains("<kml", ignoreCase = true)

    override fun parseRoute(content: String): Result<ParsedGeoRoute> = runCatching {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) error("KML content is empty")
        if (trimmed.toByteArray(Charsets.UTF_8).size > GpxCodec.MAX_XML_BYTES) error("KML exceeds 10 MB limit")
        if (Regex("""<!DOCTYPE\b|<!ENTITY\b""", RegexOption.IGNORE_CASE).containsMatchIn(trimmed)) {
            throw SAXException("DOCTYPE/ENTITY declarations are forbidden")
        }
        val builder = GpxCodec.newHardenedDocumentBuilderFactory().newDocumentBuilder().apply {
            setEntityResolver(EntityResolver { _, _ -> throw SAXException("External XML entities are disabled") })
        }
        val doc = builder.parse(InputSource(StringReader(trimmed)))
        val root = doc.documentElement
        val name = root.getElementsByTagName("name").item(0)?.textContent?.trim()
            ?.takeIf { it.isNotBlank() } ?: "Imported KML Route"

        val points = mutableListOf<RoutePoint>()

        // 1. Parse gx:Track / gx:coord
        val gxCoords = root.getElementsByTagName("gx:coord")
        val whenNodes = root.getElementsByTagName("when")
        for (i in 0 until gxCoords.length) {
            val parts = gxCoords.item(i).textContent?.trim()?.split(Regex("\\s+")).orEmpty()
            if (parts.size >= 2) {
                val lng = parts[0].toDoubleOrNull() ?: continue
                val lat = parts[1].toDoubleOrNull() ?: continue
                val alt = parts.getOrNull(2)?.toDoubleOrNull() ?: 0.0
                val ts = if (i < whenNodes.length) whenNodes.item(i).textContent?.let { GpxCodec.parseIsoTime(it) } else null
                if (lat in -90.0..90.0 && lng in -180.0..180.0) {
                    points.add(RoutePoint(lat = lat, lng = lng, alt = alt, timestampEpochMs = ts))
                }
            }
        }

        // 2. Fallback to standard <coordinates>
        if (points.isEmpty()) {
            val coordNodes = root.getElementsByTagName("coordinates")
            for (i in 0 until coordNodes.length) {
                val raw = coordNodes.item(i).textContent?.trim().orEmpty()
                raw.split(Regex("\\s+")).forEach { tuple ->
                    val parts = tuple.split(",")
                    if (parts.size >= 2) {
                        val lng = parts[0].toDoubleOrNull() ?: return@forEach
                        val lat = parts[1].toDoubleOrNull() ?: return@forEach
                        val alt = parts.getOrNull(2)?.toDoubleOrNull() ?: 0.0
                        if (lat.isFinite() && lng.isFinite() && lat in -90.0..90.0 && lng in -180.0..180.0) {
                            points.add(RoutePoint(lat = lat, lng = lng, alt = alt))
                        }
                    }
                }
            }
        }

        if (points.isEmpty()) error("No coordinates found in KML")
        ParsedGeoRoute(name, points, formatId)
    }

    override fun exportRoute(name: String, points: List<RoutePoint>): String {
        val safeName = GpxCodec.escapeXml(name.ifBlank { "GhostPin Route" })
        val coordsText = points.joinToString("\n          ") {
            String.format(Locale.US, "%.7f,%.7f,%.2f", it.lng, it.lat, it.alt)
        }
        return buildString {
            appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
            appendLine("""<kml xmlns="http://www.opengis.net/kml/2.2">""")
            appendLine("  <Document>")
            appendLine("    <name>$safeName</name>")
            appendLine("    <Placemark>")
            appendLine("      <name>$safeName</name>")
            appendLine("      <LineString>")
            appendLine("        <altitudeMode>absolute</altitudeMode>")
            appendLine("        <coordinates>")
            appendLine("          $coordsText")
            appendLine("        </coordinates>")
            appendLine("      </LineString>")
            appendLine("    </Placemark>")
            appendLine("  </Document>")
            appendLine("</kml>")
        }
    }

    fun parseKmzBytes(bytes: ByteArray): Result<ParsedGeoRoute> = runCatching {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory && entry.name.lowercase(Locale.US).endsWith(".kml")) {
                    val buf = ByteArray(8192)
                    val out = java.io.ByteArrayOutputStream()
                    var total = 0
                    while (true) {
                        val read = zis.read(buf)
                        if (read <= 0) break
                        total += read
                        if (total > GpxCodec.MAX_XML_BYTES) error("KMZ KML entry exceeds 10 MB limit")
                        out.write(buf, 0, read)
                    }
                    return@runCatching parseRoute(out.toString(Charsets.UTF_8.name())).getOrThrow()
                        .copy(formatId = "kmz")
                }
                entry = zis.nextEntry
            }
            error("No .kml entry found inside KMZ archive")
        }
    }
}

object GeoJsonFormatCodec : GeoFormatCodec {
    override val formatId = "geojson"
    override val extensions = setOf("geojson", "json")
    override val mimeType = "application/geo+json"

    override fun canParse(fileName: String, content: String): Boolean {
        val lower = fileName.lowercase(Locale.US)
        if (lower.endsWith(".geojson")) return true
        val t = content.trim()
        return t.startsWith("{") && (t.contains("\"FeatureCollection\"") || t.contains("\"LineString\"") || t.contains("\"MultiLineString\""))
    }

    override fun parseRoute(content: String): Result<ParsedGeoRoute> = runCatching {
        val obj = JSONObject(content)
        val type = obj.optString("type")
        val points = mutableListOf<RoutePoint>()
        var name = obj.optString("name").ifBlank { "Imported GeoJSON Route" }

        fun readGeometry(geom: JSONObject?) {
            if (geom == null) return
            when (geom.optString("type")) {
                "LineString" -> appendCoordArray(geom.optJSONArray("coordinates"), points)
                "MultiLineString" -> {
                    val lines = geom.optJSONArray("coordinates") ?: return
                    for (i in 0 until lines.length()) appendCoordArray(lines.optJSONArray(i), points)
                }
                "Point" -> {
                    val c = geom.optJSONArray("coordinates") ?: return
                    if (c.length() >= 2) {
                        val lng = c.optDouble(0, Double.NaN)
                        val lat = c.optDouble(1, Double.NaN)
                        val alt = if (c.length() >= 3) c.optDouble(2, 0.0) else 0.0
                        if (lat.isFinite() && lng.isFinite() && lat in -90.0..90.0 && lng in -180.0..180.0) {
                            points.add(RoutePoint(lat = lat, lng = lng, alt = alt))
                        }
                    }
                }
            }
        }

        when (type) {
            "FeatureCollection" -> {
                val features = obj.optJSONArray("features") ?: JSONArray()
                for (i in 0 until features.length()) {
                    val f = features.optJSONObject(i) ?: continue
                    val props = f.optJSONObject("properties")
                    if (name == "Imported GeoJSON Route") {
                        props?.optString("name")?.takeIf { it.isNotBlank() }?.let { name = it }
                    }
                    readGeometry(f.optJSONObject("geometry"))
                }
            }
            "Feature" -> {
                obj.optJSONObject("properties")?.optString("name")?.takeIf { it.isNotBlank() }?.let { name = it }
                readGeometry(obj.optJSONObject("geometry"))
            }
            else -> readGeometry(obj)
        }

        if (points.isEmpty()) error("No valid coordinates in GeoJSON")
        ParsedGeoRoute(name, points, formatId)
    }

    override fun exportRoute(name: String, points: List<RoutePoint>): String {
        val coords = JSONArray()
        points.forEach { pt ->
            coords.put(JSONArray().put(pt.lng).put(pt.lat).put(pt.alt))
        }
        val feature = JSONObject()
            .put("type", "Feature")
            .put("properties", JSONObject().put("name", name.ifBlank { "GhostPin Route" }))
            .put(
                "geometry",
                JSONObject()
                    .put("type", "LineString")
                    .put("coordinates", coords)
            )
        return JSONObject()
            .put("type", "FeatureCollection")
            .put("features", JSONArray().put(feature))
            .toString(2)
    }

    fun exportFavorites(favorites: List<FavoriteEntity>): String {
        val features = JSONArray()
        favorites.forEach { fav ->
            val props = JSONObject()
                .put("name", fav.name)
                .put("colorHex", fav.colorHex)
                .put("tagsCsv", fav.tagsCsv)
                .put("notes", fav.notes)
            val geom = JSONObject()
                .put("type", "Point")
                .put("coordinates", JSONArray().put(fav.lng).put(fav.lat).put(fav.alt))
            features.put(JSONObject().put("type", "Feature").put("properties", props).put("geometry", geom))
        }
        return JSONObject()
            .put("type", "FeatureCollection")
            .put("features", features)
            .toString(2)
    }

    fun parseFavorites(content: String): Result<List<FavoriteEntity>> = runCatching {
        val obj = JSONObject(content)
        val features = obj.optJSONArray("features") ?: error("Expected GeoJSON FeatureCollection")
        val out = mutableListOf<FavoriteEntity>()
        for (i in 0 until features.length()) {
            val f = features.optJSONObject(i) ?: continue
            val geom = f.optJSONObject("geometry") ?: continue
            if (geom.optString("type") != "Point") continue
            val c = geom.optJSONArray("coordinates") ?: continue
            if (c.length() < 2) continue
            val lng = c.optDouble(0, Double.NaN)
            val lat = c.optDouble(1, Double.NaN)
            val alt = if (c.length() >= 3) c.optDouble(2, 0.0) else 0.0
            if (!lat.isFinite() || !lng.isFinite() || lat !in -90.0..90.0 || lng !in -180.0..180.0) continue
            val props = f.optJSONObject("properties")
            out.add(
                FavoriteEntity(
                    name = props?.optString("name")?.ifBlank { "Imported Pin" } ?: "Imported Pin",
                    lat = lat,
                    lng = lng,
                    alt = alt,
                    colorHex = props?.optString("colorHex")?.ifBlank { "#00D4AA" } ?: "#00D4AA",
                    tagsCsv = props?.optString("tagsCsv").orEmpty(),
                    notes = props?.optString("notes").orEmpty()
                )
            )
        }
        out
    }

    private fun appendCoordArray(arr: JSONArray?, out: MutableList<RoutePoint>) {
        if (arr == null) return
        for (i in 0 until arr.length()) {
            val pair = arr.optJSONArray(i) ?: continue
            if (pair.length() < 2) continue
            val lng = pair.optDouble(0, Double.NaN)
            val lat = pair.optDouble(1, Double.NaN)
            val alt = if (pair.length() >= 3) pair.optDouble(2, 0.0) else 0.0
            if (lat.isFinite() && lng.isFinite() && lat in -90.0..90.0 && lng in -180.0..180.0) {
                out.add(RoutePoint(lat = lat, lng = lng, alt = alt))
            }
        }
    }
}

object TcxFormatCodec : GeoFormatCodec {
    override val formatId = "tcx"
    override val extensions = setOf("tcx")
    override val mimeType = "application/vnd.garmin.tcx+xml"

    override fun canParse(fileName: String, content: String): Boolean =
        fileName.lowercase(Locale.US).endsWith(".tcx") || content.contains("<TrainingCenterDatabase", ignoreCase = true)

    override fun parseRoute(content: String): Result<ParsedGeoRoute> = runCatching {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) error("TCX content is empty")
        if (trimmed.toByteArray(Charsets.UTF_8).size > GpxCodec.MAX_XML_BYTES) error("TCX exceeds 10 MB limit")
        if (Regex("""<!DOCTYPE\b|<!ENTITY\b""", RegexOption.IGNORE_CASE).containsMatchIn(trimmed)) {
            throw SAXException("DOCTYPE/ENTITY declarations are forbidden")
        }
        val builder = GpxCodec.newHardenedDocumentBuilderFactory().newDocumentBuilder().apply {
            setEntityResolver(EntityResolver { _, _ -> throw SAXException("External XML entities are disabled") })
        }
        val doc = builder.parse(InputSource(StringReader(trimmed)))
        val root = doc.documentElement
        val name = root.getElementsByTagName("Id").item(0)?.textContent?.trim()
            ?.takeIf { it.isNotBlank() }?.let { "TCX $it" } ?: "Imported TCX Route"

        val tps = root.getElementsByTagName("Trackpoint")
        val points = mutableListOf<RoutePoint>()
        for (i in 0 until tps.length) {
            val tp = tps.item(i) as? org.w3c.dom.Element ?: continue
            val lat = tp.getElementsByTagName("LatitudeDegrees").item(0)?.textContent?.trim()?.toDoubleOrNull() ?: continue
            val lng = tp.getElementsByTagName("LongitudeDegrees").item(0)?.textContent?.trim()?.toDoubleOrNull() ?: continue
            val alt = tp.getElementsByTagName("AltitudeMeters").item(0)?.textContent?.trim()?.toDoubleOrNull() ?: 0.0
            val ts = tp.getElementsByTagName("Time").item(0)?.textContent?.trim()?.let { GpxCodec.parseIsoTime(it) }
            if (lat.isFinite() && lng.isFinite() && lat in -90.0..90.0 && lng in -180.0..180.0) {
                points.add(RoutePoint(lat = lat, lng = lng, alt = alt, timestampEpochMs = ts))
            }
        }
        if (points.isEmpty()) error("No <Trackpoint> coordinates found in TCX")
        ParsedGeoRoute(name, points, formatId)
    }

    override fun exportRoute(name: String, points: List<RoutePoint>): String =
        GpxCodec.export(name, points) // Export routes primarily as GPX/KML/GeoJSON
}

object CsvFavoritesCodec {
    fun export(favorites: List<FavoriteEntity>): String = buildString {
        appendLine("name,lat,lng,alt,colorHex,tagsCsv,notes")
        favorites.forEach { f ->
            append(csvEscape(f.name)).append(',')
            append(String.format(Locale.US, "%.7f", f.lat)).append(',')
            append(String.format(Locale.US, "%.7f", f.lng)).append(',')
            append(String.format(Locale.US, "%.2f", f.alt)).append(',')
            append(csvEscape(f.colorHex)).append(',')
            append(csvEscape(f.tagsCsv)).append(',')
            appendLine(csvEscape(f.notes))
        }
    }

    fun parse(csv: String): Result<List<FavoriteEntity>> = runCatching {
        val lines = csv.lineSequence().map { it.trimEnd('\r') }.filter { it.isNotBlank() }.toList()
        if (lines.isEmpty()) error("CSV content is empty")
        val startIdx = if (lines.first().lowercase(Locale.US).contains("lat") && lines.first().lowercase(Locale.US).contains("lng")) 1 else 0
        val out = mutableListOf<FavoriteEntity>()
        for (i in startIdx until lines.size) {
            val cols = parseCsvLine(lines[i])
            if (cols.size < 3) continue
            val name = cols[0].ifBlank { "Imported Pin" }
            val lat = cols[1].toDoubleOrNull() ?: continue
            val lng = cols[2].toDoubleOrNull() ?: continue
            if (!lat.isFinite() || !lng.isFinite() || lat !in -90.0..90.0 || lng !in -180.0..180.0) continue
            val alt = cols.getOrNull(3)?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: 0.0
            val color = cols.getOrNull(4)?.ifBlank { "#00D4AA" } ?: "#00D4AA"
            val tags = cols.getOrNull(5).orEmpty()
            val notes = cols.getOrNull(6).orEmpty()
            out.add(FavoriteEntity(name = name, lat = lat, lng = lng, alt = alt, colorHex = color, tagsCsv = tags, notes = notes))
        }
        out
    }

    private fun csvEscape(raw: String): String {
        val needsQuote = raw.contains(',') || raw.contains('"') || raw.contains('\n') || raw.contains('\r')
        return if (needsQuote) "\"" + raw.replace("\"", "\"\"") + "\"" else raw
    }

    private fun parseCsvLine(line: String): List<String> {
        val result = mutableListOf<String>()
        val sb = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                inQuotes && c == '"' && i + 1 < line.length && line[i + 1] == '"' -> {
                    sb.append('"')
                    i++
                }
                c == '"' -> inQuotes = !inQuotes
                c == ',' && !inQuotes -> {
                    result.add(sb.toString())
                    sb.clear()
                }
                else -> sb.append(c)
            }
            i++
        }
        result.add(sb.toString())
        return result
    }
}

object GeoFormatRegistry {
    val routeCodecs: List<GeoFormatCodec> = listOf(
        GpxFormatCodec,
        KmlFormatCodec,
        GeoJsonFormatCodec,
        TcxFormatCodec
    )

    fun detectAndParseRoute(fileName: String, content: String): Result<ParsedGeoRoute> {
        val codec = routeCodecs.firstOrNull { it.canParse(fileName, content) }
            ?: GpxFormatCodec
        return codec.parseRoute(content)
    }

    fun detectAndParseRouteBytes(fileName: String, bytes: ByteArray): Result<ParsedGeoRoute> {
        val isKmz = fileName.lowercase(Locale.US).endsWith(".kmz") ||
            (bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte())
        return if (isKmz) {
            KmlFormatCodec.parseKmzBytes(bytes)
        } else {
            detectAndParseRoute(fileName, String(bytes, Charsets.UTF_8))
        }
    }

    fun codecById(formatId: String): GeoFormatCodec =
        routeCodecs.firstOrNull { it.formatId.equals(formatId, ignoreCase = true) } ?: GpxFormatCodec
}
