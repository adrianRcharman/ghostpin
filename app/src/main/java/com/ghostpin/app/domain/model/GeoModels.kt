package com.ghostpin.app.domain.model

import kotlinx.serialization.Serializable

@Serializable
data class GeoPoint(
    val lat: Double,
    val lng: Double,
    val alt: Double = 0.0
)

enum class SpoofStatus {
    IDLE,
    ACTIVE,
    PAUSED,
    ROUTE_PLAYING,
    ROUTE_PAUSED
}

enum class MapLayerType(val displayName: String) {
    STANDARD("Standard"),
    DARK("Dark Vector"),
    SATELLITE("Satellite"),
    TERRAIN("Terrain")
}

enum class SpeedPreset(val label: String, val shortLabel: String, val kmh: Double) {
    WALK("Walk", "W", 5.0),
    JOG("Jog", "J", 10.0),
    BIKE("Bike", "B", 20.0),
    DRIVE("Drive", "D", 60.0),
    CUSTOM("Custom", "C", 15.0)
}

enum class SpeedUnit(val suffix: String) {
    KMH("km/h"),
    MPH("mph");

    fun fromKmh(kmh: Double): Double = when (this) {
        KMH -> kmh
        MPH -> kmh * 0.621371
    }

    fun toKmh(value: Double): Double = when (this) {
        KMH -> value
        MPH -> value / 0.621371
    }
}

enum class LoopMode(val label: String) {
    STOP("Stop at End"),
    LOOP("Loop"),
    PING_PONG("Ping-Pong")
}

enum class RoutingProfile(val label: String, val osrmProfile: String) {
    FOOT("Walking", "foot"),
    BIKE("Cycling", "cycling"),
    DRIVE("Driving", "driving")
}

enum class JoystickMode(val label: String) {
    ANALOG("Analog Stick"),
    DPAD("D-Pad")
}

enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark"),
    OLED_BLACK("OLED True Black"),
    HIGH_CONTRAST("High Contrast")
}

enum class UseCasePreset(
    val label: String,
    val subtitle: String,
    val pollingMs: Long,
    val jitterEnabled: Boolean,
    val jitterMeters: Double,
    val accuracyFluctuation: Boolean,
    val autoAltitude: Boolean,
    val defaultSpeedKmh: Double,
    val cooldownEnabled: Boolean,
    val vpnCheckEnabled: Boolean,
    val discreetNotification: Boolean
) {
    PRIVACY(
        label = "Privacy",
        subtitle = "Mask real location discreetly",
        pollingMs = 1500L,
        jitterEnabled = true,
        jitterMeters = 2.0,
        accuracyFluctuation = true,
        autoAltitude = true,
        defaultSpeedKmh = 5.0,
        cooldownEnabled = true,
        vpnCheckEnabled = true,
        discreetNotification = true
    ),
    DEV_QA(
        label = "Dev & QA",
        subtitle = "Fast exact updates, zero drift",
        pollingMs = 500L,
        jitterEnabled = false,
        jitterMeters = 0.0,
        accuracyFluctuation = false,
        autoAltitude = false,
        defaultSpeedKmh = 20.0,
        cooldownEnabled = false,
        vpnCheckEnabled = false,
        discreetNotification = false
    ),
    GAMING(
        label = "Gaming",
        subtitle = "Natural drift + cooldown guard",
        pollingMs = 1000L,
        jitterEnabled = true,
        jitterMeters = 1.8,
        accuracyFluctuation = true,
        autoAltitude = true,
        defaultSpeedKmh = 9.0,
        cooldownEnabled = true,
        vpnCheckEnabled = false,
        discreetNotification = false
    ),
    GEO_TESTING(
        label = "Geo-Test",
        subtitle = "Regional preview + IP mismatch check",
        pollingMs = 1500L,
        jitterEnabled = true,
        jitterMeters = 1.5,
        accuracyFluctuation = true,
        autoAltitude = true,
        defaultSpeedKmh = 5.0,
        cooldownEnabled = false,
        vpnCheckEnabled = true,
        discreetNotification = false
    ),
    ROUTE_SIM(
        label = "Route Sim",
        subtitle = "Smooth high-rate sensor replay",
        pollingMs = 250L,
        jitterEnabled = true,
        jitterMeters = 0.8,
        accuracyFluctuation = true,
        autoAltitude = true,
        defaultSpeedKmh = 45.0,
        cooldownEnabled = false,
        vpnCheckEnabled = false,
        discreetNotification = false
    )
}

@Serializable
data class RoutePoint(
    val lat: Double,
    val lng: Double,
    val alt: Double = 0.0,
    val pauseSeconds: Double = 0.0,
    val name: String = "",
    val timestampEpochMs: Long? = null,
    val speedKmhOverride: Double? = null
) {
    fun toGeoPoint(): GeoPoint = GeoPoint(lat, lng, alt)
}

data class TelemetrySnapshot(
    val status: SpoofStatus = SpoofStatus.IDLE,
    val targetPin: GeoPoint? = null,
    val actualEmitted: GeoPoint? = null,
    val pinName: String = "",
    val accuracyMeters: Float = 5.0f,
    val speedMps: Float = 0.0f,
    val bearingDegrees: Float = 0.0f,
    val pollingRateMs: Long = 1000L,
    val isMockFlagActive: Boolean = false,
    val isSprinting: Boolean = false,
    val isAutoWalkLocked: Boolean = false,
    val routeProgressFraction: Double = 0.0,
    val routeDistanceMeters: Double = 0.0,
    val routeRemainingMeters: Double = 0.0,
    val routePausedAtIntersection: Boolean = false,
    val cooldownRemainingSeconds: Long = 0L,
    val lastJumpDistanceMeters: Double = 0.0,
    val lastError: String? = null,
    val tickCount: Long = 0L,
    val timestampMs: Long = 0L,
    val activePlaylistName: String = "",
    val activePlaylistStepIndex: Int = 0,
    val activePlaylistStepCount: Int = 0,
    val activePlaylistStepLabel: String = "",
    val sessionDistanceMeters: Double = 0.0,
    val sessionElapsedSeconds: Long = 0L,
    val resolvedPlaceName: String = ""
)

data class TravelTimeEstimate(
    val distanceMeters: Double,
    val walkSeconds: Long,
    val driveSeconds: Long,
    val trainSeconds: Long,
    val flightSeconds: Long
)

data class CooldownState(
    val distanceMeters: Double,
    val recommendedTotalSeconds: Long,
    val expiresAtEpochMs: Long
) {
    fun remainingSeconds(nowMs: Long = System.currentTimeMillis()): Long {
        val diff = (expiresAtEpochMs - nowMs) / 1000L
        return if (diff > 0L) diff else 0L
    }
}

data class VpnMismatchState(
    val checked: Boolean = false,
    val ipAddress: String = "",
    val ipCountryCode: String = "",
    val ipCountryName: String = "",
    val ipCity: String = "",
    val spoofCountryCode: String = "",
    val spoofCountryName: String = "",
    val isMismatch: Boolean = false,
    val error: String? = null
)

data class SearchPlace(
    val displayName: String,
    val shortName: String,
    val lat: Double,
    val lng: Double,
    val countryCode: String = "",
    val countryName: String = ""
)

data class RecordingState(
    val isRecording: Boolean = false,
    val points: List<RoutePoint> = emptyList(),
    val totalDistanceMeters: Double = 0.0,
    val startedAtMs: Long = 0L
)

@Serializable
data class RecordedSpoofFix(
    val timestampEpochMs: Long,
    val lat: Double,
    val lng: Double,
    val alt: Double,
    val speedMps: Float,
    val bearingDegrees: Float,
    val accuracyMeters: Float,
    val verticalAccuracyMeters: Float,
    val satellites: Int,
    val maxCn0: Int,
    val meanCn0: Int
)

data class SpoofSessionRecordingState(
    val isRecording: Boolean = false,
    val fixCount: Int = 0,
    val startedAtMs: Long = 0L,
    val hasRecordedFixes: Boolean = false
)

data class OfflineRegionInfo(
    val id: Long,
    val name: String,
    val completedResources: Long,
    val completedBytes: Long,
    val minZoom: Double,
    val maxZoom: Double
)

data class OfflineDownloadProgress(
    val isDownloading: Boolean = false,
    val regionName: String = "",
    val progressPercent: Int = 0,
    val completedResources: Long = 0L,
    val requiredResources: Long = 0L,
    val error: String? = null
)

data class ReadinessState(
    val hasLocationPermission: Boolean = false,
    val hasBackgroundLocationPermission: Boolean = false,
    val hasMockLocationSelected: Boolean = false,
    val hasNotificationPermission: Boolean = true,
    val hasOverlayPermission: Boolean = false,
    val hasBatteryExemption: Boolean = false,
    val canScheduleExactAlarms: Boolean = true
)

data class ProviderHealth(
    val name: String,
    val active: Boolean = false,
    val lastSuccessMs: Long = 0L,
    val lastLatencyMs: Long = 0L,
    val successCount: Long = 0L,
    val failureCount: Long = 0L,
    val lastError: String? = null
)

data class ProviderDiagnosticsSnapshot(
    val providers: List<ProviderHealth> = emptyList(),
    val fusedMockActive: Boolean = false,
    val lastFixTimeMs: Long = 0L,
    val lastTickLatencyMs: Long = 0L,
    val droppedTicks: Long = 0L,
    val updatedAtMs: Long = 0L
)
