package com.ghostpin.app.automation.tasker

import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.ghostpin.app.domain.model.LoopMode
import com.ghostpin.app.domain.model.SpoofStatus
import com.ghostpin.app.domain.model.TelemetrySnapshot
import java.util.Locale

enum class TaskerActionType(val label: String) {
    TELEPORT("Teleport"),
    START_ROUTE("Start Route"),
    START_PATROL("Start Geofence Patrol"),
    APPLY_PROFILE("Apply Profile"),
    PAUSE("Pause Spoofing"),
    RESUME("Resume Spoofing"),
    STOP("Emergency Kill Stop")
}

data class TaskerActionSpec(
    val type: TaskerActionType,
    val lat: Double = 0.0,
    val lng: Double = 0.0,
    val name: String = "",
    val routeId: Long = -1L,
    val routeName: String = "",
    val speedKmh: Double? = null,
    val loopMode: LoopMode? = null,
    val radiusMeters: Double = 500.0,
    val profileId: Long = -1L,
    val profileName: String = ""
)

enum class TaskerConditionState(val label: String) {
    ANY_ACTIVE("Spoofing Active (any)"),
    ACTIVE("Pinned Active"),
    PAUSED("Paused"),
    ROUTE_PLAYING("Route Playing"),
    IDLE("Idle / Off")
}

/**
 * Locale / Tasker Plugin API contract (`com.twofortyfouram.locale.intent.*`).
 * Compatible with Tasker, MacroDroid, Automate, and Locale without manual intent crafting.
 */
object TaskerPluginContract {
    const val ACTION_EDIT_SETTING = "com.twofortyfouram.locale.intent.action.EDIT_SETTING"
    const val ACTION_FIRE_SETTING = "com.twofortyfouram.locale.intent.action.FIRE_SETTING"
    const val ACTION_EDIT_CONDITION = "com.twofortyfouram.locale.intent.action.EDIT_CONDITION"
    const val ACTION_QUERY_CONDITION = "com.twofortyfouram.locale.intent.action.QUERY_CONDITION"
    const val ACTION_REQUEST_QUERY = "com.twofortyfouram.locale.intent.action.REQUEST_QUERY"

    const val EXTRA_BUNDLE = "com.twofortyfouram.locale.intent.extra.BUNDLE"
    const val EXTRA_BLURB = "com.twofortyfouram.locale.intent.extra.BLURB"
    const val EXTRA_ACTIVITY = "com.twofortyfouram.locale.intent.extra.ACTIVITY"
    const val EXTRA_VARIABLES = "net.dinglisch.android.tasker.extras.VARIABLES"

    const val RESULT_CONDITION_SATISFIED = 16
    const val RESULT_CONDITION_UNSATISFIED = 17
    const val RESULT_CONDITION_UNKNOWN = 18

    private const val KEY_ACTION_TYPE = "action_type"
    private const val KEY_LAT = "lat"
    private const val KEY_LNG = "lng"
    private const val KEY_NAME = "name"
    private const val KEY_ROUTE_ID = "route_id"
    private const val KEY_ROUTE_NAME = "route_name"
    private const val KEY_SPEED_KMH = "speed_kmh"
    private const val KEY_LOOP_MODE = "loop_mode"
    private const val KEY_RADIUS = "radius_meters"
    private const val KEY_PROFILE_ID = "profile_id"
    private const val KEY_PROFILE_NAME = "profile_name"
    private const val KEY_CONDITION = "condition_state"

    fun encodeAction(spec: TaskerActionSpec): Bundle = Bundle().apply {
        putString(KEY_ACTION_TYPE, spec.type.name)
        putDouble(KEY_LAT, spec.lat)
        putDouble(KEY_LNG, spec.lng)
        putString(KEY_NAME, spec.name)
        putLong(KEY_ROUTE_ID, spec.routeId)
        putString(KEY_ROUTE_NAME, spec.routeName)
        spec.speedKmh?.let { putDouble(KEY_SPEED_KMH, it) }
        spec.loopMode?.let { putString(KEY_LOOP_MODE, it.name) }
        putDouble(KEY_RADIUS, spec.radiusMeters)
        putLong(KEY_PROFILE_ID, spec.profileId)
        putString(KEY_PROFILE_NAME, spec.profileName)
    }

    fun decodeAction(bundle: Bundle?): TaskerActionSpec? {
        if (bundle == null) return null
        val typeName = bundle.getString(KEY_ACTION_TYPE) ?: return null
        val type = runCatching { TaskerActionType.valueOf(typeName) }.getOrNull() ?: return null
        val speed = if (bundle.containsKey(KEY_SPEED_KMH)) {
            bundle.getDouble(KEY_SPEED_KMH, Double.NaN).takeIf { it.isFinite() && it > 0.0 }
        } else null
        val loop = bundle.getString(KEY_LOOP_MODE)?.let {
            runCatching { LoopMode.valueOf(it) }.getOrNull()
        }
        return TaskerActionSpec(
            type = type,
            lat = bundle.getDouble(KEY_LAT, 0.0),
            lng = bundle.getDouble(KEY_LNG, 0.0),
            name = bundle.getString(KEY_NAME).orEmpty(),
            routeId = bundle.getLong(KEY_ROUTE_ID, -1L),
            routeName = bundle.getString(KEY_ROUTE_NAME).orEmpty(),
            speedKmh = speed,
            loopMode = loop,
            radiusMeters = bundle.getDouble(KEY_RADIUS, 500.0).coerceAtLeast(20.0),
            profileId = bundle.getLong(KEY_PROFILE_ID, -1L),
            profileName = bundle.getString(KEY_PROFILE_NAME).orEmpty()
        )
    }

    fun buildActionBlurb(spec: TaskerActionSpec): String = when (spec.type) {
        TaskerActionType.TELEPORT -> "Teleport: ${spec.name.ifBlank { String.format(Locale.US, "%.4f, %.4f", spec.lat, spec.lng) }}"
        TaskerActionType.START_ROUTE -> "Route: ${spec.routeName.ifBlank { "#${spec.routeId}" }}"
        TaskerActionType.START_PATROL -> "Patrol (${spec.radiusMeters.toInt()}m): ${spec.name.ifBlank { String.format(Locale.US, "%.3f, %.3f", spec.lat, spec.lng) }}"
        TaskerActionType.APPLY_PROFILE -> "Profile: ${spec.profileName.ifBlank { "#${spec.profileId}" }}"
        TaskerActionType.PAUSE -> "Pause spoofing"
        TaskerActionType.RESUME -> "Resume spoofing"
        TaskerActionType.STOP -> "Emergency Kill Stop"
    }

    fun encodeCondition(state: TaskerConditionState): Bundle = Bundle().apply {
        putString(KEY_CONDITION, state.name)
    }

    fun decodeCondition(bundle: Bundle?): TaskerConditionState? {
        val raw = bundle?.getString(KEY_CONDITION) ?: return null
        return runCatching { TaskerConditionState.valueOf(raw) }.getOrNull()
    }

    fun evaluateCondition(expected: TaskerConditionState, actual: SpoofStatus): Boolean = when (expected) {
        TaskerConditionState.ANY_ACTIVE -> actual != SpoofStatus.IDLE
        TaskerConditionState.ACTIVE -> actual == SpoofStatus.ACTIVE
        TaskerConditionState.PAUSED -> actual == SpoofStatus.PAUSED || actual == SpoofStatus.ROUTE_PAUSED
        TaskerConditionState.ROUTE_PLAYING -> actual == SpoofStatus.ROUTE_PLAYING
        TaskerConditionState.IDLE -> actual == SpoofStatus.IDLE
    }

    fun buildVariablesBundle(telemetry: TelemetrySnapshot): Bundle = Bundle().apply {
        val pin = telemetry.actualEmitted ?: telemetry.targetPin
        putString("%ghostpin_status", telemetry.status.name)
        putString("%ghostpin_lat", pin?.let { String.format(Locale.US, "%.6f", it.lat) }.orEmpty())
        putString("%ghostpin_lng", pin?.let { String.format(Locale.US, "%.6f", it.lng) }.orEmpty())
        putString("%ghostpin_pin_name", telemetry.pinName)
        putString("%ghostpin_speed_kmh", String.format(Locale.US, "%.1f", telemetry.speedMps * 3.6))
    }

    fun notifyConditionChanged(context: Context) {
        val intent = Intent(ACTION_REQUEST_QUERY).apply {
            putExtra(EXTRA_ACTIVITY, TaskerConditionConfigActivity::class.java.name)
        }
        runCatching { context.sendBroadcast(intent) }
    }
}
