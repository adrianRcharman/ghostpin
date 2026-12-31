package com.ghostpin.wear

import androidx.wear.tiles.TileService
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.WearableListenerService

class WearStateListenerService : WearableListenerService() {

    override fun onDataChanged(dataEvents: DataEventBuffer) {
        var updated = false
        for (event in dataEvents) {
            if (event.type == DataEvent.TYPE_CHANGED && event.dataItem.uri.path == WearStateStore.PATH_STATE) {
                val map = DataMapItem.fromDataItem(event.dataItem).dataMap
                val json = map.getString(WearStateStore.KEY_PAYLOAD_JSON) ?: continue
                WearStateStore.updateFromJson(this, json)
                updated = true
            }
        }
        if (updated) {
            runCatching {
                TileService.getUpdater(this).requestUpdate(GhostPinTileService::class.java)
            }
        }
    }
}
