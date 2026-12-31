package com.ghostpin.app.data.remote

import com.ghostpin.app.domain.model.SearchPlace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

class NominatimClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()
) {
    private val userAgent = "GhostPin-Android/1.0 (+https://github.com/adrianRcharman/ghostpin)"

    suspend fun search(query: String, limit: Int = 8): Result<List<SearchPlace>> = withContext(Dispatchers.IO) {
        runCatching {
            val encoded = URLEncoder.encode(query.trim(), StandardCharsets.UTF_8.name())
            val url = "https://nominatim.openstreetmap.org/search?q=$encoded&format=jsonv2&addressdetails=1&limit=$limit"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Accept", "application/json")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Nominatim search failed (${resp.code})")
                val body = resp.body?.string().orEmpty()
                val arr = JSONArray(body)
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
                            countryCode = addr?.optString("country_code")?.uppercase().orEmpty(),
                            countryName = addr?.optString("country").orEmpty()
                        )
                    )
                }
                out
            }
        }
    }

    suspend fun reverseGeocode(lat: Double, lng: Double): Result<SearchPlace> = withContext(Dispatchers.IO) {
        runCatching {
            val url = "https://nominatim.openstreetmap.org/reverse?lat=$lat&lon=$lng&format=jsonv2&addressdetails=1"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Accept", "application/json")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Reverse geocode failed (${resp.code})")
                val obj = JSONObject(resp.body?.string().orEmpty())
                val display = obj.optString("display_name").ifBlank {
                    String.format("%.4f, %.4f", lat, lng)
                }
                val addr = obj.optJSONObject("address")
                val city = addr?.optString("city")
                    ?.ifBlank { addr.optString("town") }
                    ?.ifBlank { addr.optString("village") }
                    ?.ifBlank { addr.optString("state") }
                    .orEmpty()
                val countryName = addr?.optString("country").orEmpty()
                val countryCode = addr?.optString("country_code")?.uppercase().orEmpty()
                val shortName = listOf(city, countryCode).filter { it.isNotBlank() }.joinToString(", ")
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
        }
    }
}
