package com.ghostpin.app.domain.gpx

import com.ghostpin.app.domain.model.RoutePoint
import java.io.StringReader
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.xml.sax.InputSource

data class ParsedGpxRoute(
    val name: String,
    val points: List<RoutePoint>
)

/**
 * Pure Kotlin GPX 1.1 importer & exporter supporting <trkpt>, <rtept>, and <wpt>.
 * Works on both Android runtime and JVM unit tests.
 */
object GpxCodec {

    fun parse(xml: String): Result<ParsedGpxRoute> = runCatching {
        val trimmed = xml.trim()
        if (trimmed.isEmpty()) throw IllegalArgumentException("GPX content is empty")

        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            // Security: prevent XXE
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
        val doc = factory.newDocumentBuilder().parse(InputSource(StringReader(trimmed)))
        val root = doc.documentElement

        var routeName = "Imported GPX Route"
        val nameNodes = root.getElementsByTagName("name")
        if (nameNodes.length > 0) {
            val candidate = nameNodes.item(0).textContent?.trim().orEmpty()
            if (candidate.isNotEmpty()) routeName = candidate
        }

        val points = extractPoints(root, "trkpt")
            .ifEmpty { extractPoints(root, "rtept") }
            .ifEmpty { extractPoints(root, "wpt") }

        if (points.isEmpty()) {
            throw IllegalArgumentException("No <trkpt>, <rtept>, or <wpt> coordinates found in GPX")
        }

        ParsedGpxRoute(name = routeName, points = points)
    }

    private fun extractPoints(root: Element, tagName: String): List<RoutePoint> {
        val nodes = root.getElementsByTagName(tagName)
        val result = ArrayList<RoutePoint>(nodes.length)
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as? Element ?: continue
            val lat = el.getAttribute("lat").toDoubleOrNull() ?: continue
            val lon = el.getAttribute("lon").toDoubleOrNull() ?: continue
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0) continue

            val eleText = el.getElementsByTagName("ele").item(0)?.textContent?.trim()
            val alt = eleText?.toDoubleOrNull() ?: 0.0
            val ptName = el.getElementsByTagName("name").item(0)?.textContent?.trim().orEmpty()
            result.add(RoutePoint(lat = lat, lng = lon, alt = alt, name = ptName))
        }
        return result
    }

    fun export(name: String, points: List<RoutePoint>): String {
        val safeName = escapeXml(name.ifBlank { "GhostPin Route" })
        val sb = StringBuilder()
        sb.appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        sb.appendLine("""<gpx version="1.1" creator="GhostPin-Android" xmlns="http://www.topografix.com/GPX/1/1">""")
        sb.appendLine("  <metadata><name>$safeName</name></metadata>")
        sb.appendLine("  <trk>")
        sb.appendLine("    <name>$safeName</name>")
        sb.appendLine("    <trkseg>")
        for (p in points) {
            val latStr = String.format(Locale.US, "%.7f", p.lat)
            val lonStr = String.format(Locale.US, "%.7f", p.lng)
            val eleStr = String.format(Locale.US, "%.2f", p.alt)
            if (p.name.isNotBlank()) {
                sb.appendLine("""      <trkpt lat="$latStr" lon="$lonStr"><ele>$eleStr</ele><name>${escapeXml(p.name)}</name></trkpt>""")
            } else {
                sb.appendLine("""      <trkpt lat="$latStr" lon="$lonStr"><ele>$eleStr</ele></trkpt>""")
            }
        }
        sb.appendLine("    </trkseg>")
        sb.appendLine("  </trk>")
        sb.appendLine("</gpx>")
        return sb.toString()
    }

    private fun escapeXml(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")
}
