package com.ghostpin.app.domain.math

import com.ghostpin.app.domain.model.GeoPoint
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

data class ParsedMapLocation(
    val point: GeoPoint,
    val label: String = ""
)

object MapsLinkParser {

    private val URL_REGEX = Regex("""https?://\S+""")
    private val GEO_URI_REGEX = Regex(
        """geo:([+-]?\d{1,3}(?:\.\d+)?),([+-]?\d{1,3}(?:\.\d+)?)(?:\?([^ \t\r\n]+))?""",
        RegexOption.IGNORE_CASE
    )
    private val GOOGLE_3D_4D_REGEX = Regex("""!3d([+-]?\d{1,3}(?:\.\d+)?)!4d([+-]?\d{1,3}(?:\.\d+)?)""")
    private val GOOGLE_AT_REGEX = Regex("""/@([+-]?\d{1,3}(?:\.\d+)?),([+-]?\d{1,3}(?:\.\d+)?)""")
    private val QUERY_PAIR_REGEX = Regex(
        """[?&#](?:q|query|ll|sll|center)=([+-]?\d{1,3}(?:\.\d+)?)(?:%2C|,|\s+)([+-]?\d{1,3}(?:\.\d+)?)""",
        RegexOption.IGNORE_CASE
    )
    private val OSM_HASH_REGEX = Regex("""#map=\d+(?:\.\d+)?/([+-]?\d{1,3}(?:\.\d+)?)/([+-]?\d{1,3}(?:\.\d+)?)""")
    private val OSM_MLAT_MLON_LAT_REGEX = Regex("""[?&]mlat=([+-]?\d{1,3}(?:\.\d+)?)""")
    private val OSM_MLAT_MLON_LON_REGEX = Regex("""[?&]mlon=([+-]?\d{1,3}(?:\.\d+)?)""")
    private val SHORT_HOST_REGEX = Regex("""https?://(?:maps\.app\.goo\.gl|goo\.gl/maps|g\.co/maps)/\S+""", RegexOption.IGNORE_CASE)
    private val LABEL_IN_PLACE_REGEX = Regex("""/maps/place/([^/@?#]+)""")
    private val QUERY_LABEL_REGEX = Regex("""[?&](?:q|label)=\s*([^&]+)""")

    fun isShortenedMapsUrl(input: String): Boolean = SHORT_HOST_REGEX.containsMatchIn(input)

    /** Extracts the matched shortened Maps URL directly (prevents regex-mismatch SSRF). */
    fun extractShortenedMapsUrl(input: String): String? =
        SHORT_HOST_REGEX.find(input)?.value?.trimEnd('.', ',', ')', '>')

    fun extractFirstUrl(input: String): String? = URL_REGEX.find(input)?.value?.trimEnd('.', ',', ')', '>')

    fun parse(rawInput: String): ParsedMapLocation? {
        val text = rawInput.trim()
        if (text.isEmpty()) return null

        val decoded = runCatching {
            URLDecoder.decode(text, StandardCharsets.UTF_8.name())
        }.getOrDefault(text)

        // 1. Direct coordinate string (Decimal / DMS / DDM)
        CoordinateParser.parse(text)?.let {
            return ParsedMapLocation(it)
        }

        // 2. geo:lat,lng?q=...
        GEO_URI_REGEX.find(decoded)?.let { m ->
            val lat = m.groupValues[1].toDoubleOrNull()
            val lng = m.groupValues[2].toDoubleOrNull()
            val queryPart = m.groupValues.getOrNull(3).orEmpty()
            // geo:0,0?q=lat,lng(Label)
            if (lat != null && lng != null && (lat != 0.0 || lng != 0.0)) {
                val label = Regex("""\(([^)]+)\)""").find(queryPart)?.groupValues?.get(1).orEmpty()
                validPoint(lat, lng)?.let { return ParsedMapLocation(it, label) }
            }
            if (queryPart.isNotEmpty()) {
                val qPair = Regex("""q=([+-]?\d{1,3}(?:\.\d+)?),([+-]?\d{1,3}(?:\.\d+)?)(?:\(([^)]+)\))?""").find(queryPart)
                if (qPair != null) {
                    val qlat = qPair.groupValues[1].toDoubleOrNull()
                    val qlng = qPair.groupValues[2].toDoubleOrNull()
                    val qlabel = qPair.groupValues.getOrNull(3).orEmpty()
                    if (qlat != null && qlng != null) {
                        validPoint(qlat, qlng)?.let { return ParsedMapLocation(it, qlabel) }
                    }
                }
            }
        }

        // 3. Google Maps exact pin (!3d<lat>!4d<lng> is more accurate than /@viewport)
        GOOGLE_3D_4D_REGEX.findAll(text).lastOrNull()?.let { m ->
            val lat = m.groupValues[1].toDoubleOrNull()
            val lng = m.groupValues[2].toDoubleOrNull()
            if (lat != null && lng != null) {
                validPoint(lat, lng)?.let {
                    return ParsedMapLocation(it, extractPlaceLabel(decoded))
                }
            }
        }

        // 4. OpenStreetMap mlat & mlon
        val mlat = OSM_MLAT_MLON_LAT_REGEX.find(decoded)?.groupValues?.get(1)?.toDoubleOrNull()
        val mlon = OSM_MLAT_MLON_LON_REGEX.find(decoded)?.groupValues?.get(1)?.toDoubleOrNull()
        if (mlat != null && mlon != null) {
            validPoint(mlat, mlon)?.let { return ParsedMapLocation(it, extractPlaceLabel(decoded)) }
        }

        // 5. OpenStreetMap hash #map=zoom/lat/lng
        OSM_HASH_REGEX.find(decoded)?.let { m ->
            val lat = m.groupValues[1].toDoubleOrNull()
            val lng = m.groupValues[2].toDoubleOrNull()
            if (lat != null && lng != null) {
                validPoint(lat, lng)?.let { return ParsedMapLocation(it, extractPlaceLabel(decoded)) }
            }
        }

        // 6. Query parameters (q=, query=, ll=, sll=, center=) — Google & Apple Maps
        QUERY_PAIR_REGEX.find(text)?.let { m ->
            val lat = m.groupValues[1].toDoubleOrNull()
            val lng = m.groupValues[2].toDoubleOrNull()
            if (lat != null && lng != null) {
                validPoint(lat, lng)?.let { return ParsedMapLocation(it, extractPlaceLabel(decoded)) }
            }
        }
        QUERY_PAIR_REGEX.find(decoded)?.let { m ->
            val lat = m.groupValues[1].toDoubleOrNull()
            val lng = m.groupValues[2].toDoubleOrNull()
            if (lat != null && lng != null) {
                validPoint(lat, lng)?.let { return ParsedMapLocation(it, extractPlaceLabel(decoded)) }
            }
        }

        // 7. Google Maps viewport /@lat,lng
        GOOGLE_AT_REGEX.find(decoded)?.let { m ->
            val lat = m.groupValues[1].toDoubleOrNull()
            val lng = m.groupValues[2].toDoubleOrNull()
            if (lat != null && lng != null) {
                validPoint(lat, lng)?.let { return ParsedMapLocation(it, extractPlaceLabel(decoded)) }
            }
        }

        // 8. Embedded decimal pair anywhere inside shared text
        val embedded = Regex("""([+-]?\d{1,2}\.\d{3,})\s*,\s*([+-]?\d{1,3}\.\d{3,})""").find(decoded)
        if (embedded != null) {
            val lat = embedded.groupValues[1].toDoubleOrNull()
            val lng = embedded.groupValues[2].toDoubleOrNull()
            if (lat != null && lng != null) {
                validPoint(lat, lng)?.let { return ParsedMapLocation(it) }
            }
        }

        return null
    }

    private fun extractPlaceLabel(decodedUrl: String): String {
        LABEL_IN_PLACE_REGEX.find(decodedUrl)?.groupValues?.get(1)?.let { raw ->
            val cleaned = raw.replace('+', ' ').trim()
            if (cleaned.isNotEmpty() && !cleaned.startsWith("@")) return cleaned
        }
        QUERY_LABEL_REGEX.find(decodedUrl)?.groupValues?.get(1)?.let { raw ->
            val cleaned = raw.replace('+', ' ').trim()
            if (cleaned.isNotEmpty() && CoordinateParser.parse(cleaned) == null) return cleaned
        }
        return ""
    }

    private fun validPoint(lat: Double, lng: Double): GeoPoint? {
        if (lat !in -90.0..90.0 || lng !in -180.0..180.0) return null
        return GeoPoint(lat, lng)
    }
}
