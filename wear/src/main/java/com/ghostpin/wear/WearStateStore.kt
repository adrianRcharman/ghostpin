package com.ghostpin.wear

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class WearFavorite(
    val id: Long,
    val name: String,
    val lat: Double,
    val lng: Double
)

data class WearCompanionState(
    val status: String = "IDLE",
    val pinName: String = "",
    val speedKmh: Double = 0.0,
    val speedUnit: String = "km/h",
    val isPaused: Boolean = false,
    val favorites: List<WearFavorite> = emptyList(),
    val updatedAtMs: Long = 0L
)

object WearStateStore {
    const val PATH_STATE = "/ghostpin/state"
    const val PATH_CMD_KILL = "/ghostpin/cmd/kill"
    const val PATH_CMD_TOGGLE_PAUSE = "/ghostpin/cmd/toggle_pause"
    const val PATH_CMD_CYCLE_SPEED = "/ghostpin/cmd/cycle_speed"
    const val PATH_CMD_TELEPORT_FAV = "/ghostpin/cmd/teleport_fav"
    const val PATH_CMD_REQUEST_SYNC = "/ghostpin/cmd/request_sync"
    const val KEY_PAYLOAD_JSON = "payload_json"

    private const val PREFS_NAME = "ghostpin_wear_state"
    private const val KEY_LAST_JSON = "last_state_json"

    private val _state = MutableStateFlow(WearCompanionState())
    val state: StateFlow<WearCompanionState> = _state.asStateFlow()

    fun load(context: Context): WearCompanionState {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_LAST_JSON, null)
        val parsed = raw?.let { decode(it) } ?: _state.value
        _state.value = parsed
        return parsed
    }

    fun updateFromJson(context: Context, rawJson: String): WearCompanionState {
        val parsed = decode(rawJson) ?: return _state.value
        _state.value = parsed
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LAST_JSON, rawJson)
            .apply()
        return parsed
    }

    fun decode(rawJson: String): WearCompanionState? = runCatching {
        val obj = JSONObject(rawJson)
        val favArr = obj.optJSONArray("favorites") ?: JSONArray()
        val favs = buildList {
            for (i in 0 until minOf(favArr.length(), 4)) {
                val f = favArr.optJSONObject(i) ?: continue
                add(
                    WearFavorite(
                        id = f.optLong("id", 0L),
                        name = f.optString("name", "Pin"),
                        lat = f.optDouble("lat", 0.0),
                        lng = f.optDouble("lng", 0.0)
                    )
                )
            }
        }
        WearCompanionState(
            status = obj.optString("status", "IDLE"),
            pinName = obj.optString("pinName"),
            speedKmh = obj.optDouble("speedKmh", 0.0),
            speedUnit = obj.optString("speedUnit", "km/h"),
            isPaused = obj.optBoolean("isPaused", false),
            favorites = favs,
            updatedAtMs = obj.optLong("updatedAtMs", 0L)
        )
    }.getOrNull()

    fun encodeFavoriteCommand(favId: Long): ByteArray =
        JSONObject().put("favorite_id", favId).toString().toByteArray(Charsets.UTF_8)
}
