package com.ghostpin.app.domain.math

import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.RoutePoint
import java.util.Locale
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

object GeoMath {
    const val EARTH_RADIUS_METERS = 6_371_000.0

    fun haversineDistanceMeters(a: GeoPoint, b: GeoPoint): Double =
        haversineDistanceMeters(a.lat, a.lng, b.lat, b.lng)

    fun haversineDistanceMeters(
        lat1: Double,
        lng1: Double,
        lat2: Double,
        lng2: Double
    ): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val rLat1 = Math.toRadians(lat1)
        val rLat2 = Math.toRadians(lat2)

        val sinDLat = sin(dLat / 2.0)
        val sinDLng = sin(dLng / 2.0)
        val h = sinDLat * sinDLat + cos(rLat1) * cos(rLat2) * sinDLng * sinDLng
        val c = 2.0 * atan2(sqrt(h.coerceIn(0.0, 1.0)), sqrt((1.0 - h).coerceIn(0.0, 1.0)))
        return EARTH_RADIUS_METERS * c
    }

    /** Forward azimuth in degrees [0, 360). */
    fun bearingBetween(a: GeoPoint, b: GeoPoint): Double {
        val lat1 = Math.toRadians(a.lat)
        val lat2 = Math.toRadians(b.lat)
        val dLng = Math.toRadians(b.lng - a.lng)
        val y = sin(dLng) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLng)
        return normalizeAngle(Math.toDegrees(atan2(y, x)))
    }

    /** Spherical destination point given distance in meters and bearing in degrees. */
    fun offsetPoint(
        origin: GeoPoint,
        distanceMeters: Double,
        bearingDegrees: Double
    ): GeoPoint {
        if (distanceMeters == 0.0) return origin
        val angDist = distanceMeters / EARTH_RADIUS_METERS
        val brng = Math.toRadians(bearingDegrees)
        val lat1 = Math.toRadians(origin.lat)
        val lng1 = Math.toRadians(origin.lng)

        val sinLat1 = sin(lat1)
        val cosLat1 = cos(lat1)
        val sinAng = sin(angDist)
        val cosAng = cos(angDist)

        val lat2 = asin((sinLat1 * cosAng + cosLat1 * sinAng * cos(brng)).coerceIn(-1.0, 1.0))
        val lng2 = lng1 + atan2(sin(brng) * sinAng * cosLat1, cosAng - sinLat1 * sin(lat2))

        return GeoPoint(
            lat = Math.toDegrees(lat2).coerceIn(-90.0, 90.0),
            lng = normalizeLongitude(Math.toDegrees(lng2)),
            alt = origin.alt
        )
    }

    /** Simple linear interpolation suitable for route segments and short-to-medium spans. */
    fun interpolate(a: GeoPoint, b: GeoPoint, fraction: Double): GeoPoint {
        val f = fraction.coerceIn(0.0, 1.0)
        // Handle antimeridian cleanly
        var dLng = b.lng - a.lng
        if (dLng > 180.0) dLng -= 360.0
        if (dLng < -180.0) dLng += 360.0
        return GeoPoint(
            lat = (a.lat + (b.lat - a.lat) * f).coerceIn(-90.0, 90.0),
            lng = normalizeLongitude(a.lng + dLng * f),
            alt = a.alt + (b.alt - a.alt) * f
        )
    }

    /** Area-uniform random point inside a circle of radiusMeters around center. */
    fun randomPointInRadius(
        center: GeoPoint,
        radiusMeters: Double,
        random: Random = Random.Default
    ): GeoPoint {
        if (radiusMeters <= 0.0) return center
        val dist = sqrt(random.nextDouble()) * radiusMeters
        val bearing = random.nextDouble() * 360.0
        return offsetPoint(center, dist, bearing)
    }

    /** Closed GeoJSON-ready polygon ring approximating a circle. */
    fun createCirclePolygon(
        center: GeoPoint,
        radiusMeters: Double,
        vertices: Int = 64
    ): List<GeoPoint> {
        val count = vertices.coerceAtLeast(12)
        val result = ArrayList<GeoPoint>(count + 1)
        for (i in 0 until count) {
            val angle = (i.toDouble() / count.toDouble()) * 360.0
            result.add(offsetPoint(center, radiusMeters, angle))
        }
        result.add(result.first())
        return result
    }

    /** Deflection angle [0, 180] degrees at p1 traveling p0 -> p1 -> p2. 0 = straight, 180 = U-turn. */
    fun turnAngleDegrees(p0: GeoPoint, p1: GeoPoint, p2: GeoPoint): Double {
        val b1 = bearingBetween(p0, p1)
        val b2 = bearingBetween(p1, p2)
        val diff = normalizeLongitude(b2 - b1)
        return kotlin.math.abs(diff)
    }

    fun normalizeAngle(deg: Double): Double {
        val m = ((deg % 360.0) + 360.0) % 360.0
        return if (m == 360.0) 0.0 else m
    }

    /** Euclidean wrap into [-180.0, 180.0) safe for arbitrary negative or positive longitudes. */
    fun normalizeLongitude(lng: Double): Double {
        val wrapped = ((((lng + 180.0) % 360.0) + 360.0) % 360.0) - 180.0
        return if (wrapped == 180.0) -180.0 else wrapped
    }

    fun cardinalDirection(bearingDegrees: Double): String {
        val dirs = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        val idx = ((normalizeAngle(bearingDegrees) / 45.0).roundToInt()) % 8
        return dirs[idx]
    }

    fun formatDistance(meters: Double): String = when {
        meters < 1000.0 -> "${meters.roundToInt()} m"
        meters < 10_000.0 -> String.format(Locale.US, "%.2f km", meters / 1000.0)
        else -> String.format(Locale.US, "%.1f km", meters / 1000.0)
    }

    fun formatDuration(seconds: Long): String {
        val s = seconds.coerceAtLeast(0L)
        val h = s / 3600L
        val m = (s % 3600L) / 60L
        val sec = s % 60L
        return when {
            h > 0 -> String.format(Locale.US, "%dh %02dm", h, m)
            m > 0 -> String.format(Locale.US, "%dm %02ds", m, sec)
            else -> "${sec}s"
        }
    }

    /** Great-circle angular distance helper in radians (used in tests/calculations). */
    fun angularDistanceRad(a: GeoPoint, b: GeoPoint): Double {
        val lat1 = Math.toRadians(a.lat)
        val lat2 = Math.toRadians(b.lat)
        val dLng = Math.toRadians(b.lng - a.lng)
        val v = (sin(lat1) * sin(lat2) + cos(lat1) * cos(lat2) * cos(dLng)).coerceIn(-1.0, 1.0)
        return acos(v)
    }

    fun clampLatLng(lat: Double, lng: Double, alt: Double = 0.0): GeoPoint = GeoPoint(
        lat = lat.coerceIn(-90.0, 90.0),
        lng = normalizeLongitude(lng),
        alt = alt
    )

    data class SegmentProjection(
        val insertIndex: Int,
        val projectedPoint: GeoPoint,
        val distanceMeters: Double
    )

    /**
     * Finds the nearest point along any consecutive segment waypoints[i] -> waypoints[i+1]
     * using local equirectangular projection for fast, accurate mid-segment pin insertion.
     */
    fun nearestSegmentInsertion(tap: GeoPoint, waypoints: List<RoutePoint>): SegmentProjection? {
        if (waypoints.size < 2) return null
        val cosLat = cos(Math.toRadians(tap.lat)).coerceAtLeast(0.01)
        var best: SegmentProjection? = null

        for (i in 0 until waypoints.size - 1) {
            val a = waypoints[i].toGeoPoint()
            val b = waypoints[i + 1].toGeoPoint()

            val ax = (a.lng - tap.lng) * cosLat * 111_320.0
            val ay = (a.lat - tap.lat) * 110_540.0
            val bx = (b.lng - tap.lng) * cosLat * 111_320.0
            val by = (b.lat - tap.lat) * 110_540.0

            val dx = bx - ax
            val dy = by - ay
            val lenSq = dx * dx + dy * dy
            val t = if (lenSq > 1e-9) (-(ax * dx + ay * dy) / lenSq).coerceIn(0.0, 1.0) else 0.0
            val proj = interpolate(a, b, t)
            val dist = haversineDistanceMeters(tap, proj)

            if (best == null || dist < best.distanceMeters) {
                best = SegmentProjection(
                    insertIndex = i + 1,
                    projectedPoint = proj,
                    distanceMeters = dist
                )
            }
        }
        return best
    }
}
