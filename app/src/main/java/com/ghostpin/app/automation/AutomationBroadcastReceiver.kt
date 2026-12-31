package com.ghostpin.app.automation

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ghostpin.app.domain.ports.SettingsStore
import com.ghostpin.app.service.SpoofCommand
import com.ghostpin.app.service.SpoofingCommandDispatcher
import com.ghostpin.app.service.SpoofingStateHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Tasker / MacroDroid & ADB Broadcast Intents API.
 *
 * Security hardening:
 * - Disabled by default in AppSettings
 * - Requires a non-empty API key whenever enabled (constant-time MessageDigest.isEqual)
 * - Rejects NaN/Infinity/out-of-range numeric extras
 * - Serializes all JSON responses with JSONObject (no raw string interpolation)
 * - Dispatches every action through SpoofingCommandDispatcher
 *
 * Explicit ADB examples (Android 8+ requires -n or -p target):
 *   adb shell am broadcast -n com.ghostpin.app/.automation.AutomationBroadcastReceiver -a com.ghostpin.app.ACTION_TELEPORT --es api_key "<KEY>" --ef lat 35.6762 --ef lng 139.6503 --es name "Tokyo"
 *   adb shell am broadcast -n com.ghostpin.app/.automation.AutomationBroadcastReceiver -a com.ghostpin.app.ACTION_SET_SPEED --es api_key "<KEY>" --ef speed_kmh 12.5
 *   adb shell am broadcast -n com.ghostpin.app/.automation.AutomationBroadcastReceiver -a com.ghostpin.app.ACTION_STOP_MOCK --es api_key "<KEY>"
 *   adb shell am broadcast -n com.ghostpin.app/.automation.AutomationBroadcastReceiver -a com.ghostpin.app.ACTION_QUERY_STATUS --es api_key "<KEY>"
 */
class AutomationBroadcastReceiver : BroadcastReceiver(), KoinComponent {

    private val settingsStore: SettingsStore by inject()
    private val dispatcher: SpoofingCommandDispatcher by inject()

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val settings = settingsStore.current()
                if (!settings.automationBroadcastEnabled) {
                    setResultData(errorJson("Broadcast API disabled in settings"))
                    return@launch
                }

                val expectedKey = settings.automationApiKey
                if (expectedKey.isBlank()) {
                    setResultData(errorJson("Broadcast API key not configured"))
                    return@launch
                }

                val providedKey = intent.getStringExtra("api_key").orEmpty()
                if (!constantTimeEquals(expectedKey, providedKey)) {
                    setResultData(errorJson("Invalid api_key"))
                    return@launch
                }

                val response = when (action) {
                    ACTION_START_MOCK, ACTION_TELEPORT -> {
                        val lat = getFiniteDouble(intent, "lat", settings.lastLat)
                        val lng = getFiniteDouble(intent, "lng", settings.lastLng)
                        if (lat == null || lng == null) {
                            errorJson("Invalid lat/lng")
                        } else {
                            val name = intent.getStringExtra("name").orEmpty()
                            val res = dispatcher.dispatch(SpoofCommand.Teleport(lat, lng, name, "AUTOMATION"))
                            JSONObject()
                                .put("ok", res.ok)
                                .put("action", "teleport")
                                .put("lat", lat)
                                .put("lng", lng)
                                .put("message", res.message)
                                .toString()
                        }
                    }
                    ACTION_STOP_MOCK -> {
                        val res = dispatcher.dispatch(SpoofCommand.Stop)
                        JSONObject().put("ok", res.ok).put("action", "stop").put("message", res.message).toString()
                    }
                    ACTION_PAUSE_MOCK -> {
                        val res = dispatcher.dispatch(SpoofCommand.Pause)
                        JSONObject().put("ok", res.ok).put("action", "pause").put("message", res.message).toString()
                    }
                    ACTION_RESUME_MOCK -> {
                        val res = dispatcher.dispatch(SpoofCommand.Resume)
                        JSONObject().put("ok", res.ok).put("action", "resume").put("message", res.message).toString()
                    }
                    ACTION_SET_SPEED -> {
                        val speed = getFiniteDouble(intent, "speed_kmh", settings.defaultSpeedKmh)
                        if (speed == null || speed <= 0.0) {
                            errorJson("Invalid speed_kmh")
                        } else {
                            val res = dispatcher.dispatch(SpoofCommand.SetSpeed(speed))
                            JSONObject()
                                .put("ok", res.ok)
                                .put("action", "set_speed")
                                .put("speed_kmh", speed)
                                .put("message", res.message)
                                .toString()
                        }
                    }
                    ACTION_MOVE_VECTOR -> {
                        val bearing = getFiniteDouble(intent, "bearing", 0.0)
                        val distance = getFiniteDouble(intent, "distance_meters", 15.0)
                        if (bearing == null || distance == null || distance <= 0.0) {
                            errorJson("Invalid bearing or distance_meters")
                        } else {
                            val res = dispatcher.dispatch(SpoofCommand.MoveVector(bearing, distance))
                            JSONObject()
                                .put("ok", res.ok)
                                .put("action", "move_vector")
                                .put("bearing", bearing)
                                .put("distance", distance)
                                .put("message", res.message)
                                .toString()
                        }
                    }
                    ACTION_START_ROUTE -> {
                        val routeId = intent.getLongExtra("route_id", -1L)
                        val routeName = intent.getStringExtra("route_name").orEmpty()
                        val res = when {
                            routeId > 0L -> dispatcher.dispatch(SpoofCommand.StartRouteById(routeId, sourceType = "AUTOMATION"))
                            routeName.isNotBlank() -> dispatcher.dispatch(SpoofCommand.StartRouteByName(routeName, sourceType = "AUTOMATION"))
                            else -> return@launch setResultData(errorJson("Specify route_id or route_name"))
                        }
                        JSONObject()
                            .put("ok", res.ok)
                            .put("action", "start_route")
                            .put("message", res.message)
                            .toString()
                    }
                    ACTION_QUERY_STATUS -> {
                        val t = SpoofingStateHolder.telemetry.value
                        JSONObject().apply {
                            put("ok", true)
                            put("status", t.status.name)
                            put("mock_active", t.isMockFlagActive)
                            put("pin_name", t.pinName)
                            put("lat", t.actualEmitted?.lat ?: t.targetPin?.lat ?: 0.0)
                            put("lng", t.actualEmitted?.lng ?: t.targetPin?.lng ?: 0.0)
                            put("alt", t.actualEmitted?.alt ?: 0.0)
                            put("speed_kmh", t.speedMps * 3.6)
                            put("bearing", t.bearingDegrees)
                            put("accuracy", t.accuracyMeters)
                            put("cooldown_remaining_s", t.cooldownRemainingSeconds)
                        }.toString()
                    }
                    else -> errorJson("Unsupported action")
                }
                setResultData(response)
            } finally {
                pendingResult.finish()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun getFiniteDouble(intent: Intent, key: String, fallback: Double): Double? {
        val extras = intent.extras ?: return fallback.takeIf { it.isFinite() }
        if (!extras.containsKey(key)) return fallback.takeIf { it.isFinite() }
        val parsed = when (val v = extras.get(key)) {
            is Double -> v
            is Float -> v.toDouble()
            is Int -> v.toDouble()
            is Long -> v.toDouble()
            is String -> v.toDoubleOrNull()
            else -> null
        }
        return parsed?.takeIf { it.isFinite() }
    }

    private fun errorJson(message: String): String =
        JSONObject().put("ok", false).put("error", message).toString()

    companion object {
        const val ACTION_START_MOCK = "com.ghostpin.app.ACTION_START_MOCK"
        const val ACTION_TELEPORT = "com.ghostpin.app.ACTION_TELEPORT"
        const val ACTION_STOP_MOCK = "com.ghostpin.app.ACTION_STOP_MOCK"
        const val ACTION_PAUSE_MOCK = "com.ghostpin.app.ACTION_PAUSE_MOCK"
        const val ACTION_RESUME_MOCK = "com.ghostpin.app.ACTION_RESUME_MOCK"
        const val ACTION_START_ROUTE = "com.ghostpin.app.ACTION_START_ROUTE"
        const val ACTION_SET_SPEED = "com.ghostpin.app.ACTION_SET_SPEED"
        const val ACTION_MOVE_VECTOR = "com.ghostpin.app.ACTION_MOVE_VECTOR"
        const val ACTION_QUERY_STATUS = "com.ghostpin.app.ACTION_QUERY_STATUS"

        fun constantTimeEquals(expected: String, actual: String): Boolean {
            val a = expected.toByteArray(StandardCharsets.UTF_8)
            val b = actual.toByteArray(StandardCharsets.UTF_8)
            return MessageDigest.isEqual(a, b)
        }
    }
}
