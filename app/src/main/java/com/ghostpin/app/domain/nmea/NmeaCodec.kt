package com.ghostpin.app.domain.nmea

import com.ghostpin.app.domain.model.RecordedSpoofFix
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor

/**
 * Pure Kotlin NMEA 0183 sentence generator ($GPGGA, $GPRMC, $GPVTG) with standard XOR checksums.
 */
object NmeaCodec {

    private val TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HHmmss.SS", Locale.US).withZone(ZoneOffset.UTC)
    private val DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("ddMMyy", Locale.US).withZone(ZoneOffset.UTC)
    private const val MPS_TO_KNOTS = 1.9438444924406
    private const val MPS_TO_KMH = 3.6

    fun computeChecksum(body: String): String {
        var xor = 0
        for (ch in body) {
            xor = xor xor ch.code
        }
        return String.format(Locale.US, "%02X", xor and 0xFF)
    }

    fun formatSentence(body: String): String {
        val cleanBody = body.removePrefix("$").substringBefore('*')
        return "$$cleanBody*${computeChecksum(cleanBody)}\r\n"
    }

    fun verifyChecksum(sentence: String): Boolean {
        val trimmed = sentence.trim()
        if (!trimmed.startsWith("$")) return false
        val starIdx = trimmed.lastIndexOf('*')
        if (starIdx <= 1 || starIdx + 3 > trimmed.length) return false
        val body = trimmed.substring(1, starIdx)
        val provided = trimmed.substring(starIdx + 1, starIdx + 3).uppercase(Locale.US)
        return computeChecksum(body) == provided
    }

    fun formatLatitude(lat: Double): Pair<String, String> {
        val hemi = if (lat >= 0.0) "N" else "S"
        val absLat = abs(lat).coerceIn(0.0, 90.0)
        val deg = floor(absLat).toInt()
        val minutes = (absLat - deg) * 60.0
        return String.format(Locale.US, "%02d%07.4f", deg, minutes) to hemi
    }

    fun formatLongitude(lng: Double): Pair<String, String> {
        val hemi = if (lng >= 0.0) "E" else "W"
        val absLng = abs(lng).coerceIn(0.0, 180.0)
        val deg = floor(absLng).toInt()
        val minutes = (absLng - deg) * 60.0
        return String.format(Locale.US, "%03d%07.4f", deg, minutes) to hemi
    }

    fun encodeFix(fix: RecordedSpoofFix): String {
        val instant = Instant.ofEpochMilli(fix.timestampEpochMs)
        val timeStr = TIME_FMT.format(instant)
        val dateStr = DATE_FMT.format(instant)
        val (latStr, latHemi) = formatLatitude(fix.lat)
        val (lngStr, lngHemi) = formatLongitude(fix.lng)

        val hdop = (fix.accuracyMeters / 5.0f).coerceIn(0.5f, 99.9f)
        val sats = fix.satellites.coerceIn(0, 99)
        val speedKnots = (fix.speedMps.coerceAtLeast(0f) * MPS_TO_KNOTS)
        val speedKmh = (fix.speedMps.coerceAtLeast(0f) * MPS_TO_KMH)
        val bearing = ((fix.bearingDegrees % 360f) + 360f) % 360f

        val gga = String.format(
            Locale.US,
            "GPGGA,%s,%s,%s,%s,%s,1,%02d,%.1f,%.2f,M,0.0,M,,",
            timeStr, latStr, latHemi, lngStr, lngHemi, sats, hdop, fix.alt
        )
        val rmc = String.format(
            Locale.US,
            "GPRMC,%s,A,%s,%s,%s,%s,%.2f,%.2f,%s,,,A",
            timeStr, latStr, latHemi, lngStr, lngHemi, speedKnots, bearing, dateStr
        )
        val vtg = String.format(
            Locale.US,
            "GPVTG,%.2f,T,,M,%.2f,N,%.2f,K,A",
            bearing, speedKnots, speedKmh
        )
        return formatSentence(gga) + formatSentence(rmc) + formatSentence(vtg)
    }

    fun encodeSession(fixes: List<RecordedSpoofFix>): String {
        val sb = StringBuilder(fixes.size * 220)
        for (fix in fixes) {
            sb.append(encodeFix(fix))
        }
        return sb.toString()
    }
}
