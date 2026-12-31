package com.ghostpin.app.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.ghostpin.app.data.db.ProfileEntity
import com.ghostpin.app.data.security.SecretStore
import com.ghostpin.app.domain.model.JoystickMode
import com.ghostpin.app.domain.model.MapLayerType
import com.ghostpin.app.domain.model.SpeedUnit
import com.ghostpin.app.domain.model.ThemeMode
import com.ghostpin.app.domain.model.UseCasePreset
import com.ghostpin.app.domain.ports.SettingsStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "ghostpin_settings")

@Serializable
data class AppSettings(
    // Appearance & UX
    val themeMode: ThemeMode = ThemeMode.OLED_BLACK,
    val dynamicColor: Boolean = true,
    val speedUnit: SpeedUnit = SpeedUnit.KMH,
    val mapLayer: MapLayerType = MapLayerType.DARK,
    val geofenceRadiusMeters: Double = 1000.0,
    val activeUseCase: String = UseCasePreset.GAMING.name,
    val appLanguageTag: String = "",

    // Map Overlay & Safety UX
    val showFavoritesOnMap: Boolean = true,
    val showHistoryTrailOnMap: Boolean = false,
    val confirmLargeJumps: Boolean = true,
    val largeJumpThresholdMeters: Double = 5000.0,

    // Movement & Polling
    val defaultSpeedKmh: Double = 5.0,
    val pollingRateMs: Long = 1000L,

    // Realism & Signal Physics
    val jitterEnabled: Boolean = true,
    val jitterMaxMeters: Double = 1.8,
    val autoAltitudeEnabled: Boolean = true,
    val manualAltitudeMeters: Double = 15.0,
    val altitudeVarianceMeters: Double = 1.0,
    val accuracyFluctuationEnabled: Boolean = true,
    val accuracyMinMeters: Float = 3.0f,
    val accuracyMaxMeters: Float = 12.0f,

    // Route Physics
    val turnSlowdownsEnabled: Boolean = true,
    val stopPausesEnabled: Boolean = true,
    val intersectionPauseSeconds: Double = 2.5,
    val elevationSpeedModulation: Boolean = false,
    val gpxOriginalTimingReplay: Boolean = false,

    // Floating Joystick & HUD
    val joystickMode: JoystickMode = JoystickMode.ANALOG,
    val compassModeEnabled: Boolean = false,
    val joystickSizeDp: Int = 150,
    val joystickActiveOpacity: Float = 0.92f,
    val joystickIdleOpacity: Float = 0.42f,
    val telemetryHudVisible: Boolean = false,
    val hudShowPlaceName: Boolean = true,
    val hudShowSessionStats: Boolean = true,
    val joystickHapticsEnabled: Boolean = true,
    val joystickPortraitX: Float = -1f,
    val joystickPortraitY: Float = -1f,
    val joystickLandscapeX: Float = -1f,
    val joystickLandscapeY: Float = -1f,
    val hudPortraitX: Float = -1f,
    val hudPortraitY: Float = -1f,
    val hudLandscapeX: Float = -1f,
    val hudLandscapeY: Float = -1f,

    // Reliability, Safety & Stealth
    val autoResumeOnBoot: Boolean = false,
    val wakeLockEnabled: Boolean = true,
    val discreetNotification: Boolean = false,
    val cooldownEnabled: Boolean = true,
    val vpnMismatchCheckEnabled: Boolean = true,
    val cooldownExpiresAtEpochMs: Long = 0L,
    val cooldownDistanceMeters: Double = 0.0,
    val cooldownRecommendedTotalSeconds: Long = 0L,

    // Custom Self-Hosted Endpoints & Offline Map Source
    val customOsrmUrl: String = "",
    val customGeocoderUrl: String = "",
    val usePhotonGeocoder: Boolean = false,
    val customElevationUrl: String = "",
    val customMapStyleUri: String = "",

    // Automation & Local API (secure defaults: broadcast off until enabled with key)
    val automationBroadcastEnabled: Boolean = false,
    val automationApiKey: String = "",
    val localApiEnabled: Boolean = false,
    val localApiPort: Int = 8765,
    val localApiBindAll: Boolean = false,
    val localApiTlsEnabled: Boolean = false,
    val localApiToken: String = "",

    // Last Active Pin State
    val lastLat: Double = 37.7749,
    val lastLng: Double = -122.4194,
    val lastName: String = "San Francisco, CA",
    val wasActiveBeforeShutdown: Boolean = false
)

class SettingsRepository(private val context: Context) : SettingsStore {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val SPEED_UNIT = stringPreferencesKey("speed_unit")
        val MAP_LAYER = stringPreferencesKey("map_layer")
        val GEOFENCE_RADIUS = doublePreferencesKey("geofence_radius")
        val ACTIVE_USE_CASE = stringPreferencesKey("active_use_case")
        val APP_LANGUAGE_TAG = stringPreferencesKey("app_language_tag")

        val SHOW_FAVORITES_ON_MAP = booleanPreferencesKey("show_favorites_on_map")
        val SHOW_HISTORY_TRAIL_ON_MAP = booleanPreferencesKey("show_history_trail_on_map")
        val CONFIRM_LARGE_JUMPS = booleanPreferencesKey("confirm_large_jumps")
        val LARGE_JUMP_THRESHOLD = doublePreferencesKey("large_jump_threshold")

        val DEFAULT_SPEED_KMH = doublePreferencesKey("default_speed_kmh")
        val POLLING_RATE_MS = longPreferencesKey("polling_rate_ms")

        val JITTER_ENABLED = booleanPreferencesKey("jitter_enabled")
        val JITTER_MAX_METERS = doublePreferencesKey("jitter_max_meters")
        val AUTO_ALTITUDE = booleanPreferencesKey("auto_altitude")
        val MANUAL_ALTITUDE = doublePreferencesKey("manual_altitude")
        val ALTITUDE_VARIANCE = doublePreferencesKey("altitude_variance")
        val ACCURACY_FLUCTUATION = booleanPreferencesKey("accuracy_fluctuation")
        val ACCURACY_MIN = floatPreferencesKey("accuracy_min")
        val ACCURACY_MAX = floatPreferencesKey("accuracy_max")

        val TURN_SLOWDOWNS = booleanPreferencesKey("turn_slowdowns")
        val STOP_PAUSES = booleanPreferencesKey("stop_pauses")
        val INTERSECTION_PAUSE_SEC = doublePreferencesKey("intersection_pause_sec")
        val ELEVATION_SPEED_MOD = booleanPreferencesKey("elevation_speed_mod")
        val GPX_ORIG_TIMING = booleanPreferencesKey("gpx_orig_timing")

        val JOYSTICK_MODE = stringPreferencesKey("joystick_mode")
        val COMPASS_MODE = booleanPreferencesKey("compass_mode")
        val JOYSTICK_SIZE_DP = intPreferencesKey("joystick_size_dp")
        val JOYSTICK_ACTIVE_OPACITY = floatPreferencesKey("joystick_active_opacity")
        val JOYSTICK_IDLE_OPACITY = floatPreferencesKey("joystick_idle_opacity")
        val TELEMETRY_HUD = booleanPreferencesKey("telemetry_hud")
        val HUD_SHOW_PLACE_NAME = booleanPreferencesKey("hud_show_place_name")
        val HUD_SHOW_SESSION_STATS = booleanPreferencesKey("hud_show_session_stats")
        val JOYSTICK_HAPTICS = booleanPreferencesKey("joystick_haptics")
        val JOY_PORTRAIT_X = floatPreferencesKey("joy_portrait_x")
        val JOY_PORTRAIT_Y = floatPreferencesKey("joy_portrait_y")
        val JOY_LANDSCAPE_X = floatPreferencesKey("joy_landscape_x")
        val JOY_LANDSCAPE_Y = floatPreferencesKey("joy_landscape_y")
        val HUD_PORTRAIT_X = floatPreferencesKey("hud_portrait_x")
        val HUD_PORTRAIT_Y = floatPreferencesKey("hud_portrait_y")
        val HUD_LANDSCAPE_X = floatPreferencesKey("hud_landscape_x")
        val HUD_LANDSCAPE_Y = floatPreferencesKey("hud_landscape_y")

        val AUTO_RESUME_BOOT = booleanPreferencesKey("auto_resume_boot")
        val WAKE_LOCK = booleanPreferencesKey("wake_lock")
        val DISCREET_NOTIF = booleanPreferencesKey("discreet_notif")
        val COOLDOWN_ENABLED = booleanPreferencesKey("cooldown_enabled")
        val VPN_CHECK = booleanPreferencesKey("vpn_check")
        val COOLDOWN_EXPIRES_MS = longPreferencesKey("cooldown_expires_ms")
        val COOLDOWN_DIST_M = doublePreferencesKey("cooldown_dist_m")
        val COOLDOWN_TOTAL_S = longPreferencesKey("cooldown_total_s")

        val CUSTOM_OSRM_URL = stringPreferencesKey("custom_osrm_url")
        val CUSTOM_GEOCODER_URL = stringPreferencesKey("custom_geocoder_url")
        val USE_PHOTON_GEOCODER = booleanPreferencesKey("use_photon_geocoder")
        val CUSTOM_ELEVATION_URL = stringPreferencesKey("custom_elevation_url")
        val CUSTOM_MAP_STYLE_URI = stringPreferencesKey("custom_map_style_uri")

        val AUTOMATION_BROADCAST = booleanPreferencesKey("automation_broadcast")
        val AUTOMATION_API_KEY = stringPreferencesKey("automation_api_key")
        val LOCAL_API_ENABLED = booleanPreferencesKey("local_api_enabled")
        val LOCAL_API_PORT = intPreferencesKey("local_api_port")
        val LOCAL_API_BIND_ALL = booleanPreferencesKey("local_api_bind_all")
        val LOCAL_API_TLS = booleanPreferencesKey("local_api_tls")
        val LOCAL_API_TOKEN = stringPreferencesKey("local_api_token")

        val LAST_LAT = doublePreferencesKey("last_lat")
        val LAST_LNG = doublePreferencesKey("last_lng")
        val LAST_NAME = stringPreferencesKey("last_name")
        val WAS_ACTIVE = booleanPreferencesKey("was_active")
    }

    override val settingsFlow: Flow<AppSettings> = context.dataStore.data.map { it.toAppSettings() }

    override suspend fun current(): AppSettings = settingsFlow.first()

    override suspend fun update(transform: (AppSettings) -> AppSettings) {
        context.dataStore.edit { p ->
            val current = p.toAppSettings()
            val updated = transform(current)
            val safeMinAcc = updated.accuracyMinMeters.coerceIn(1.0f, 50.0f)
            val safeMaxAcc = updated.accuracyMaxMeters.coerceAtLeast(safeMinAcc + 0.5f).coerceAtMost(100.0f)

            p[Keys.THEME_MODE] = updated.themeMode.name
            p[Keys.DYNAMIC_COLOR] = updated.dynamicColor
            p[Keys.SPEED_UNIT] = updated.speedUnit.name
            p[Keys.MAP_LAYER] = updated.mapLayer.name
            p[Keys.GEOFENCE_RADIUS] = updated.geofenceRadiusMeters.coerceIn(50.0, 500_000.0)
            p[Keys.ACTIVE_USE_CASE] = updated.activeUseCase
            p[Keys.APP_LANGUAGE_TAG] = updated.appLanguageTag

            p[Keys.SHOW_FAVORITES_ON_MAP] = updated.showFavoritesOnMap
            p[Keys.SHOW_HISTORY_TRAIL_ON_MAP] = updated.showHistoryTrailOnMap
            p[Keys.CONFIRM_LARGE_JUMPS] = updated.confirmLargeJumps
            p[Keys.LARGE_JUMP_THRESHOLD] = updated.largeJumpThresholdMeters.coerceIn(100.0, 20_000_000.0)

            p[Keys.DEFAULT_SPEED_KMH] = updated.defaultSpeedKmh.coerceIn(0.5, 250.0)
            p[Keys.POLLING_RATE_MS] = updated.pollingRateMs.coerceIn(100L, 5000L)

            p[Keys.JITTER_ENABLED] = updated.jitterEnabled
            p[Keys.JITTER_MAX_METERS] = updated.jitterMaxMeters.coerceIn(0.0, 15.0)
            p[Keys.AUTO_ALTITUDE] = updated.autoAltitudeEnabled
            p[Keys.MANUAL_ALTITUDE] = updated.manualAltitudeMeters.coerceIn(-500.0, 15_000.0)
            p[Keys.ALTITUDE_VARIANCE] = updated.altitudeVarianceMeters.coerceIn(0.0, 10.0)
            p[Keys.ACCURACY_FLUCTUATION] = updated.accuracyFluctuationEnabled
            p[Keys.ACCURACY_MIN] = safeMinAcc
            p[Keys.ACCURACY_MAX] = safeMaxAcc

            p[Keys.TURN_SLOWDOWNS] = updated.turnSlowdownsEnabled
            p[Keys.STOP_PAUSES] = updated.stopPausesEnabled
            p[Keys.INTERSECTION_PAUSE_SEC] = updated.intersectionPauseSeconds.coerceIn(0.5, 10.0)
            p[Keys.ELEVATION_SPEED_MOD] = updated.elevationSpeedModulation
            p[Keys.GPX_ORIG_TIMING] = updated.gpxOriginalTimingReplay

            p[Keys.JOYSTICK_MODE] = updated.joystickMode.name
            p[Keys.COMPASS_MODE] = updated.compassModeEnabled
            p[Keys.JOYSTICK_SIZE_DP] = updated.joystickSizeDp.coerceIn(100, 260)
            p[Keys.JOYSTICK_ACTIVE_OPACITY] = updated.joystickActiveOpacity.coerceIn(0.3f, 1.0f)
            p[Keys.JOYSTICK_IDLE_OPACITY] = updated.joystickIdleOpacity.coerceIn(0.15f, 1.0f)
            p[Keys.TELEMETRY_HUD] = updated.telemetryHudVisible
            p[Keys.HUD_SHOW_PLACE_NAME] = updated.hudShowPlaceName
            p[Keys.HUD_SHOW_SESSION_STATS] = updated.hudShowSessionStats
            p[Keys.JOYSTICK_HAPTICS] = updated.joystickHapticsEnabled
            p[Keys.JOY_PORTRAIT_X] = updated.joystickPortraitX
            p[Keys.JOY_PORTRAIT_Y] = updated.joystickPortraitY
            p[Keys.JOY_LANDSCAPE_X] = updated.joystickLandscapeX
            p[Keys.JOY_LANDSCAPE_Y] = updated.joystickLandscapeY
            p[Keys.HUD_PORTRAIT_X] = updated.hudPortraitX
            p[Keys.HUD_PORTRAIT_Y] = updated.hudPortraitY
            p[Keys.HUD_LANDSCAPE_X] = updated.hudLandscapeX
            p[Keys.HUD_LANDSCAPE_Y] = updated.hudLandscapeY

            p[Keys.AUTO_RESUME_BOOT] = updated.autoResumeOnBoot
            p[Keys.WAKE_LOCK] = updated.wakeLockEnabled
            p[Keys.DISCREET_NOTIF] = updated.discreetNotification
            p[Keys.COOLDOWN_ENABLED] = updated.cooldownEnabled
            p[Keys.VPN_CHECK] = updated.vpnMismatchCheckEnabled
            p[Keys.COOLDOWN_EXPIRES_MS] = updated.cooldownExpiresAtEpochMs.coerceAtLeast(0L)
            p[Keys.COOLDOWN_DIST_M] = updated.cooldownDistanceMeters.coerceAtLeast(0.0)
            p[Keys.COOLDOWN_TOTAL_S] = updated.cooldownRecommendedTotalSeconds.coerceAtLeast(0L)

            p[Keys.CUSTOM_OSRM_URL] = updated.customOsrmUrl.trim()
            p[Keys.CUSTOM_GEOCODER_URL] = updated.customGeocoderUrl.trim()
            p[Keys.USE_PHOTON_GEOCODER] = updated.usePhotonGeocoder
            p[Keys.CUSTOM_ELEVATION_URL] = updated.customElevationUrl.trim()
            p[Keys.CUSTOM_MAP_STYLE_URI] = updated.customMapStyleUri.trim()

            p[Keys.AUTOMATION_BROADCAST] = updated.automationBroadcastEnabled
            p[Keys.AUTOMATION_API_KEY] = SecretStore.encrypt(updated.automationApiKey)
            p[Keys.LOCAL_API_ENABLED] = updated.localApiEnabled
            p[Keys.LOCAL_API_PORT] = updated.localApiPort.coerceIn(1024, 65535)
            p[Keys.LOCAL_API_BIND_ALL] = updated.localApiBindAll
            p[Keys.LOCAL_API_TLS] = updated.localApiTlsEnabled
            p[Keys.LOCAL_API_TOKEN] = SecretStore.encrypt(updated.localApiToken)

            p[Keys.LAST_LAT] = if (updated.lastLat.isFinite()) updated.lastLat.coerceIn(-90.0, 90.0) else 37.7749
            p[Keys.LAST_LNG] = if (updated.lastLng.isFinite()) updated.lastLng.coerceIn(-180.0, 180.0) else -122.4194
            p[Keys.LAST_NAME] = updated.lastName
            p[Keys.WAS_ACTIVE] = updated.wasActiveBeforeShutdown
        }
    }

    override suspend fun applyUseCasePreset(preset: UseCasePreset) {
        update {
            it.copy(
                activeUseCase = preset.name,
                pollingRateMs = preset.pollingMs,
                jitterEnabled = preset.jitterEnabled,
                jitterMaxMeters = preset.jitterMeters,
                accuracyFluctuationEnabled = preset.accuracyFluctuation,
                autoAltitudeEnabled = preset.autoAltitude,
                defaultSpeedKmh = preset.defaultSpeedKmh,
                cooldownEnabled = preset.cooldownEnabled,
                vpnMismatchCheckEnabled = preset.vpnCheckEnabled,
                discreetNotification = preset.discreetNotification
            )
        }
    }

    override suspend fun applyProfile(profile: ProfileEntity) {
        update {
            it.copy(
                activeUseCase = profile.name,
                pollingRateMs = profile.pollingRateMs,
                jitterEnabled = profile.jitterEnabled,
                jitterMaxMeters = profile.jitterMaxMeters,
                accuracyFluctuationEnabled = profile.accuracyFluctuationEnabled,
                accuracyMinMeters = profile.accuracyMinMeters,
                accuracyMaxMeters = profile.accuracyMaxMeters,
                autoAltitudeEnabled = profile.autoAltitudeEnabled,
                manualAltitudeMeters = profile.manualAltitudeMeters,
                defaultSpeedKmh = profile.defaultSpeedKmh,
                turnSlowdownsEnabled = profile.turnSlowdownsEnabled,
                stopPausesEnabled = profile.stopPausesEnabled,
                intersectionPauseSeconds = profile.intersectionPauseSeconds,
                cooldownEnabled = profile.cooldownEnabled,
                vpnMismatchCheckEnabled = profile.vpnMismatchCheckEnabled,
                discreetNotification = profile.discreetNotification
            )
        }
    }

    /** Single Preferences -> AppSettings mapper shared by settingsFlow and update(). */
    private fun Preferences.toAppSettings(): AppSettings = AppSettings(
        themeMode = parseEnum(this[Keys.THEME_MODE], ThemeMode.OLED_BLACK),
        dynamicColor = this[Keys.DYNAMIC_COLOR] ?: true,
        speedUnit = parseEnum(this[Keys.SPEED_UNIT], SpeedUnit.KMH),
        mapLayer = parseEnum(this[Keys.MAP_LAYER], MapLayerType.DARK),
        geofenceRadiusMeters = this[Keys.GEOFENCE_RADIUS] ?: 1000.0,
        activeUseCase = this[Keys.ACTIVE_USE_CASE] ?: UseCasePreset.GAMING.name,
        appLanguageTag = this[Keys.APP_LANGUAGE_TAG] ?: "",

        showFavoritesOnMap = this[Keys.SHOW_FAVORITES_ON_MAP] ?: true,
        showHistoryTrailOnMap = this[Keys.SHOW_HISTORY_TRAIL_ON_MAP] ?: false,
        confirmLargeJumps = this[Keys.CONFIRM_LARGE_JUMPS] ?: true,
        largeJumpThresholdMeters = this[Keys.LARGE_JUMP_THRESHOLD] ?: 5000.0,

        defaultSpeedKmh = this[Keys.DEFAULT_SPEED_KMH] ?: 5.0,
        pollingRateMs = (this[Keys.POLLING_RATE_MS] ?: 1000L).coerceIn(100L, 5000L),

        jitterEnabled = this[Keys.JITTER_ENABLED] ?: true,
        jitterMaxMeters = this[Keys.JITTER_MAX_METERS] ?: 1.8,
        autoAltitudeEnabled = this[Keys.AUTO_ALTITUDE] ?: true,
        manualAltitudeMeters = this[Keys.MANUAL_ALTITUDE] ?: 15.0,
        altitudeVarianceMeters = this[Keys.ALTITUDE_VARIANCE] ?: 1.0,
        accuracyFluctuationEnabled = this[Keys.ACCURACY_FLUCTUATION] ?: true,
        accuracyMinMeters = this[Keys.ACCURACY_MIN] ?: 3.0f,
        accuracyMaxMeters = this[Keys.ACCURACY_MAX] ?: 12.0f,

        turnSlowdownsEnabled = this[Keys.TURN_SLOWDOWNS] ?: true,
        stopPausesEnabled = this[Keys.STOP_PAUSES] ?: true,
        intersectionPauseSeconds = this[Keys.INTERSECTION_PAUSE_SEC] ?: 2.5,
        elevationSpeedModulation = this[Keys.ELEVATION_SPEED_MOD] ?: false,
        gpxOriginalTimingReplay = this[Keys.GPX_ORIG_TIMING] ?: false,

        joystickMode = parseEnum(this[Keys.JOYSTICK_MODE], JoystickMode.ANALOG),
        compassModeEnabled = this[Keys.COMPASS_MODE] ?: false,
        joystickSizeDp = (this[Keys.JOYSTICK_SIZE_DP] ?: 150).coerceIn(100, 260),
        joystickActiveOpacity = (this[Keys.JOYSTICK_ACTIVE_OPACITY] ?: 0.92f).coerceIn(0.3f, 1.0f),
        joystickIdleOpacity = (this[Keys.JOYSTICK_IDLE_OPACITY] ?: 0.42f).coerceIn(0.15f, 1.0f),
        telemetryHudVisible = this[Keys.TELEMETRY_HUD] ?: false,
        hudShowPlaceName = this[Keys.HUD_SHOW_PLACE_NAME] ?: true,
        hudShowSessionStats = this[Keys.HUD_SHOW_SESSION_STATS] ?: true,
        joystickHapticsEnabled = this[Keys.JOYSTICK_HAPTICS] ?: true,
        joystickPortraitX = this[Keys.JOY_PORTRAIT_X] ?: -1f,
        joystickPortraitY = this[Keys.JOY_PORTRAIT_Y] ?: -1f,
        joystickLandscapeX = this[Keys.JOY_LANDSCAPE_X] ?: -1f,
        joystickLandscapeY = this[Keys.JOY_LANDSCAPE_Y] ?: -1f,
        hudPortraitX = this[Keys.HUD_PORTRAIT_X] ?: -1f,
        hudPortraitY = this[Keys.HUD_PORTRAIT_Y] ?: -1f,
        hudLandscapeX = this[Keys.HUD_LANDSCAPE_X] ?: -1f,
        hudLandscapeY = this[Keys.HUD_LANDSCAPE_Y] ?: -1f,

        autoResumeOnBoot = this[Keys.AUTO_RESUME_BOOT] ?: false,
        wakeLockEnabled = this[Keys.WAKE_LOCK] ?: true,
        discreetNotification = this[Keys.DISCREET_NOTIF] ?: false,
        cooldownEnabled = this[Keys.COOLDOWN_ENABLED] ?: true,
        vpnMismatchCheckEnabled = this[Keys.VPN_CHECK] ?: true,
        cooldownExpiresAtEpochMs = this[Keys.COOLDOWN_EXPIRES_MS] ?: 0L,
        cooldownDistanceMeters = this[Keys.COOLDOWN_DIST_M] ?: 0.0,
        cooldownRecommendedTotalSeconds = this[Keys.COOLDOWN_TOTAL_S] ?: 0L,

        customOsrmUrl = this[Keys.CUSTOM_OSRM_URL] ?: "",
        customGeocoderUrl = this[Keys.CUSTOM_GEOCODER_URL] ?: "",
        usePhotonGeocoder = this[Keys.USE_PHOTON_GEOCODER] ?: false,
        customElevationUrl = this[Keys.CUSTOM_ELEVATION_URL] ?: "",
        customMapStyleUri = this[Keys.CUSTOM_MAP_STYLE_URI] ?: "",

        automationBroadcastEnabled = this[Keys.AUTOMATION_BROADCAST] ?: false,
        automationApiKey = SecretStore.decrypt(this[Keys.AUTOMATION_API_KEY] ?: ""),
        localApiEnabled = this[Keys.LOCAL_API_ENABLED] ?: false,
        localApiPort = (this[Keys.LOCAL_API_PORT] ?: 8765).coerceIn(1024, 65535),
        localApiBindAll = this[Keys.LOCAL_API_BIND_ALL] ?: false,
        localApiTlsEnabled = this[Keys.LOCAL_API_TLS] ?: false,
        localApiToken = SecretStore.decrypt(this[Keys.LOCAL_API_TOKEN] ?: ""),

        lastLat = this[Keys.LAST_LAT] ?: 37.7749,
        lastLng = this[Keys.LAST_LNG] ?: -122.4194,
        lastName = this[Keys.LAST_NAME] ?: "San Francisco, CA",
        wasActiveBeforeShutdown = this[Keys.WAS_ACTIVE] ?: false
    )

    private inline fun <reified T : Enum<T>> parseEnum(raw: String?, fallback: T): T =
        if (raw == null) fallback else runCatching { enumValueOf<T>(raw) }.getOrDefault(fallback)
}
