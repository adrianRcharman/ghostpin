package com.ghostpin.app.engine

import android.content.Context
import com.ghostpin.app.data.remote.MapStyles
import com.ghostpin.app.domain.model.MapLayerType
import com.ghostpin.app.domain.model.OfflineDownloadProgress
import com.ghostpin.app.domain.model.OfflineRegionInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.offline.OfflineRegion
import org.maplibre.android.offline.OfflineRegionError
import org.maplibre.android.offline.OfflineRegionStatus
import org.maplibre.android.offline.OfflineTilePyramidRegionDefinition
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Manages MapLibre offline tile region caching so users can spoof maps without mobile data.
 * Materializes raster style JSONs to `filesDir/styles/<layer>.json` because MapLibre native
 * OfflineTilePyramidRegionDefinition requires a style URI (`https://` / `file://` / `asset://`),
 * not inline JSON.
 */
class OfflineMapManager(context: Context) {

    private val appContext = context.applicationContext
    private val offlineManager = OfflineManager.getInstance(appContext)

    private val _regions = MutableStateFlow<List<OfflineRegionInfo>>(emptyList())
    val regions: StateFlow<List<OfflineRegionInfo>> = _regions.asStateFlow()

    private val _progress = MutableStateFlow(OfflineDownloadProgress())
    val progress: StateFlow<OfflineDownloadProgress> = _progress.asStateFlow()

    private val regionHandles = ConcurrentHashMap<Long, OfflineRegion>()

    fun refreshRegions() {
        offlineManager.listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
            override fun onList(offlineRegions: Array<OfflineRegion>?) {
                regionHandles.clear()
                if (offlineRegions.isNullOrEmpty()) {
                    _regions.value = emptyList()
                    return
                }
                val collected = Collections.synchronizedList(mutableListOf<OfflineRegionInfo>())
                val pending = AtomicInteger(offlineRegions.size)
                offlineRegions.forEach { region ->
                    regionHandles[region.id] = region
                    val name = decodeRegionName(region.metadata)
                    val def = region.definition as? OfflineTilePyramidRegionDefinition
                    region.getStatus(object : OfflineRegion.OfflineRegionStatusCallback {
                        override fun onStatus(status: OfflineRegionStatus?) {
                            collected.add(
                                OfflineRegionInfo(
                                    id = region.id,
                                    name = name,
                                    completedResources = status?.completedResourceCount ?: 0L,
                                    completedBytes = status?.completedResourceSize ?: 0L,
                                    minZoom = def?.minZoom ?: 10.0,
                                    maxZoom = def?.maxZoom ?: 15.0
                                )
                            )
                            if (pending.decrementAndGet() <= 0) {
                                _regions.value = synchronized(collected) {
                                    collected.sortedByDescending { it.id }
                                }
                            }
                        }

                        override fun onError(error: String?) {
                            if (pending.decrementAndGet() <= 0) {
                                _regions.value = synchronized(collected) {
                                    collected.sortedByDescending { it.id }
                                }
                            }
                        }
                    })
                }
            }

            override fun onError(error: String) {
                _progress.value = _progress.value.copy(error = error)
            }
        })
    }

    fun downloadRegion(
        name: String,
        bounds: LatLngBounds,
        minZoom: Double,
        maxZoom: Double,
        pixelRatio: Float,
        layerType: MapLayerType
    ) {
        val styleUri = when (layerType) {
            MapLayerType.DARK -> MapStyles.OPENFREEMAP_DARK_URI
            else -> materializeStyleUri(layerType)
        }
        val safeMin = minZoom.coerceIn(1.0, 18.0)
        val safeMax = maxZoom.coerceIn(safeMin, 18.0)
        val definition = OfflineTilePyramidRegionDefinition(
            styleUri,
            bounds,
            safeMin,
            safeMax,
            pixelRatio
        )
        val metadataJson = JSONObject().put("FIELD_REGION_NAME", name).toString()
        val metadata = metadataJson.toByteArray(StandardCharsets.UTF_8)

        _progress.value = OfflineDownloadProgress(
            isDownloading = true,
            regionName = name,
            progressPercent = 0
        )

        offlineManager.createOfflineRegion(
            definition,
            metadata,
            object : OfflineManager.CreateOfflineRegionCallback {
                override fun onCreate(offlineRegion: OfflineRegion) {
                    offlineRegion.setDownloadState(OfflineRegion.STATE_ACTIVE)
                    offlineRegion.setObserver(object : OfflineRegion.OfflineRegionObserver {
                        override fun onStatusChanged(status: OfflineRegionStatus) {
                            val req = status.requiredResourceCount
                            val pct = if (req > 0) {
                                ((status.completedResourceCount.toDouble() / req.toDouble()) * 100.0)
                                    .toInt().coerceIn(0, 100)
                            } else 0

                            if (status.isComplete) {
                                offlineRegion.setDownloadState(OfflineRegion.STATE_INACTIVE)
                                offlineRegion.setObserver(null)
                                _progress.value = OfflineDownloadProgress(
                                    isDownloading = false,
                                    regionName = name,
                                    progressPercent = 100,
                                    completedResources = status.completedResourceCount,
                                    requiredResources = req
                                )
                                refreshRegions()
                            } else {
                                _progress.value = OfflineDownloadProgress(
                                    isDownloading = true,
                                    regionName = name,
                                    progressPercent = pct,
                                    completedResources = status.completedResourceCount,
                                    requiredResources = req
                                )
                            }
                        }

                        override fun onError(error: OfflineRegionError) {
                            offlineRegion.setDownloadState(OfflineRegion.STATE_INACTIVE)
                            offlineRegion.setObserver(null)
                            _progress.value = _progress.value.copy(
                                isDownloading = false,
                                error = error.message
                            )
                        }

                        override fun mapboxTileCountLimitExceeded(limit: Long) {
                            offlineRegion.setDownloadState(OfflineRegion.STATE_INACTIVE)
                            offlineRegion.setObserver(null)
                            _progress.value = _progress.value.copy(
                                isDownloading = false,
                                error = "Tile limit exceeded ($limit tiles). Zoom in further and try again."
                            )
                        }
                    })
                }

                override fun onError(error: String) {
                    _progress.value = OfflineDownloadProgress(
                        isDownloading = false,
                        regionName = name,
                        error = error
                    )
                }
            }
        )
    }

    fun deleteRegion(regionId: Long) {
        val region = regionHandles[regionId] ?: return
        region.delete(object : OfflineRegion.OfflineRegionDeleteCallback {
            override fun onDelete() {
                refreshRegions()
            }

            override fun onError(error: String) {
                _progress.value = _progress.value.copy(error = error)
            }
        })
    }

    /** Writes raster style JSON to internal storage and returns a valid `file://` URI. */
    private fun materializeStyleUri(layerType: MapLayerType): String {
        val dir = File(appContext.filesDir, "styles").apply { mkdirs() }
        val file = File(dir, "${layerType.name.lowercase()}.json")
        file.writeText(MapStyles.offlineFallbackJsonFor(layerType), StandardCharsets.UTF_8)
        return file.toURI().toString()
    }

    private fun decodeRegionName(metadata: ByteArray?): String {
        if (metadata == null || metadata.isEmpty()) return "Cached Region"
        return runCatching {
            val str = String(metadata, StandardCharsets.UTF_8)
            JSONObject(str).optString("FIELD_REGION_NAME", "Cached Region")
        }.getOrDefault("Cached Region")
    }
}
