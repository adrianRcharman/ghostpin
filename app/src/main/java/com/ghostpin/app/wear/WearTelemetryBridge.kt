package com.ghostpin.app.wear

import android.content.Context
import com.ghostpin.app.domain.ports.FavoritesRepository
import com.ghostpin.app.domain.ports.SettingsStore
import com.ghostpin.app.service.SpoofingStateHolder
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable

/**
 * Throttled phone-to-watch state publisher using the Wearable Data Layer API.
 * Safe no-op when Google Play Services Wearable or a paired watch is unavailable.
 */
class WearTelemetryBridge(
    private val context: Context,
    private val favoritesRepository: FavoritesRepository,
    private val settingsStore: SettingsStore
) {
    @Volatile
    private var lastPushMs: Long = 0L

    suspend fun pushCurrentState(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && (now - lastPushMs) < MIN_PUSH_INTERVAL_MS) return
        lastPushMs = now

        runCatching {
            val settings = settingsStore.current()
            val favs = favoritesRepository.getAll()
            val payload = WearProtocol.buildPayload(
                telemetry = SpoofingStateHolder.telemetry.value,
                speedUnit = settings.speedUnit,
                favorites = favs,
                nowMs = now
            )
            val request = PutDataMapRequest.create(WearProtocol.PATH_STATE).apply {
                dataMap.putString(WearProtocol.KEY_PAYLOAD_JSON, WearProtocol.encodePayload(payload))
                dataMap.putLong(WearProtocol.KEY_TIMESTAMP, now)
            }.asPutDataRequest().setUrgent()
            Wearable.getDataClient(context).putDataItem(request)
        }
    }

    companion object {
        private const val MIN_PUSH_INTERVAL_MS = 1500L
    }
}
