package com.ghostpin.app.data.remote

import com.ghostpin.app.domain.model.MapLayerType
import org.maplibre.android.maps.Style

/** 100% free, zero-API-key MapLibre style configurations. */
object MapStyles {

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

    fun styleBuilderFor(layer: MapLayerType): Style.Builder = when (layer) {
        MapLayerType.STANDARD -> Style.Builder().fromJson(OSM_STANDARD_JSON)
        MapLayerType.DARK -> Style.Builder().fromUri("https://tiles.openfreemap.org/styles/dark")
        MapLayerType.SATELLITE -> Style.Builder().fromJson(ESRI_SATELLITE_JSON)
        MapLayerType.TERRAIN -> Style.Builder().fromJson(OPEN_TOPO_JSON)
    }

    fun offlineFallbackJsonFor(layer: MapLayerType): String = when (layer) {
        MapLayerType.STANDARD -> OSM_STANDARD_JSON
        MapLayerType.DARK -> CARTO_DARK_JSON
        MapLayerType.SATELLITE -> ESRI_SATELLITE_JSON
        MapLayerType.TERRAIN -> OPEN_TOPO_JSON
    }
}
