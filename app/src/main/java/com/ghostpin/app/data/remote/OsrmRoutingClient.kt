package com.ghostpin.app.data.remote

import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.RoutePoint
import com.ghostpin.app.domain.model.RoutingProfile
import com.ghostpin.app.domain.ports.RoutingProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Snaps multi-waypoint paths to real streets, sidewalks, and bike lanes using OSRM
 * (or a user-configured self-hosted OSRM instance). Validates response code and caps
 * waypoint count per request to avoid HTTP 414 / API rejection.
 */
class OsrmRoutingClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()
) : RoutingProvider {

    override val providerName: String = "OSRM Routing"

    override suspend fun snapRoute(
        waypoints: List<RoutePoint>,
        profile: RoutingProfile,
        customBaseUrl: String
    ): Result<List<GeoPoint>> = withContext(Dispatchers.IO) {
        if (waypoints.size < 2) {
            return@withContext Result.success(waypoints.map { it.toGeoPoint() })
        }
        val valid = waypoints.filter {
            it.lat.isFinite() && it.lng.isFinite() && it.lat in -90.0..90.0 && it.lng in -180.0..180.0
        }
        if (valid.size < 2) {
            return@withContext Result.failure(IllegalArgumentException("At least 2 valid waypoints required"))
        }
        val base = customBaseUrl.trim().trimEnd('/').ifBlank { DEFAULT_BASE_URL }

        runCatching {
            val result = mutableListOf<GeoPoint>()
            // Chunk long routes into overlapping windows of <= MAX_WAYPOINTS_PER_CALL
            var start = 0
            while (start < valid.size - 1) {
                val end = minOf(start + MAX_WAYPOINTS_PER_CALL, valid.size)
                val slice = valid.subList(start, end)
                val snapped = fetchChunk(base, slice, profile)
                if (result.isEmpty()) {
                    result.addAll(snapped)
                } else {
                    result.addAll(snapped.drop(1))
                }
                if (end == valid.size) break
                start = end - 1
            }
            if (result.size < 2) valid.map { it.toGeoPoint() } else result
        }
    }

    private fun fetchChunk(base: String, slice: List<RoutePoint>, profile: RoutingProfile): List<GeoPoint> {
        val coords = slice.joinToString(";") {
            String.format(Locale.US, "%.6f,%.6f", it.lng, it.lat)
        }
        val url = "$base/route/v1/${profile.osrmProfile}/$coords?overview=full&geometries=geojson"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "GhostPin-Android/1.0 (+https://github.com/adrianRcharman/ghostpin)")
            .build()
        return client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("OSRM routing error (HTTP ${resp.code})")
            val obj = JSONObject(resp.body?.string().orEmpty())
            val code = obj.optString("code")
            if (code != "Ok") error("OSRM returned status '$code': ${obj.optString("message")}")
            val routes = obj.optJSONArray("routes") ?: error("No routes returned by OSRM")
            if (routes.length() == 0) error("Empty route list from OSRM")
            val geometry = routes.getJSONObject(0).getJSONObject("geometry")
            val coordArr = geometry.getJSONArray("coordinates")
            val out = ArrayList<GeoPoint>(coordArr.length())
            for (i in 0 until coordArr.length()) {
                val pair = coordArr.getJSONArray(i)
                val lng = pair.getDouble(0)
                val lat = pair.getDouble(1)
                if (lat.isFinite() && lng.isFinite()) {
                    out.add(GeoPoint(lat = lat, lng = lng))
                }
            }
            if (out.size < 2) slice.map { it.toGeoPoint() } else out
        }
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://router.project-osrm.org"
        const val MAX_WAYPOINTS_PER_CALL = 50
    }
}
