package com.ghostpin.app.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI

/** Tests user-configured custom HTTP(S) endpoints and reports round-trip latency. */
class EndpointTester(private val client: OkHttpClient) {

    fun isValidEndpointUrl(rawUrl: String): Boolean {
        if (rawUrl.isBlank()) return true
        return runCatching {
            val uri = URI(rawUrl.trim())
            val scheme = uri.scheme?.lowercase()
            (scheme == "https" || scheme == "http") && !uri.host.isNullOrBlank()
        }.getOrDefault(false)
    }

    suspend fun testConnection(rawUrl: String): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = rawUrl.trim()
            require(trimmed.isNotEmpty() && isValidEndpointUrl(trimmed)) {
                "Enter a valid http:// or https:// URL"
            }
            val startMs = System.currentTimeMillis()
            val req = Request.Builder()
                .url(trimmed)
                .header("User-Agent", "GhostPin-Android/1.0")
                .head()
                .build()
            val code = runCatching {
                client.newCall(req).execute().use { it.code }
            }.getOrElse {
                // Fallback to GET if server rejects HEAD
                val getReq = Request.Builder().url(trimmed).header("User-Agent", "GhostPin-Android/1.0").get().build()
                client.newCall(getReq).execute().use { it.code }
            }
            val latencyMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            if (code in 200..499) latencyMs else error("HTTP $code")
        }
    }
}
