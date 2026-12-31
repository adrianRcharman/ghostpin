package com.ghostpin.app.domain.math

import com.ghostpin.app.domain.model.GeoPoint
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor

object CoordinateParser {

    private val DECIMAL_PAIR_REGEX = Regex(
        """^\s*([+-]?\d{1,3}(?:\.\d+)?)\s*°?\s*([NSns])?\s*[,;\s]\s*([+-]?\d{1,3}(?:\.\d+)?)\s*°?\s*([EWew])?\s*$"""
    )

    private val DMS_REGEX = Regex(
        """(\d{1,3})\s*[°dD]\s*(\d{1,2})\s*['′mM]\s*(\d{1,2}(?:\.\d+)?)\s*["″sS]?\s*([NSEWnsew])"""
    )

    private val DDM_REGEX = Regex(
        """(\d{1,3})\s*[°dD]\s*(\d{1,2}(?:\.\d+)?)\s*['′mM]?\s*([NSEWnsew])"""
    )

    fun parse(input: String): GeoPoint? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null

        // 1. Try DMS (e.g., 37°46'29.6"N 122°25'09.8"W or 37d 46m 29.6s N, 122d 25m 9.8s W)
        val dmsMatches = DMS_REGEX.findAll(trimmed).toList()
        if (dmsMatches.size >= 2) {
            val lat = parseDmsComponent(dmsMatches[0], expectLat = true)
            val lng = parseDmsComponent(dmsMatches[1], expectLat = false)
            if (lat != null && lng != null) {
                return GeoPoint(lat, lng)
            }
            // Handle reversed order (lng first, lat second)
            val latRev = parseDmsComponent(dmsMatches[1], expectLat = true)
            val lngRev = parseDmsComponent(dmsMatches[0], expectLat = false)
            if (latRev != null && lngRev != null) {
                return GeoPoint(latRev, lngRev)
            }
        }

        // 2. Try DDM (Degrees Decimal Minutes: 37°46.493'N 122°25.163'W or reversed lng, lat)
        val ddmMatches = DDM_REGEX.findAll(trimmed).toList()
        if (ddmMatches.size >= 2 && dmsMatches.isEmpty()) {
            val lat = parseDdmComponent(ddmMatches[0], expectLat = true)
            val lng = parseDdmComponent(ddmMatches[1], expectLat = false)
            if (lat != null && lng != null) {
                return GeoPoint(lat, lng)
            }
            val latRev = parseDdmComponent(ddmMatches[1], expectLat = true)
            val lngRev = parseDdmComponent(ddmMatches[0], expectLat = false)
            if (latRev != null && lngRev != null) {
                return GeoPoint(latRev, lngRev)
            }
        }

        // 3. Try Decimal degrees (with optional N/S/E/W hemispheres)
        val decMatch = DECIMAL_PAIR_REGEX.matchEntire(trimmed)
        if (decMatch != null) {
            val v1 = decMatch.groupValues[1].toDoubleOrNull() ?: return null
            val h1 = decMatch.groupValues[2].uppercase(Locale.US)
            val v2 = decMatch.groupValues[3].toDoubleOrNull() ?: return null
            val h2 = decMatch.groupValues[4].uppercase(Locale.US)

            val lat = applyHemisphere(v1, h1)
            val lng = applyHemisphere(v2, h2)
            if (h1 in listOf("E", "W") && h2 in listOf("N", "S")) {
                return validateAndCreate(lng, lat)
            }
            if ((h1.isNotEmpty() && h1 !in listOf("N", "S")) ||
                (h2.isNotEmpty() && h2 !in listOf("E", "W"))
            ) {
                return null
            }
            return validateAndCreate(lat, lng)
        }

        return null
    }

    private fun parseDmsComponent(match: MatchResult, expectLat: Boolean): Double? {
        val deg = match.groupValues[1].toDoubleOrNull() ?: return null
        val min = match.groupValues[2].toDoubleOrNull() ?: return null
        val sec = match.groupValues[3].toDoubleOrNull() ?: return null
        val hemi = match.groupValues[4].uppercase(Locale.US)
        if (min >= 60.0 || sec >= 60.0) return null
        if (expectLat && hemi !in listOf("N", "S")) return null
        if (!expectLat && hemi !in listOf("E", "W")) return null
        val value = deg + min / 60.0 + sec / 3600.0
        val signed = if (hemi == "S" || hemi == "W") -value else value
        val maxVal = if (expectLat) 90.0 else 180.0
        return if (signed in -maxVal..maxVal) signed else null
    }

    private fun parseDdmComponent(match: MatchResult, expectLat: Boolean): Double? {
        val deg = match.groupValues[1].toDoubleOrNull() ?: return null
        val min = match.groupValues[2].toDoubleOrNull() ?: return null
        val hemi = match.groupValues[3].uppercase(Locale.US)
        if (min >= 60.0) return null
        if (expectLat && hemi !in listOf("N", "S")) return null
        if (!expectLat && hemi !in listOf("E", "W")) return null
        val value = deg + min / 60.0
        val signed = if (hemi == "S" || hemi == "W") -value else value
        val maxVal = if (expectLat) 90.0 else 180.0
        return if (signed in -maxVal..maxVal) signed else null
    }

    private fun applyHemisphere(value: Double, hemi: String): Double = when (hemi) {
        "S", "W" -> -abs(value)
        "N", "E" -> abs(value)
        else -> value
    }

    private fun validateAndCreate(lat: Double, lng: Double): GeoPoint? {
        if (lat.isNaN() || lng.isNaN()) return null
        if (lat < -90.0 || lat > 90.0) return null
        if (lng < -180.0 || lng > 180.0) return null
        return GeoPoint(lat, lng)
    }

    fun formatDecimal(point: GeoPoint, decimals: Int = 6): String =
        String.format(Locale.US, "%.${decimals}f, %.${decimals}f", point.lat, point.lng)

    fun formatDms(point: GeoPoint): String {
        return "${toDms(point.lat, isLat = true)} ${toDms(point.lng, isLat = false)}"
    }

    private fun toDms(value: Double, isLat: Boolean): String {
        val hemi = if (isLat) {
            if (value >= 0) "N" else "S"
        } else {
            if (value >= 0) "E" else "W"
        }
        val absVal = abs(value)
        val deg = floor(absVal).toInt()
        val remMin = (absVal - deg) * 60.0
        val min = floor(remMin).toInt()
        val sec = (remMin - min) * 60.0
        return String.format(Locale.US, "%d°%02d'%05.2f\"%s", deg, min, sec, hemi)
    }
}
