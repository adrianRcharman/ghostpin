package com.ghostpin.app.wear

import com.ghostpin.app.data.db.FavoriteEntity
import com.ghostpin.app.domain.model.SpeedUnit
import com.ghostpin.app.domain.model.SpoofStatus
import com.ghostpin.app.domain.model.TelemetrySnapshot
import org.json.JSONArray
import org.json.JSONObject

data class WearFavoriteItem(
    val id: Long,
    val name: String,
    val lat: Double,
    val lng: Double
)

data class WearStatePayload(
    val status: String = SpoofStatus.IDLE.name,
    val pinName: String = "",
    val speedKmh: Double = 0.0,
    val speedUnit: String = SpeedUnit.KMH.suffix,
    val isPaused: Boolean = false,
    val favorites: List<WearFavoriteItem> = emptyList(),
    val updatedAtMs: Long = 0L
)

/**
 * Shared Wearable Data Layer contract between the GhostPin phone app and `:wear` companion.
 */
object WearProtocol {
    const val PATH_STATE = "/ghostpin/state"
    const val PATH_CMD_PREFIX = "/ghostpin/cmd"
    const val PATH_CMD_KILL = "/ghostpin/cmd/kill"
    const val PATH_CMD_TOGGLE_PAUSE = "/ghostpin/cmd/toggle_pause"
    const val PATH_CMD_CYCLE_SPEED = "/ghostpin/cmd/cycle_speed"
    const val PATH_CMD_TELEPORT_FAV = "/ghostpin/cmd/teleport_fav"
    const val PATH_CMD_REQUEST_SYNC = "/ghostpin/cmd/request_sync"

    const val KEY_PAYLOAD_JSON = "payload_json"
    const val KEY_TIMESTAMP = "timestamp"

    fun buildPayload(
        telemetry: TelemetrySnapshot,
        speedUnit: SpeedUnit,
        favorites: List<FavoriteEntity>,
        nowMs: Long = System.currentTimeMillis()
    ): WearStatePayload = WearStatePayload(
        status = telemetry.status.name,
        pinName = telemetry.pinName,
        speedKmh = telemetry.speedMps * 3.6,
        speedUnit = speedUnit.suffix,
        isPaused = telemetry.status == SpoofStatus.PAUSED || telemetry.status == SpoofStatus.ROUTE_PAUSED,
        favorites = favorites.take(4).map { WearFavoriteItem(it.id, it.name, it.lat, it.lng) },
        updatedAtMs = nowMs
    )

    fun encodePayload(payload: WearStatePayload): String {
        val favArr = JSONArray()
        payload.favorites.forEach { f ->
            favArr.put(
                JSONObject()
                    .put("id", f.id)
                    .put("name", f.name)
                    .put("lat", f.lat)
                    .put("lng", f.lng)
            )
        }
        return JSONObject()
            .put("status", payload.status)
            .put("pinName", payload.pinName)
            .put("speedKmh", payload.speedKmh)
            .put("speedUnit", payload.speedUnit)
            .put("isPaused", payload.isPaused)
            .put("updatedAtMs", payload.updatedAtMs)
            .put("favorites", favArr)
            .toString()
    }

    fun decodePayload(rawJson: String): WearStatePayload? = runCatching {
        val obj = JSONObject(rawJson)
        val favArr = obj.optJSONArray("favorites") ?: JSONArray()
        val favs = buildList {
            for (i in 0 until favArr.length()) {
                val f = favArr.optJSONObject(i) ?: continue
                add(
                    WearFavoriteItem(
                        id = f.optLong("id", 0L),
                        name = f.optString("name", "Pin"),
                        lat = f.optDouble("lat", 0.0),
                        lng = f.optDouble("lng", 0.0)
                    )
                )
            }
        }
        WearStatePayload(
            status = obj.optString("status", SpoofStatus.IDLE.name),
            pinName = obj.optString("pinName"),
            speedKmh = obj.optDouble("speedKmh", 0.0),
            speedUnit = obj.optString("speedUnit", SpeedUnit.KMH.suffix),
            isPaused = obj.optBoolean("isPaused", false),
            favorites = favs,
            updatedAtMs = obj.optLong("updatedAtMs", 0L)
        )
    }.getOrNull()

    fun encodeFavoriteCommand(favId: Long): ByteArray =
        JSONObject().put("favorite_id", favId).toString().toByteArray(Charsets.UTF_8)

    fun decodeFavoriteCommand(bytes: ByteArray): Long? = runCatching {
        JSONObject(String(bytes, Charsets.UTF_8)).optLong("favorite_id", -1L).takeIf { it > 0L }
    }.getOrNull()
}
