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
import com.ghostpin.app.domain.model.JoystickMode
import com.ghostpin.app.domain.model.MapLayerType
import com.ghostpin.app.domain.model.SpeedUnit
import com.ghostpin.app.domain.model.ThemeMode
import com.ghostpin.app.domain.model.UseCasePreset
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

    // Floating Joystick & HUD
    val joystickMode: JoystickMode = JoystickMode.ANALOG,
    val compassModeEnabled: Boolean = false,
    val joystickSizeDp: Int = 150,
    val joystickActiveOpacity: Float = 0.92f,
    val joystickIdleOpacity: Float = 0.42f,
    val telemetryHudVisible: Boolean = false,

    // Reliability, Safety & Stealth
    val autoResumeOnBoot: Boolean = false,
    val wakeLockEnabled: Boolean = true,
    val discreetNotification: Boolean = false,
    val cooldownEnabled: Boolean = true,
    val vpnMismatchCheckEnabled: Boolean = true,

    // Automation & Local API
    val automationBroadcastEnabled: Boolean = true,
    val automationApiKey: String = "",
    val localApiEnabled: Boolean = false,
    val localApiPort: Int = 8765,
    val localApiBindAll: Boolean = false,
    val localApiToken: String = "",

    // Last Active Pin State
    val lastLat: Double = 37.7749,
    val lastLng: Double = -122.4194,
    val lastName: String = "San Francisco, CA",
    val wasActiveBeforeShutdown: Boolean = false
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val SPEED_UNIT = stringPreferencesKey("speed_unit")
        val MAP_LAYER = stringPreferencesKey("map_layer")
        val GEOFENCE_RADIUS = doublePreferencesKey("geofence_radius")
        val ACTIVE_USE_CASE = stringPreferencesKey("active_use_case")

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

        val JOYSTICK_MODE = stringPreferencesKey("joystick_mode")
        val COMPASS_MODE = booleanPreferencesKey("compass_mode")
        val JOYSTICK_SIZE_DP = intPreferencesKey("joystick_size_dp")
        val JOYSTICK_ACTIVE_OPACITY = floatPreferencesKey("joystick_active_opacity")
        val JOYSTICK_IDLE_OPACITY = floatPreferencesKey("joystick_idle_opacity")
        val TELEMETRY_HUD = booleanPreferencesKey("telemetry_hud")

        val AUTO_RESUME_BOOT = booleanPreferencesKey("auto_resume_boot")
        val WAKE_LOCK = booleanPreferencesKey("wake_lock")
        val DISCREET_NOTIF = booleanPreferencesKey("discreet_notif")
        val COOLDOWN_ENABLED = booleanPreferencesKey("cooldown_enabled")
        val VPN_CHECK = booleanPreferencesKey("vpn_check")

        val AUTOMATION_BROADCAST = booleanPreferencesKey("automation_broadcast")
        val AUTOMATION_API_KEY = stringPreferencesKey("automation_api_key")
        val LOCAL_API_ENABLED = booleanPreferencesKey("local_api_enabled")
        val LOCAL_API_PORT = intPreferencesKey("local_api_port")
        val LOCAL_API_BIND_ALL = booleanPreferencesKey("local_api_bind_all")
        val LOCAL_API_TOKEN = stringPreferencesKey("local_api_token")

        val LAST_LAT = doublePreferencesKey("last_lat")
        val LAST_LNG = doublePreferencesKey("last_lng")
        val LAST_NAME = stringPreferencesKey("last_name")
        val WAS_ACTIVE = booleanPreferencesKey("was_active")
    }

    val settingsFlow: Flow<AppSettings> = context.dataStore.data.map { p ->
        AppSettings(
            themeMode = parseEnum(p[Keys.THEME_MODE], ThemeMode.OLED_BLACK),
            dynamicColor = p[Keys.DYNAMIC_COLOR] ?: true,
            speedUnit = parseEnum(p[Keys.SPEED_UNIT], SpeedUnit.KMH),
            mapLayer = parseEnum(p[Keys.MAP_LAYER], MapLayerType.DARK),
            geofenceRadiusMeters = p[Keys.GEOFENCE_RADIUS] ?: 1000.0,
            activeUseCase = p[Keys.ACTIVE_USE_CASE] ?: UseCasePreset.GAMING.name,
            defaultSpeedKmh = p[Keys.DEFAULT_SPEED_KMH] ?: 5.0,
            pollingRateMs = (p[Keys.POLLING_RATE_MS] ?: 1000L).coerceIn(100L, 5000L),
            jitterEnabled = p[Keys.JITTER_ENABLED] ?: true,
            jitterMaxMeters = p[Keys.JITTER_MAX_METERS] ?: 1.8,
            autoAltitudeEnabled = p[Keys.AUTO_ALTITUDE] ?: true,
            manualAltitudeMeters = p[Keys.MANUAL_ALTITUDE] ?: 15.0,
            altitudeVarianceMeters = p[Keys.ALTITUDE_VARIANCE] ?: 1.0,
            accuracyFluctuationEnabled = p[Keys.ACCURACY_FLUCTUATION] ?: true,
            accuracyMinMeters = p[Keys.ACCURACY_MIN] ?: 3.0f,
            accuracyMaxMeters = p[Keys.ACCURACY_MAX] ?: 12.0f,
            turnSlowdownsEnabled = p[Keys.TURN_SLOWDOWNS] ?: true,
            stopPausesEnabled = p[Keys.STOP_PAUSES] ?: true,
            intersectionPauseSeconds = p[Keys.INTERSECTION_PAUSE_SEC] ?: 2.5,
            joystickMode = parseEnum(p[Keys.JOYSTICK_MODE], JoystickMode.ANALOG),
            compassModeEnabled = p[Keys.COMPASS_MODE] ?: false,
            joystickSizeDp = (p[Keys.JOYSTICK_SIZE_DP] ?: 150).coerceIn(100, 260),
            joystickActiveOpacity = (p[Keys.JOYSTICK_ACTIVE_OPACITY] ?: 0.92f).coerceIn(0.3f, 1.0f),
            joystickIdleOpacity = (p[Keys.JOYSTICK_IDLE_OPACITY] ?: 0.42f).coerceIn(0.15f, 1.0f),
            telemetryHudVisible = p[Keys.TELEMETRY_HUD] ?: false,
            autoResumeOnBoot = p[Keys.AUTO_RESUME_BOOT] ?: false,
            wakeLockEnabled = p[Keys.WAKE_LOCK] ?: true,
            discreetNotification = p[Keys.DISCREET_NOTIF] ?: false,
            cooldownEnabled = p[Keys.COOLDOWN_ENABLED] ?: true,
            vpnMismatchCheckEnabled = p[Keys.VPN_CHECK] ?: true,
            automationBroadcastEnabled = p[Keys.AUTOMATION_BROADCAST] ?: true,
            automationApiKey = p[Keys.AUTOMATION_API_KEY] ?: "",
            localApiEnabled = p[Keys.LOCAL_API_ENABLED] ?: false,
            localApiPort = (p[Keys.LOCAL_API_PORT] ?: 8765).coerceIn(1024, 65535),
            localApiBindAll = p[Keys.LOCAL_API_BIND_ALL] ?: false,
            localApiToken = p[Keys.LOCAL_API_TOKEN] ?: "",
            lastLat = p[Keys.LAST_LAT] ?: 37.7749,
            lastLng = p[Keys.LAST_LNG] ?: -122.4194,
            lastName = p[Keys.LAST_NAME] ?: "San Francisco, CA",
            wasActiveBeforeShutdown = p[Keys.WAS_ACTIVE] ?: false
        )
    }

    suspend fun current(): AppSettings = settingsFlow.first()

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        context.dataStore.edit { p ->
            val current = AppSettings(
                themeMode = parseEnum(p[Keys.THEME_MODE], ThemeMode.OLED_BLACK),
                dynamicColor = p[Keys.DYNAMIC_COLOR] ?: true,
                speedUnit = parseEnum(p[Keys.SPEED_UNIT], SpeedUnit.KMH),
                mapLayer = parseEnum(p[Keys.MAP_LAYER], MapLayerType.DARK),
                geofenceRadiusMeters = p[Keys.GEOFENCE_RADIUS] ?: 1000.0,
                activeUseCase = p[Keys.ACTIVE_USE_CASE] ?: UseCasePreset.GAMING.name,
                defaultSpeedKmh = p[Keys.DEFAULT_SPEED_KMH] ?: 5.0,
                pollingRateMs = p[Keys.POLLING_RATE_MS] ?: 1000L,
                jitterEnabled = p[Keys.JITTER_ENABLED] ?: true,
                jitterMaxMeters = p[Keys.JITTER_MAX_METERS] ?: 1.8,
                autoAltitudeEnabled = p[Keys.AUTO_ALTITUDE] ?: true,
                manualAltitudeMeters = p[Keys.MANUAL_ALTITUDE] ?: 15.0,
                altitudeVarianceMeters = p[Keys.ALTITUDE_VARIANCE] ?: 1.0,
                accuracyFluctuationEnabled = p[Keys.ACCURACY_FLUCTUATION] ?: true,
                accuracyMinMeters = p[Keys.ACCURACY_MIN] ?: 3.0f,
                accuracyMaxMeters = p[Keys.ACCURACY_MAX] ?: 12.0f,
                turnSlowdownsEnabled = p[Keys.TURN_SLOWDOWNS] ?: true,
                stopPausesEnabled = p[Keys.STOP_PAUSES] ?: true,
                intersectionPauseSeconds = p[Keys.INTERSECTION_PAUSE_SEC] ?: 2.5,
                joystickMode = parseEnum(p[Keys.JOYSTICK_MODE], JoystickMode.ANALOG),
                compassModeEnabled = p[Keys.COMPASS_MODE] ?: false,
                joystickSizeDp = p[Keys.JOYSTICK_SIZE_DP] ?: 150,
                joystickActiveOpacity = p[Keys.JOYSTICK_ACTIVE_OPACITY] ?: 0.92f,
                joystickIdleOpacity = p[Keys.JOYSTICK_IDLE_OPACITY] ?: 0.42f,
                telemetryHudVisible = p[Keys.TELEMETRY_HUD] ?: false,
                autoResumeOnBoot = p[Keys.AUTO_RESUME_BOOT] ?: false,
                wakeLockEnabled = p[Keys.WAKE_LOCK] ?: true,
                discreetNotification = p[Keys.DISCREET_NOTIF] ?: false,
                cooldownEnabled = p[Keys.COOLDOWN_ENABLED] ?: true,
                vpnMismatchCheckEnabled = p[Keys.VPN_CHECK] ?: true,
                automationBroadcastEnabled = p[Keys.AUTOMATION_BROADCAST] ?: true,
                automationApiKey = p[Keys.AUTOMATION_API_KEY] ?: "",
                localApiEnabled = p[Keys.LOCAL_API_ENABLED] ?: false,
                localApiPort = p[Keys.LOCAL_API_PORT] ?: 8765,
                localApiBindAll = p[Keys.LOCAL_API_BIND_ALL] ?: false,
                localApiToken = p[Keys.LOCAL_API_TOKEN] ?: "",
                lastLat = p[Keys.LAST_LAT] ?: 37.7749,
                lastLng = p[Keys.LAST_LNG] ?: -122.4194,
                lastName = p[Keys.LAST_NAME] ?: "San Francisco, CA",
                wasActiveBeforeShutdown = p[Keys.WAS_ACTIVE] ?: false
            )
            val updated = transform(current)
            p[Keys.THEME_MODE] = updated.themeMode.name
            p[Keys.DYNAMIC_COLOR] = updated.dynamicColor
            p[Keys.SPEED_UNIT] = updated.speedUnit.name
            p[Keys.MAP_LAYER] = updated.mapLayer.name
            p[Keys.GEOFENCE_RADIUS] = updated.geofenceRadiusMeters
            p[Keys.ACTIVE_USE_CASE] = updated.activeUseCase
            p[Keys.DEFAULT_SPEED_KMH] = updated.defaultSpeedKmh
            p[Keys.POLLING_RATE_MS] = updated.pollingRateMs.coerceIn(100L, 5000L)
            p[Keys.JITTER_ENABLED] = updated.jitterEnabled
            p[Keys.JITTER_MAX_METERS] = updated.jitterMaxMeters.coerceIn(0.0, 15.0)
            p[Keys.AUTO_ALTITUDE] = updated.autoAltitudeEnabled
            p[Keys.MANUAL_ALTITUDE] = updated.manualAltitudeMeters
            p[Keys.ALTITUDE_VARIANCE] = updated.altitudeVarianceMeters.coerceIn(0.0, 10.0)
            p[Keys.ACCURACY_FLUCTUATION] = updated.accuracyFluctuationEnabled
            p[Keys.ACCURACY_MIN] = updated.accuracyMinMeters.coerceIn(1.0f, 50.0f)
            p[Keys.ACCURACY_MAX] = updated.accuracyMaxMeters.coerceAtLeast(updated.accuracyMinMeters + 0.5f)
            p[Keys.TURN_SLOWDOWNS] = updated.turnSlowdownsEnabled
            p[Keys.STOP_PAUSES] = updated.stopPausesEnabled
            p[Keys.INTERSECTION_PAUSE_SEC] = updated.intersectionPauseSeconds.coerceIn(0.5, 10.0)
            p[Keys.JOYSTICK_MODE] = updated.joystickMode.name
            p[Keys.COMPASS_MODE] = updated.compassModeEnabled
            p[Keys.JOYSTICK_SIZE_DP] = updated.joystickSizeDp.coerceIn(100, 260)
            p[Keys.JOYSTICK_ACTIVE_OPACITY] = updated.joystickActiveOpacity.coerceIn(0.3f, 1.0f)
            p[Keys.JOYSTICK_IDLE_OPACITY] = updated.joystickIdleOpacity.coerceIn(0.15f, 1.0f)
            p[Keys.TELEMETRY_HUD] = updated.telemetryHudVisible
            p[Keys.AUTO_RESUME_BOOT] = updated.autoResumeOnBoot
            p[Keys.WAKE_LOCK] = updated.wakeLockEnabled
            p[Keys.DISCREET_NOTIF] = updated.discreetNotification
            p[Keys.COOLDOWN_ENABLED] = updated.cooldownEnabled
            p[Keys.VPN_CHECK] = updated.vpnMismatchCheckEnabled
            p[Keys.AUTOMATION_BROADCAST] = updated.automationBroadcastEnabled
            p[Keys.AUTOMATION_API_KEY] = updated.automationApiKey
            p[Keys.LOCAL_API_ENABLED] = updated.localApiEnabled
            p[Keys.LOCAL_API_PORT] = updated.localApiPort.coerceIn(1024, 65535)
            p[Keys.LOCAL_API_BIND_ALL] = updated.localApiBindAll
            p[Keys.LOCAL_API_TOKEN] = updated.localApiToken
            p[Keys.LAST_LAT] = updated.lastLat
            p[Keys.LAST_LNG] = updated.lastLng
            p[Keys.LAST_NAME] = updated.lastName
            p[Keys.WAS_ACTIVE] = updated.wasActiveBeforeShutdown
        }
    }

    suspend fun applyUseCasePreset(preset: UseCasePreset) {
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

    private inline fun <reified T : Enum<T>> parseEnum(raw: String?, fallback: T): T =
        if (raw == null) fallback else runCatching { enumValueOf<T>(raw) }.getOrDefault(fallback)
}
