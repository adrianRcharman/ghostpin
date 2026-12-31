package com.ghostpin.app.data.remote

import com.ghostpin.app.domain.ports.ElevationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.Collections
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Fetches real ground elevation in meters from Open-Meteo's free keyless Elevation API
 * (or a user-configured self-hosted endpoint) with a bounded 1024-entry LRU spatial cell cache.
 */
class ElevationClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS)
        .build(),
    private val maxCacheEntries: Int = 1024
) : ElevationProvider {

    override val providerName: String = "Open-Meteo Elevation"

    private val cache: MutableMap<String, Double> = Collections.synchronizedMap(
        object : LinkedHashMap<String, Double>(128, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Double>?): Boolean =
                size > maxCacheEntries
        }
    )

    override suspend fun getElevationMeters(
        lat: Double,
        lng: Double,
        fallback: Double,
        customBaseUrl: String
    ): Double {
        if (!lat.isFinite() || !lng.isFinite() || lat !in -90.0..90.0 || lng !in -180.0..180.0) {
            return fallback
        }
        val base = customBaseUrl.trim().trimEnd('/').ifBlank { DEFAULT_BASE_URL }
        val key = "$base|${(lat * 1000).roundToInt()}_${(lng * 1000).roundToInt()}"
        cache[key]?.let { return it }

        return withContext(Dispatchers.IO) {
            runCatching {
                val url = String.format(
                    Locale.US,
                    "%s?latitude=%.5f&longitude=%.5f",
                    base,
                    lat,
                    lng
                )
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", "GhostPin-Android/1.0")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use fallback
                    val obj = JSONObject(resp.body?.string().orEmpty())
                    val arr = obj.optJSONArray("elevation")
                    if (arr != null && arr.length() > 0) {
                        val elev = arr.optDouble(0, fallback)
                        if (elev.isFinite()) {
                            cache[key] = elev
                            return@use elev
                        }
                    }
                    // Open-Elevation compatible format: {"results":[{"elevation":...}]}
                    val results = obj.optJSONArray("results")
                    if (results != null && results.length() > 0) {
                        val elev = results.getJSONObject(0).optDouble("elevation", fallback)
                        if (elev.isFinite()) {
                            cache[key] = elev
                            return@use elev
                        }
                    }
                    fallback
                }
            }.getOrDefault(fallback)
        }
    }

    internal fun cacheSize(): Int = cache.size

    companion object {
        const val DEFAULT_BASE_URL = "https://api.open-meteo.com/v1/elevation"
    }
}
