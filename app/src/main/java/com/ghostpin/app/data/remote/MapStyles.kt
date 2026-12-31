package com.ghostpin.app.data.remote

import com.ghostpin.app.domain.model.MapLayerType
import com.ghostpin.app.domain.ports.MapStyleSourceProvider
import org.maplibre.android.maps.Style
import java.io.File

/**
 * 100% free, zero-API-key MapLibre style configurations.
 * Also supports user-configured custom style URLs and local .json / .mbtiles files.
 */
object MapStyles : MapStyleSourceProvider {

    const val OPENFREEMAP_DARK_URI = "https://tiles.openfreemap.org/styles/dark"

    private val OSM_STANDARD_JSON = """
        {
          "version": 8,
          "name": "OSM Standard",
          "sources": {
            "osm": {
              "type": "raster",
              "tiles": ["https://tile.openstreetmap.org/{z}/{x}/{y}.png"],
              "tileSize": 256,
              "attribution": "© OpenStreetMap contributors"
            }
          },
          "layers": [
            { "id": "osm-layer", "type": "raster", "source": "osm", "minzoom": 0, "maxzoom": 19 }
          ]
        }
    """.trimIndent()

    private val CARTO_DARK_JSON = """
        {
          "version": 8,
          "name": "Dark Matter",
          "sources": {
            "dark": {
              "type": "raster",
              "tiles": [
                "https://a.basemaps.cartocdn.com/dark_all/{z}/{x}/{y}.png",
                "https://b.basemaps.cartocdn.com/dark_all/{z}/{x}/{y}.png",
                "https://c.basemaps.cartocdn.com/dark_all/{z}/{x}/{y}.png"
              ],
              "tileSize": 256,
              "attribution": "© OpenStreetMap © CARTO"
            }
          },
          "layers": [
            { "id": "dark-layer", "type": "raster", "source": "dark", "minzoom": 0, "maxzoom": 19 }
          ]
        }
    """.trimIndent()

    private val ESRI_SATELLITE_JSON = """
        {
          "version": 8,
          "name": "Esri Satellite",
          "sources": {
            "sat": {
              "type": "raster",
              "tiles": ["https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}"],
              "tileSize": 256,
              "attribution": "Source: Esri, Maxar, Earthstar Geographics"
            }
          },
          "layers": [
            { "id": "sat-layer", "type": "raster", "source": "sat", "minzoom": 0, "maxzoom": 19 }
          ]
        }
    """.trimIndent()

    private val OPEN_TOPO_JSON = """
        {
          "version": 8,
          "name": "OpenTopoMap Terrain",
          "sources": {
            "topo": {
              "type": "raster",
              "tiles": [
                "https://a.tile.opentopomap.org/{z}/{x}/{y}.png",
                "https://b.tile.opentopomap.org/{z}/{x}/{y}.png",
                "https://c.tile.opentopomap.org/{z}/{x}/{y}.png"
              ],
              "tileSize": 256,
              "attribution": "© OpenStreetMap, SRTM | © OpenTopoMap (CC-BY-SA)"
            }
          },
          "layers": [
            { "id": "topo-layer", "type": "raster", "source": "topo", "minzoom": 0, "maxzoom": 17 }
          ]
        }
    """.trimIndent()

    fun styleBuilderFor(layer: MapLayerType, customStyleUri: String = ""): Style.Builder {
        val custom = customStyleUri.trim()
        if (custom.isNotEmpty()) {
            return when {
                custom.endsWith(".mbtiles", ignoreCase = true) -> {
                    val fileUri = if (custom.startsWith("mbtiles://")) custom else "mbtiles://${custom.removePrefix("file://")}"
                    val json = """
                        {
                          "version": 8,
                          "name": "Offline MBTiles",
                          "sources": {
                            "local": { "type": "raster", "url": "$fileUri", "tileSize": 256 }
                          },
                          "layers": [
                            { "id": "local-layer", "type": "raster", "source": "local", "minzoom": 0, "maxzoom": 19 }
                          ]
                        }
                    """.trimIndent()
                    Style.Builder().fromJson(json)
                }
                custom.startsWith("http://") || custom.startsWith("https://") ||
                    custom.startsWith("file://") || custom.startsWith("asset://") -> {
                    Style.Builder().fromUri(custom)
                }
                File(custom).exists() -> Style.Builder().fromUri("file://$custom")
                else -> defaultBuilderFor(layer)
            }
        }
        return defaultBuilderFor(layer)
    }

    private fun defaultBuilderFor(layer: MapLayerType): Style.Builder = when (layer) {
        MapLayerType.STANDARD -> Style.Builder().fromJson(OSM_STANDARD_JSON)
        MapLayerType.DARK -> Style.Builder().fromUri(OPENFREEMAP_DARK_URI)
        MapLayerType.SATELLITE -> Style.Builder().fromJson(ESRI_SATELLITE_JSON)
        MapLayerType.TERRAIN -> Style.Builder().fromJson(OPEN_TOPO_JSON)
    }

    override fun styleJsonOrUriFor(layer: MapLayerType, customStyleUri: String): String {
        val custom = customStyleUri.trim()
        if (custom.isNotEmpty()) return custom
        return when (layer) {
            MapLayerType.DARK -> OPENFREEMAP_DARK_URI
            else -> offlineFallbackJsonFor(layer)
        }
    }

    override fun offlineFallbackJsonFor(layer: MapLayerType): String = when (layer) {
        MapLayerType.STANDARD -> OSM_STANDARD_JSON
        MapLayerType.DARK -> CARTO_DARK_JSON
        MapLayerType.SATELLITE -> ESRI_SATELLITE_JSON
        MapLayerType.TERRAIN -> OPEN_TOPO_JSON
    }
}
