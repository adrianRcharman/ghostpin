package com.ghostpin.app.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Fetches real ground elevation in meters from Open-Meteo's free keyless Elevation API
 * (Copernicus DEM 90m dataset) with a ~110m spatial cell cache.
 */
class ElevationClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()
) {
    private val cache = ConcurrentHashMap<String, Double>()

    suspend fun getElevationMeters(lat: Double, lng: Double, fallback: Double = 15.0): Double {
        val key = "${(lat * 1000).roundToInt()}_${(lng * 1000).roundToInt()}"
        cache[key]?.let { return it }

        return withContext(Dispatchers.IO) {
            runCatching {
                val url = String.format(
                    Locale.US,
                    "https://api.open-meteo.com/v1/elevation?latitude=%.5f&longitude=%.5f",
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
                        if (!elev.isNaN()) {
                            cache[key] = elev
                            return@use elev
                        }
                    }
                    fallback
                }
            }.getOrDefault(fallback)
        }
    }
}
