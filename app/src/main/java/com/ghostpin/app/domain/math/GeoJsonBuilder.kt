package com.ghostpin.app.domain.math

import com.ghostpin.app.data.db.FavoriteEntity
import com.ghostpin.app.data.db.HistoryEntity
import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.RoutePoint
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Pure Kotlin RFC 7946 GeoJSON generator compatible with MapLibre GeoJsonSource(id, json). */
object GeoJsonBuilder {

    const val EMPTY_FEATURE_COLLECTION: String = """{"type":"FeatureCollection","features":[]}"""

    fun point(point: GeoPoint?, propertiesJson: String = "{}"): String {
        if (point == null) return EMPTY_FEATURE_COLLECTION
        return """{"type":"FeatureCollection","features":[{"type":"Feature","properties":$propertiesJson,"geometry":{"type":"Point","coordinates":[${fmt(point.lng)},${fmt(point.lat)}]}}]}"""
    }

    fun circlePolygon(center: GeoPoint?, radiusMeters: Double): String {
        if (center == null || radiusMeters <= 0.0) return EMPTY_FEATURE_COLLECTION
        val ring = GeoMath.createCirclePolygon(center, radiusMeters, 64)
        val coords = ring.joinToString(",") { "[${fmt(it.lng)},${fmt(it.lat)}]" }
        return """{"type":"FeatureCollection","features":[{"type":"Feature","properties":{"radius":${fmt(radiusMeters)}},"geometry":{"type":"Polygon","coordinates":[[$coords]]}}]}"""
    }

    fun lineString(points: List<GeoPoint>): String {
        if (points.size < 2) return EMPTY_FEATURE_COLLECTION
        val coords = points.joinToString(",") { "[${fmt(it.lng)},${fmt(it.lat)}]" }
        return """{"type":"FeatureCollection","features":[{"type":"Feature","properties":{},"geometry":{"type":"LineString","coordinates":[$coords]}}]}"""
    }

    fun numberedWaypoints(waypoints: List<RoutePoint>): String {
        if (waypoints.isEmpty()) return EMPTY_FEATURE_COLLECTION
        val features = waypoints.mapIndexed { idx, wp ->
            """{"type":"Feature","properties":{"index":${idx + 1},"label":"${idx + 1}"},"geometry":{"type":"Point","coordinates":[${fmt(wp.lng)},${fmt(wp.lat)}]}}"""
        }.joinToString(",")
        return """{"type":"FeatureCollection","features":[$features]}"""
    }

    fun favorites(favorites: List<FavoriteEntity>): String {
        if (favorites.isEmpty()) return EMPTY_FEATURE_COLLECTION
        val arr = JSONArray()
        favorites.forEach { fav ->
            val props = JSONObject()
                .put("id", fav.id)
                .put("name", fav.name)
                .put("color", fav.colorHex.ifBlank { "#00D4AA" })
            val geom = JSONObject()
                .put("type", "Point")
                .put("coordinates", JSONArray().put(fav.lng).put(fav.lat))
            arr.put(JSONObject().put("type", "Feature").put("properties", props).put("geometry", geom))
        }
        return JSONObject().put("type", "FeatureCollection").put("features", arr).toString()
    }

    fun historyTrail(history: List<HistoryEntity>, maxItems: Int = 25): Pair<String, String> {
        val recent = history.take(maxItems).reversed()
        if (recent.isEmpty()) return EMPTY_FEATURE_COLLECTION to EMPTY_FEATURE_COLLECTION
        val pts = recent.map { GeoPoint(it.lat, it.lng) }
        val lineJson = lineString(pts)
        val arr = JSONArray()
        recent.forEachIndexed { idx, h ->
            val props = JSONObject().put("name", h.name).put("order", idx + 1)
            val geom = JSONObject().put("type", "Point").put("coordinates", JSONArray().put(h.lng).put(h.lat))
            arr.put(JSONObject().put("type", "Feature").put("properties", props).put("geometry", geom))
        }
        val ptsJson = JSONObject().put("type", "FeatureCollection").put("features", arr).toString()
        return lineJson to ptsJson
    }

    private fun fmt(v: Double): String = String.format(Locale.US, "%.7f", v)
}
