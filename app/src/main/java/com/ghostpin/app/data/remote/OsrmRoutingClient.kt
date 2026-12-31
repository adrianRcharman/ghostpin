package com.ghostpin.app.data.remote

import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.RoutePoint
import com.ghostpin.app.domain.model.RoutingProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Snaps multi-waypoint paths to real streets, sidewalks, and bike lanes using the free OSRM API.
 * Falls back gracefully to straight-line waypoints when offline or unreachable.
 */
class OsrmRoutingClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()
) {
    suspend fun snapRoute(
        waypoints: List<RoutePoint>,
        profile: RoutingProfile
    ): Result<List<GeoPoint>> = withContext(Dispatchers.IO) {
        if (waypoints.size < 2) {
            return@withContext Result.success(waypoints.map { it.toGeoPoint() })
        }
        runCatching {
            val coords = waypoints.joinToString(";") {
                String.format(Locale.US, "%.6f,%.6f", it.lng, it.lat)
            }
            val url = "https://router.project-osrm.org/route/v1/${profile.osrmProfile}/$coords?overview=full&geometries=geojson"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "GhostPin-Android/1.0 (+https://github.com/adrianRcharman/ghostpin)")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("OSRM routing error (${resp.code})")
                val obj = JSONObject(resp.body?.string().orEmpty())
                val routes = obj.optJSONArray("routes") ?: error("No routes returned by OSRM")
                if (routes.length() == 0) error("Empty route list from OSRM")
                val geometry = routes.getJSONObject(0).getJSONObject("geometry")
                val coordArr = geometry.getJSONArray("coordinates")
                val out = ArrayList<GeoPoint>(coordArr.length())
                for (i in 0 until coordArr.length()) {
                    val pair = coordArr.getJSONArray(i)
                    val lng = pair.getDouble(0)
                    val lat = pair.getDouble(1)
                    out.add(GeoPoint(lat = lat, lng = lng))
                }
                if (out.size < 2) waypoints.map { it.toGeoPoint() } else out
            }
        }
    }
}
