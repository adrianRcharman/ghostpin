package com.ghostpin.app.data.remote

import com.ghostpin.app.domain.model.SearchPlace
import com.ghostpin.app.domain.ports.GeocodingProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Collections
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Geocoding client supporting OpenStreetMap Nominatim (with strict 1 req/s rate limiting
 * and bounded LRU caching) as well as custom self-hosted Nominatim or Photon endpoints.
 */
class NominatimClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .callTimeout(18, TimeUnit.SECONDS)
        .build(),
    private val minIntervalMs: Long = 1100L
) : GeocodingProvider {

    override val providerName: String = "Nominatim / Photon"

    private val userAgent = "GhostPin-Android/1.0 (+https://github.com/adrianRcharman/ghostpin)"
    private val rateMutex = Mutex()
    private var lastRequestEpochMs: Long = 0L

    private val searchCache: MutableMap<String, List<SearchPlace>> = Collections.synchronizedMap(
        object : LinkedHashMap<String, List<SearchPlace>>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<SearchPlace>>?): Boolean =
                size > 128
        }
    )
    private val reverseCache: MutableMap<String, SearchPlace> = Collections.synchronizedMap(
        object : LinkedHashMap<String, SearchPlace>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SearchPlace>?): Boolean =
                size > 256
        }
    )

    override suspend fun search(
        query: String,
        limit: Int,
        customBaseUrl: String,
        usePhoton: Boolean
    ): Result<List<SearchPlace>> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext Result.success(emptyList())
        val safeLimit = limit.coerceIn(1, 20)
        val base = customBaseUrl.trim().trimEnd('/').ifBlank {
            if (usePhoton) DEFAULT_PHOTON_URL else DEFAULT_NOMINATIM_URL
        }
        val cacheKey = "$usePhoton|$base|$safeLimit|${trimmed.lowercase(Locale.US)}"
        searchCache[cacheKey]?.let { return@withContext Result.success(it) }

        runCatching {
            if (customBaseUrl.isBlank() && !usePhoton) enforceRateLimit()
            val encoded = URLEncoder.encode(trimmed, StandardCharsets.UTF_8.name())
            val url = if (usePhoton) {
                "$base/api/?q=$encoded&limit=$safeLimit"
            } else {
                "$base/search?q=$encoded&format=jsonv2&addressdetails=1&limit=$safeLimit"
            }
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Accept", "application/json")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Geocoding search failed (HTTP ${resp.code})")
                val body = resp.body?.string().orEmpty()
                val out = if (usePhoton) parsePhotonResponse(body) else parseNominatimSearchResponse(body)
                searchCache[cacheKey] = out
                out
            }
        }
    }

    override suspend fun reverseGeocode(
        lat: Double,
        lng: Double,
        customBaseUrl: String,
        usePhoton: Boolean
    ): Result<SearchPlace> = withContext(Dispatchers.IO) {
        if (!lat.isFinite() || !lng.isFinite() || lat !in -90.0..90.0 || lng !in -180.0..180.0) {
            return@withContext Result.failure(IllegalArgumentException("Coordinates out of range"))
        }
        val base = customBaseUrl.trim().trimEnd('/').ifBlank {
            if (usePhoton) DEFAULT_PHOTON_URL else DEFAULT_NOMINATIM_URL
        }
        val key = "$usePhoton|$base|${(lat * 1000).roundToInt()}_${(lng * 1000).roundToInt()}"
        reverseCache[key]?.let { return@withContext Result.success(it) }

        runCatching {
            if (customBaseUrl.isBlank() && !usePhoton) enforceRateLimit()
            val url = if (usePhoton) {
                String.format(Locale.US, "%s/reverse?lat=%.6f&lon=%.6f", base, lat, lng)
            } else {
                String.format(Locale.US, "%s/reverse?lat=%.6f&lon=%.6f&format=jsonv2&addressdetails=1", base, lat, lng)
            }
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Accept", "application/json")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Reverse geocode failed (HTTP ${resp.code})")
                val body = resp.body?.string().orEmpty()
                val place = if (usePhoton) {
                    parsePhotonResponse(body).firstOrNull()
                        ?: error("Unable to reverse geocode coordinates")
                } else {
                    val obj = JSONObject(body)
                    if (obj.has("error")) error(obj.optString("error", "Unable to geocode"))
                    val display = obj.optString("display_name").ifBlank {
                        String.format(Locale.US, "%.4f, %.4f", lat, lng)
                    }
                    val addr = obj.optJSONObject("address")
                    val road = addr?.optString("road")
                        ?.ifBlank { addr.optString("pedestrian") }
                        .orEmpty()
                    val hood = addr?.optString("neighbourhood")
                        ?.ifBlank { addr.optString("suburb") }
                        ?.ifBlank { addr.optString("quarter") }
                        .orEmpty()
                    val city = addr?.optString("city")
                        ?.ifBlank { addr.optString("town") }
                        ?.ifBlank { addr.optString("village") }
                        ?.ifBlank { addr.optString("state") }
                        .orEmpty()
                    val countryName = addr?.optString("country").orEmpty()
                    val countryCode = addr?.optString("country_code")?.uppercase(Locale.US).orEmpty()
                    val shortName = listOf(road, hood, city, countryCode)
                        .filter { it.isNotBlank() }
                        .distinct()
                        .joinToString(", ")
                        .ifBlank { display.substringBefore(",") }
                    SearchPlace(
                        displayName = display,
                        shortName = shortName,
                        lat = lat,
                        lng = lng,
                        countryCode = countryCode,
                        countryName = countryName
                    )
                }
                reverseCache[key] = place
                place
            }
        }
    }

    private suspend fun enforceRateLimit() {
        rateMutex.withLock {
            val elapsed = System.currentTimeMillis() - lastRequestEpochMs
            if (elapsed < minIntervalMs) {
                delay(minIntervalMs - elapsed)
            }
            lastRequestEpochMs = System.currentTimeMillis()
        }
    }

    private fun parseNominatimSearchResponse(body: String): List<SearchPlace> {
        val trimmed = body.trim()
        if (trimmed.startsWith("{")) {
            val errObj = JSONObject(trimmed)
            if (errObj.has("error")) error(errObj.optString("error", "Nominatim error"))
            return emptyList()
        }
        val arr = JSONArray(trimmed)
        val out = ArrayList<SearchPlace>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val lat = obj.optString("lat").toDoubleOrNull() ?: continue
            val lng = obj.optString("lon").toDoubleOrNull() ?: continue
            val display = obj.optString("display_name")
            val name = obj.optString("name").ifBlank { display.substringBefore(",") }
            val addr = obj.optJSONObject("address")
            out.add(
                SearchPlace(
                    displayName = display,
                    shortName = name,
                    lat = lat,
                    lng = lng,
                    countryCode = addr?.optString("country_code")?.uppercase(Locale.US).orEmpty(),
                    countryName = addr?.optString("country").orEmpty()
                )
            )
        }
        return out
    }

    private fun parsePhotonResponse(body: String): List<SearchPlace> {
        val obj = JSONObject(body)
        val features = obj.optJSONArray("features") ?: return emptyList()
        val out = ArrayList<SearchPlace>(features.length())
        for (i in 0 until features.length()) {
            val f = features.optJSONObject(i) ?: continue
            val coords = f.optJSONObject("geometry")?.optJSONArray("coordinates") ?: continue
            if (coords.length() < 2) continue
            val lng = coords.optDouble(0, Double.NaN)
            val lat = coords.optDouble(1, Double.NaN)
            if (!lat.isFinite() || !lng.isFinite()) continue
            val props = f.optJSONObject("properties") ?: JSONObject()
            val name = props.optString("name").ifBlank { props.optString("city") }
            val city = props.optString("city")
            val country = props.optString("country")
            val countryCode = props.optString("countrycode").uppercase(Locale.US)
            val display = listOf(name, city, country).filter { it.isNotBlank() }.distinct().joinToString(", ")
                .ifBlank { String.format(Locale.US, "%.4f, %.4f", lat, lng) }
            out.add(
                SearchPlace(
                    displayName = display,
                    shortName = name.ifBlank { display.substringBefore(",") },
                    lat = lat,
                    lng = lng,
                    countryCode = countryCode,
                    countryName = country
                )
            )
        }
        return out
    }

    companion object {
        const val DEFAULT_NOMINATIM_URL = "https://nominatim.openstreetmap.org"
        const val DEFAULT_PHOTON_URL = "https://photon.komoot.io"
    }
}
