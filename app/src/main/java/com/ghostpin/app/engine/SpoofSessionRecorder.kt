package com.ghostpin.app.engine

import com.ghostpin.app.domain.gpx.GpxCodec
import com.ghostpin.app.domain.model.RecordedSpoofFix
import com.ghostpin.app.domain.model.RoutePoint
import com.ghostpin.app.domain.model.SpoofSessionRecordingState
import com.ghostpin.app.domain.nmea.NmeaCodec
import com.ghostpin.app.domain.realism.RealisticFix
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant
import java.util.Locale

/**
 * Thread-safe recorder capturing every synthetic [RealisticFix] injected by GhostPin
 * for reproducible QA replay and GPX 1.1 / NMEA 0183 export.
 */
class SpoofSessionRecorder(
    private val maxFixes: Int = MAX_RECORDED_FIXES
) {
    private val lock = Any()
    private val fixes = ArrayList<RecordedSpoofFix>()

    private val _state = MutableStateFlow(SpoofSessionRecordingState())
    val state: StateFlow<SpoofSessionRecordingState> = _state.asStateFlow()

    fun start(nowMs: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            fixes.clear()
            _state.value = SpoofSessionRecordingState(
                isRecording = true,
                fixCount = 0,
                startedAtMs = nowMs,
                hasRecordedFixes = false
            )
        }
    }

    fun stop(): List<RecordedSpoofFix> = synchronized(lock) {
        val snapshot = fixes.toList()
        _state.value = _state.value.copy(
            isRecording = false,
            fixCount = snapshot.size,
            hasRecordedFixes = snapshot.isNotEmpty()
        )
        snapshot
    }

    fun clear() {
        synchronized(lock) {
            fixes.clear()
            _state.value = SpoofSessionRecordingState()
        }
    }

    fun record(fix: RealisticFix, timestampEpochMs: Long) {
        synchronized(lock) {
            if (!_state.value.isRecording) return
            if (fixes.size >= maxFixes) {
                fixes.removeAt(0)
            }
            fixes.add(
                RecordedSpoofFix(
                    timestampEpochMs = timestampEpochMs,
                    lat = fix.point.lat,
                    lng = fix.point.lng,
                    alt = fix.point.alt,
                    speedMps = fix.speedMps,
                    bearingDegrees = fix.bearingDegrees,
                    accuracyMeters = fix.accuracyMeters,
                    verticalAccuracyMeters = fix.verticalAccuracyMeters,
                    satellites = fix.satellites,
                    maxCn0 = fix.maxCn0,
                    meanCn0 = fix.meanCn0
                )
            )
            _state.value = _state.value.copy(
                fixCount = fixes.size,
                hasRecordedFixes = true
            )
        }
    }

    fun snapshotFixes(): List<RecordedSpoofFix> = synchronized(lock) { fixes.toList() }

    fun toReplayRoutePoints(input: List<RecordedSpoofFix> = snapshotFixes()): List<RoutePoint> =
        input.map {
            RoutePoint(
                lat = it.lat,
                lng = it.lng,
                alt = it.alt,
                timestampEpochMs = it.timestampEpochMs,
                speedKmhOverride = if (it.speedMps > 0.05f) it.speedMps * 3.6 else null
            )
        }

    fun exportNmea(input: List<RecordedSpoofFix> = snapshotFixes()): String =
        NmeaCodec.encodeSession(input)

    fun exportGpx(name: String, input: List<RecordedSpoofFix> = snapshotFixes()): String {
        val safeName = GpxCodec.escapeXml(name.ifBlank { "GhostPin QA Session" })
        val sb = StringBuilder(input.size * 260 + 256)
        sb.appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        sb.appendLine("""<gpx version="1.1" creator="GhostPin-Android" xmlns="http://www.topografix.com/GPX/1/1" xmlns:ghostpin="https://github.com/adrianRcharman/ghostpin">""")
        sb.appendLine("  <metadata><name>$safeName</name></metadata>")
        sb.appendLine("  <trk>")
        sb.appendLine("    <name>$safeName</name>")
        sb.appendLine("    <trkseg>")
        for (f in input) {
            val latStr = String.format(Locale.US, "%.7f", f.lat)
            val lonStr = String.format(Locale.US, "%.7f", f.lng)
            val eleStr = String.format(Locale.US, "%.2f", f.alt)
            sb.append("""      <trkpt lat="$latStr" lon="$lonStr">""")
            sb.append("<ele>$eleStr</ele>")
            sb.append("<time>${Instant.ofEpochMilli(f.timestampEpochMs)}</time>")
            sb.append("<extensions>")
            sb.append("<ghostpin:accuracy>${String.format(Locale.US, "%.2f", f.accuracyMeters)}</ghostpin:accuracy>")
            sb.append("<ghostpin:verticalAccuracy>${String.format(Locale.US, "%.2f", f.verticalAccuracyMeters)}</ghostpin:verticalAccuracy>")
            sb.append("<ghostpin:speedMps>${String.format(Locale.US, "%.3f", f.speedMps)}</ghostpin:speedMps>")
            sb.append("<ghostpin:bearing>${String.format(Locale.US, "%.2f", f.bearingDegrees)}</ghostpin:bearing>")
            sb.append("<ghostpin:satellites>${f.satellites}</ghostpin:satellites>")
            sb.append("<ghostpin:maxCn0>${f.maxCn0}</ghostpin:maxCn0>")
            sb.append("<ghostpin:meanCn0>${f.meanCn0}</ghostpin:meanCn0>")
            sb.append("</extensions>")
            sb.appendLine("</trkpt>")
        }
        sb.appendLine("    </trkseg>")
        sb.appendLine("  </trk>")
        sb.appendLine("</gpx>")
        return sb.toString()
    }

    companion object {
        const val MAX_RECORDED_FIXES = 50_000
    }
}
