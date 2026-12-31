package com.ghostpin.wear

import android.content.Context
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object WearPhoneClient {

    suspend fun sendCommand(context: Context, path: String, payload: ByteArray = ByteArray(0)) =
        withContext(Dispatchers.IO) {
            runCatching {
                val nodes = Tasks.await(Wearable.getNodeClient(context).connectedNodes)
                val messageClient = Wearable.getMessageClient(context)
                nodes.forEach { node ->
                    Tasks.await(messageClient.sendMessage(node.id, path, payload))
                }
            }
        }

    suspend fun sendKill(context: Context) = sendCommand(context, WearStateStore.PATH_CMD_KILL)

    suspend fun sendTogglePause(context: Context) = sendCommand(context, WearStateStore.PATH_CMD_TOGGLE_PAUSE)

    suspend fun sendCycleSpeed(context: Context) = sendCommand(context, WearStateStore.PATH_CMD_CYCLE_SPEED)

    suspend fun sendTeleportFavorite(context: Context, favId: Long) =
        sendCommand(context, WearStateStore.PATH_CMD_TELEPORT_FAV, WearStateStore.encodeFavoriteCommand(favId))

    suspend fun requestSync(context: Context) = sendCommand(context, WearStateStore.PATH_CMD_REQUEST_SYNC)
}
