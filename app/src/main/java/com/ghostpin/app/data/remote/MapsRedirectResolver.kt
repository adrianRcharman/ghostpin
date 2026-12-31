package com.ghostpin.app.data.remote

import com.ghostpin.app.domain.math.MapsLinkParser
import com.ghostpin.app.domain.math.ParsedMapLocation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Resolves shortened Google Maps / geo share links (e.g., https://maps.app.goo.gl/...)
 * by following HTTP redirects and running MapsLinkParser on the resolved URL.
 */
class MapsRedirectResolver(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()
) {
    suspend fun resolveAndParse(rawInput: String): ParsedMapLocation? {
        // Fast path: already contains coordinates
        MapsLinkParser.parse(rawInput)?.let { return it }

        if (!MapsLinkParser.isShortenedMapsUrl(rawInput)) return null
        val url = MapsLinkParser.extractFirstUrl(rawInput) ?: return null

        return withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", "Mozilla/5.0 (Android) GhostPin/1.0")
                    .get()
                    .build()
                client.newCall(req).execute().use { resp ->
                    val finalUrl = resp.request.url.toString()
                    MapsLinkParser.parse(finalUrl)?.let { return@use it }
                    val snippet = resp.body?.string()?.take(16_384).orEmpty()
                    MapsLinkParser.parse(snippet)
                }
            }.getOrNull()
        }
    }
}
