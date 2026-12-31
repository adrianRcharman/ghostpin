package com.ghostpin.app.service

import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.ghostpin.app.GhostPinApp
import com.ghostpin.app.domain.model.SpoofStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Android Quick Settings pull-down tile for 1-tap GhostPin On/Off toggling. */
class SpoofTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        val status = SpoofingStateHolder.telemetry.value.status
        if (status != SpoofStatus.IDLE) {
            SpoofingForegroundService.sendAction(this, SpoofingForegroundService.ACTION_KILL_SWITCH)
            refreshTile(forceActive = false)
        } else {
            val app = applicationContext as GhostPinApp
            CoroutineScope(Dispatchers.IO).launch {
                val s = app.settingsRepository.current()
                SpoofingForegroundService.sendTeleport(
                    context = applicationContext,
                    lat = s.lastLat,
                    lng = s.lastLng,
                    name = s.lastName,
                    sourceType = "QS_TILE"
                )
            }
            refreshTile(forceActive = true)
        }
    }

    private fun refreshTile(forceActive: Boolean? = null) {
        val tile = qsTile ?: return
        val telemetry = SpoofingStateHolder.telemetry.value
        val active = forceActive ?: (telemetry.status != SpoofStatus.IDLE)
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "GhostPin"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (active) {
                telemetry.pinName.ifBlank { "Active" }
            } else {
                "Off"
            }
        }
        tile.updateTile()
    }

    companion object {
        fun requestTileUpdate(context: Context) {
            runCatching {
                requestListeningState(
                    context,
                    ComponentName(context, SpoofTileService::class.java)
                )
            }
        }
    }
}
