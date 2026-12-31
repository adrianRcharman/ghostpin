package com.ghostpin.app.domain.math

import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.RoutePoint
import java.util.Locale

/** Pure Kotlin RFC 7946 GeoJSON generator compatible with MapLibre GeoJsonSource(id, json). */
object GeoJsonBuilder {

    fun emptyFeatureCollection(): String = """{"type":"FeatureCollection","features":[]}"""

    fun point(point: GeoPoint?, propertiesJson: String = "{}"): String {
        if (point == null) return emptyFeatureCollection()
        return """{"type":"FeatureCollection","features":[{"type":"Feature","properties":$propertiesJson,"geometry":{"type":"Point","coordinates":[${fmt(point.lng)},${fmt(point.lat)}]}}]}"""
    }

    fun circlePolygon(center: GeoPoint?, radiusMeters: Double): String {
        if (center == null || radiusMeters <= 0.0) return emptyFeatureCollection()
        val ring = GeoMath.createCirclePolygon(center, radiusMeters, 64)
        val coords = ring.joinToString(",") { "[${fmt(it.lng)},${fmt(it.lat)}]" }
        return """{"type":"FeatureCollection","features":[{"type":"Feature","properties":{"radius":${fmt(radiusMeters)}},"geometry":{"type":"Polygon","coordinates":[[$coords]]}}]}"""
    }

    fun lineString(points: List<GeoPoint>): String {
        if (points.size < 2) return emptyFeatureCollection()
        val coords = points.joinToString(",") { "[${fmt(it.lng)},${fmt(it.lat)}]" }
        return """{"type":"FeatureCollection","features":[{"type":"Feature","properties":{},"geometry":{"type":"LineString","coordinates":[$coords]}}]}"""
    }

    fun numberedWaypoints(waypoints: List<RoutePoint>): String {
        if (waypoints.isEmpty()) return emptyFeatureCollection()
        val features = waypoints.mapIndexed { idx, wp ->
            """{"type":"Feature","properties":{"index":${idx + 1},"label":"${idx + 1}"},"geometry":{"type":"Point","coordinates":[${fmt(wp.lng)},${fmt(wp.lat)}]}}"""
        }.joinToString(",")
        return """{"type":"FeatureCollection","features":[$features]}"""
    }

    private fun fmt(v: Double): String = String.format(Locale.US, "%.7f", v)
}
