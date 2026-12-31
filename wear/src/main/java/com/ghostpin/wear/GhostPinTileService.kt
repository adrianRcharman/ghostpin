package com.ghostpin.wear

import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.sp
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.guava.future
import java.util.Locale

class GhostPinTileService : TileService() {

    private val scope = CoroutineScope(Dispatchers.IO)

    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> =
        scope.future {
            val state = WearStateStore.load(this@GhostPinTileService)
            when (requestParams.currentState.lastClickableId) {
                CLICK_KILL -> WearPhoneClient.sendKill(this@GhostPinTileService)
                CLICK_PAUSE -> WearPhoneClient.sendTogglePause(this@GhostPinTileService)
                CLICK_SPEED -> WearPhoneClient.sendCycleSpeed(this@GhostPinTileService)
                else -> {
                    val id = requestParams.currentState.lastClickableId
                    if (id.startsWith(CLICK_FAV_PREFIX)) {
                        val favId = id.removePrefix(CLICK_FAV_PREFIX).toLongOrNull()
                        if (favId != null) WearPhoneClient.sendTeleportFavorite(this@GhostPinTileService, favId)
                    }
                }
            }
            val layout = buildTileLayout(state)
            TileBuilders.Tile.Builder()
                .setResourcesVersion(RESOURCES_VERSION)
                .setTileTimeline(
                    TimelineBuilders.Timeline.Builder()
                        .addTimelineEntry(
                            TimelineBuilders.TimelineEntry.Builder()
                                .setLayout(LayoutElementBuilders.Layout.Builder().setRoot(layout).build())
                                .build()
                        )
                        .build()
                )
                .build()
        }

    override fun onTileResourcesRequest(
        requestParams: RequestBuilders.ResourcesRequest
    ): ListenableFuture<ResourceBuilders.Resources> =
        Futures.immediateFuture(
            ResourceBuilders.Resources.Builder()
                .setVersion(RESOURCES_VERSION)
                .build()
        )

    private fun buildTileLayout(state: WearCompanionState): LayoutElementBuilders.LayoutElement {
        val statusColor = when {
            state.status == "IDLE" -> 0xFF94A3B8.toInt()
            state.isPaused -> 0xFFFBBF24.toInt()
            else -> 0xFF00D4AA.toInt()
        }
        val speedVal = if (state.speedUnit == "mph") state.speedKmh * 0.621371 else state.speedKmh
        val speedText = String.format(Locale.US, "%.1f %s", speedVal, state.speedUnit)

        val col = LayoutElementBuilders.Column.Builder()
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .addContent(
                LayoutElementBuilders.Text.Builder()
                    .setText("${state.status} • $speedText")
                    .setFontStyle(
                        LayoutElementBuilders.FontStyle.Builder()
                            .setColor(argb(statusColor))
                            .setSize(sp(13f))
                            .setWeight(LayoutElementBuilders.FONT_WEIGHT_BOLD)
                            .build()
                    )
                    .build()
            )
            .addContent(LayoutElementBuilders.Spacer.Builder().setHeight(dp(6f)).build())
            .addContent(
                LayoutElementBuilders.Row.Builder()
                    .addContent(actionPill(if (state.isPaused) "Resume" else "Pause", CLICK_PAUSE, 0xFF1E293B.toInt()))
                    .addContent(LayoutElementBuilders.Spacer.Builder().setWidth(dp(4f)).build())
                    .addContent(actionPill("Speed", CLICK_SPEED, 0xFF0F3D3E.toInt()))
                    .addContent(LayoutElementBuilders.Spacer.Builder().setWidth(dp(4f)).build())
                    .addContent(actionPill("KILL", CLICK_KILL, 0xFFDC2626.toInt()))
                    .build()
            )

        val favPairs = state.favorites.take(4).chunked(2)
        favPairs.forEach { pair ->
            col.addContent(LayoutElementBuilders.Spacer.Builder().setHeight(dp(4f)).build())
            val row = LayoutElementBuilders.Row.Builder()
            pair.forEachIndexed { idx, fav ->
                if (idx > 0) row.addContent(LayoutElementBuilders.Spacer.Builder().setWidth(dp(4f)).build())
                row.addContent(actionPill(fav.name.take(8), "$CLICK_FAV_PREFIX${fav.id}", 0xFF162230.toInt()))
            }
            col.addContent(row.build())
        }

        return LayoutElementBuilders.Box.Builder()
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .addContent(col.build())
            .build()
    }

    private fun actionPill(label: String, clickId: String, bgColor: Int): LayoutElementBuilders.LayoutElement =
        LayoutElementBuilders.Box.Builder()
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder()
                    .setBackground(
                        ModifiersBuilders.Background.Builder()
                            .setColor(argb(bgColor))
                            .setCorner(ModifiersBuilders.Corner.Builder().setRadius(dp(12f)).build())
                            .build()
                    )
                    .setPadding(
                        ModifiersBuilders.Padding.Builder()
                            .setStart(dp(8f)).setEnd(dp(8f)).setTop(dp(5f)).setBottom(dp(5f))
                            .build()
                    )
                    .setClickable(
                        ModifiersBuilders.Clickable.Builder()
                            .setId(clickId)
                            .setOnClick(ActionBuilders.LoadAction.Builder().build())
                            .build()
                    )
                    .build()
            )
            .addContent(
                LayoutElementBuilders.Text.Builder()
                    .setText(label)
                    .setFontStyle(
                        LayoutElementBuilders.FontStyle.Builder()
                            .setColor(argb(0xFFFFFFFF.toInt()))
                            .setSize(sp(11f))
                            .build()
                    )
                    .build()
            )
            .build()

    companion object {
        private const val RESOURCES_VERSION = "1"
        private const val CLICK_KILL = "cmd_kill"
        private const val CLICK_PAUSE = "cmd_pause"
        private const val CLICK_SPEED = "cmd_speed"
        private const val CLICK_FAV_PREFIX = "cmd_fav_"
    }
}
