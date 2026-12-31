package com.ghostpin.app.domain.gpx

import com.ghostpin.app.domain.model.RoutePoint
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.EntityResolver
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import java.io.StringReader
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

data class ParsedGpxRoute(
    val name: String,
    val points: List<RoutePoint>
)

/**
 * Pure Kotlin GPX 1.1 importer & exporter supporting <trkpt>, <rtept>, and <wpt>.
 * Hardened against XXE / entity expansion attacks (including Android Harmony/Expat),
 * enforces a 10 MB size cap, scopes route name extraction, and preserves ISO-8601 <time>
 * and GhostPin <pause> metadata.
 */
object GpxCodec {

    const val MAX_XML_BYTES = 10 * 1024 * 1024 // 10 MB

    fun newHardenedDocumentBuilderFactory(): DocumentBuilderFactory =
        DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            isExpandEntityReferences = false
            isXIncludeAware = false
            isValidating = false
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        }

    fun parse(xml: String): Result<ParsedGpxRoute> = runCatching {
        val trimmed = xml.trim()
        if (trimmed.isEmpty()) throw IllegalArgumentException("GPX content is empty")
        if (trimmed.toByteArray(Charsets.UTF_8).size > MAX_XML_BYTES) {
            throw IllegalArgumentException("GPX file exceeds 10 MB limit")
        }
        // Extra guard for Android Harmony/Expat which may ignore disallow-doctype-decl
        if (Regex("""<!DOCTYPE\b|<!ENTITY\b""", RegexOption.IGNORE_CASE).containsMatchIn(trimmed)) {
            throw SAXException("DOCTYPE/ENTITY declarations are forbidden in GPX input")
        }

        val builder = newHardenedDocumentBuilderFactory().newDocumentBuilder().apply {
            setEntityResolver(EntityResolver { _, _ ->
                throw SAXException("External XML entities are disabled")
            })
        }
        val doc = builder.parse(InputSource(StringReader(trimmed)))
        val root = doc.documentElement

        val routeName = extractScopedRouteName(root)
            .ifBlank { "Imported GPX Route" }

        val points = extractPoints(root, "trkpt")
            .ifEmpty { extractPoints(root, "rtept") }
            .ifEmpty { extractPoints(root, "wpt") }

        if (points.isEmpty()) {
            throw IllegalArgumentException("No <trkpt>, <rtept>, or <wpt> coordinates found in GPX")
        }

        ParsedGpxRoute(name = routeName, points = points)
    }

    private fun extractScopedRouteName(root: Element): String {
        directChildElement(root, "metadata")?.let { meta ->
            directChildText(meta, "name")?.takeIf { it.isNotBlank() }?.let { return it }
        }
        directChildElement(root, "trk")?.let { trk ->
            directChildText(trk, "name")?.takeIf { it.isNotBlank() }?.let { return it }
        }
        directChildElement(root, "rte")?.let { rte ->
            directChildText(rte, "name")?.takeIf { it.isNotBlank() }?.let { return it }
        }
        directChildText(root, "name")?.takeIf { it.isNotBlank() }?.let { return it }
        return ""
    }

    private fun extractPoints(root: Element, tagName: String): List<RoutePoint> {
        val nodes = root.getElementsByTagName(tagName)
        val result = ArrayList<RoutePoint>(nodes.length)
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as? Element ?: continue
            val lat = el.getAttribute("lat").toDoubleOrNull() ?: continue
            val lon = el.getAttribute("lon").toDoubleOrNull() ?: continue
            if (!lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) continue

            val alt = directChildText(el, "ele")?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: 0.0
            val ptName = directChildText(el, "name").orEmpty()
            val timeMs = directChildText(el, "time")?.let { parseIsoTime(it) }
            val pauseSec = extractPauseSeconds(el)
            result.add(
                RoutePoint(
                    lat = lat,
                    lng = lon,
                    alt = alt,
                    pauseSeconds = pauseSec,
                    name = ptName,
                    timestampEpochMs = timeMs
                )
            )
        }
        return result
    }

    private fun extractPauseSeconds(el: Element): Double {
        val ext = directChildElement(el, "extensions") ?: return 0.0
        val children = ext.childNodes
        for (i in 0 until children.length) {
            val n = children.item(i)
            if (n.nodeType == Node.ELEMENT_NODE) {
                val name = n.nodeName.substringAfter(':')
                if (name.equals("pause", ignoreCase = true) || name.equals("pauseSeconds", ignoreCase = true)) {
                    return n.textContent?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
                }
            }
        }
        return 0.0
    }

    private fun directChildElement(parent: Element, tagName: String): Element? {
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node.nodeType == Node.ELEMENT_NODE && node.nodeName.substringAfter(':') == tagName) {
                return node as Element
            }
        }
        return null
    }

    private fun directChildText(parent: Element, tagName: String): String? =
        directChildElement(parent, tagName)?.textContent?.trim()

    fun parseIsoTime(raw: String): Long? = runCatching {
        Instant.parse(raw.trim()).toEpochMilli()
    }.getOrElse {
        runCatching { OffsetDateTime.parse(raw.trim(), DateTimeFormatter.ISO_OFFSET_DATE_TIME).toInstant().toEpochMilli() }.getOrNull()
    }

    fun export(name: String, points: List<RoutePoint>): String {
        val safeName = escapeXml(name.ifBlank { "GhostPin Route" })
        val sb = StringBuilder()
        sb.appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        sb.appendLine("""<gpx version="1.1" creator="GhostPin-Android" xmlns="http://www.topografix.com/GPX/1/1" xmlns:ghostpin="https://github.com/adrianRcharman/ghostpin">""")
        sb.appendLine("  <metadata><name>$safeName</name></metadata>")
        sb.appendLine("  <trk>")
        sb.appendLine("    <name>$safeName</name>")
        sb.appendLine("    <trkseg>")
        for (p in points) {
            val latStr = String.format(Locale.US, "%.7f", p.lat)
            val lonStr = String.format(Locale.US, "%.7f", p.lng)
            val eleStr = String.format(Locale.US, "%.2f", p.alt)
            sb.append("""      <trkpt lat="$latStr" lon="$lonStr"><ele>$eleStr</ele>""")
            if (p.timestampEpochMs != null) {
                sb.append("<time>${Instant.ofEpochMilli(p.timestampEpochMs)}</time>")
            }
            if (p.name.isNotBlank()) {
                sb.append("<name>${escapeXml(p.name)}</name>")
            }
            if (p.pauseSeconds > 0.0) {
                sb.append("<extensions><ghostpin:pause>${String.format(Locale.US, "%.2f", p.pauseSeconds)}</ghostpin:pause></extensions>")
            }
            sb.appendLine("</trkpt>")
        }
        sb.appendLine("    </trkseg>")
        sb.appendLine("  </trk>")
        sb.appendLine("</gpx>")
        return sb.toString()
    }

    fun escapeXml(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")
}
