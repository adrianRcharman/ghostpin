package com.ghostpin.app.data.remote

import com.ghostpin.app.domain.math.MapsLinkParser
import com.ghostpin.app.domain.math.ParsedMapLocation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * SSRF-hardened resolver for shortened Google Maps / geo share links.
 * - Extracts the matched short maps host URL directly (no regex mismatch)
 * - Enforces HTTPS-only requests
 * - Disables automatic redirects and manually follows <= 5 hops
 * - Validates every hop's host against an explicit Maps domain allowlist
 * - Rejects loopback, private, link-local, multicast, and CGNAT IP addresses
 * - Bounds response body reading to 16 KB
 */
class MapsRedirectResolver(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .build(),
    private val hostResolver: (String) -> Array<InetAddress> = { InetAddress.getAllByName(it) }
) {
    suspend fun resolveAndParse(rawInput: String): ParsedMapLocation? {
        // Fast path: already contains coordinates
        MapsLinkParser.parse(rawInput)?.let { return it }

        val initialUrl = MapsLinkParser.extractShortenedMapsUrl(rawInput) ?: return null
        return withContext(Dispatchers.IO) {
            runCatching {
                var currentUrl = initialUrl
                repeat(MAX_REDIRECTS + 1) {
                    if (!isAllowedMapsUrl(currentUrl)) return@runCatching null

                    val req = Request.Builder()
                        .url(currentUrl)
                        .header("User-Agent", "Mozilla/5.0 (Android) GhostPin/1.0")
                        .get()
                        .build()

                    client.newCall(req).execute().use { resp ->
                        if (resp.code in 300..399) {
                            val locationHeader = resp.header("Location")?.trim() ?: return@runCatching null
                            val resolved = runCatching {
                                URI(currentUrl).resolve(locationHeader).toString()
                            }.getOrNull() ?: return@runCatching null

                            MapsLinkParser.parse(resolved)?.let { return@runCatching it }
                            currentUrl = resolved
                            return@use
                        }

                        MapsLinkParser.parse(resp.request.url.toString())?.let { return@runCatching it }
                        val snippet = readBoundedSnippet(resp, MAX_SNIPPET_BYTES)
                        return@runCatching MapsLinkParser.parse(snippet)
                    }
                }
                null
            }.getOrNull()
        }
    }

    internal fun isAllowedMapsUrl(rawUrl: String): Boolean {
        val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        val host = uri.host?.lowercase(Locale.US)?.trimEnd('.') ?: return false
        if (host !in ALLOWED_HOSTS) return false
        if (uri.port != -1 && uri.port != 443) return false

        val addrs = runCatching { hostResolver(host) }.getOrNull() ?: return false
        if (addrs.isEmpty()) return false
        return addrs.none { isDisallowedIp(it) }
    }

    private fun readBoundedSnippet(resp: okhttp3.Response, maxBytes: Int): String {
        val source = resp.body?.source() ?: return ""
        val out = ByteArrayOutputStream(minOf(maxBytes, 4096))
        val buf = ByteArray(2048)
        var total = 0
        while (total < maxBytes) {
            val read = source.inputStream().read(buf, 0, minOf(buf.size, maxBytes - total))
            if (read <= 0) break
            out.write(buf, 0, read)
            total += read
        }
        return out.toString(Charsets.UTF_8.name())
    }

    companion object {
        const val MAX_REDIRECTS = 5
        const val MAX_SNIPPET_BYTES = 16_384

        val ALLOWED_HOSTS = setOf(
            "maps.app.goo.gl",
            "goo.gl",
            "g.co",
            "maps.google.com",
            "www.google.com",
            "google.com",
            "maps.apple.com",
            "openstreetmap.org",
            "www.openstreetmap.org"
        )

        fun isDisallowedIp(addr: InetAddress): Boolean {
            if (addr.isLoopbackAddress ||
                addr.isAnyLocalAddress ||
                addr.isLinkLocalAddress ||
                addr.isSiteLocalAddress ||
                addr.isMulticastAddress
            ) {
                return true
            }
            val bytes = addr.address
            if (addr is Inet4Address && bytes.size == 4) {
                val b0 = bytes[0].toInt() and 0xFF
                val b1 = bytes[1].toInt() and 0xFF
                // Carrier-grade NAT 100.64.0.0/10
                if (b0 == 100 && b1 in 64..127) return true
                // 0.0.0.0/8
                if (b0 == 0) return true
            }
            if (addr is Inet6Address && bytes.size == 16) {
                val b0 = bytes[0].toInt() and 0xFF
                // Unique local fc00::/7
                if ((b0 and 0xFE) == 0xFC) return true
            }
            return false
        }
    }
}
