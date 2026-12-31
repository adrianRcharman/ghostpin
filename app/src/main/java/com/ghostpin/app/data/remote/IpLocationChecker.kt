package com.ghostpin.app.data.remote

import com.ghostpin.app.domain.model.VpnMismatchState
import com.ghostpin.app.domain.ports.GeocodingProvider
import com.ghostpin.app.domain.ports.IpGeoProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Checks public IP country via ipwho.is (fallback ipapi.co) with a 60s TTL cache
 * and compares it against the reverse-geocoded country of the active spoofed GPS pin.
 */
class IpLocationChecker(
    private val geocodingProvider: GeocodingProvider,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .build(),
    private val cacheTtlMs: Long = 60_000L
) : IpGeoProvider {

    override val providerName: String = "ipwho.is / ipapi.co"

    private data class IpInfo(
        val ip: String,
        val countryCode: String,
        val countryName: String,
        val city: String,
        val fetchedAtMs: Long
    )

    @Volatile
    private var cachedIp: IpInfo? = null

    override suspend fun checkMismatch(spoofLat: Double, spoofLng: Double): VpnMismatchState =
        withContext(Dispatchers.IO) {
            val ipInfo = getCachedOrFetchIpInfo()
                ?: return@withContext VpnMismatchState(
                    checked = true,
                    error = "Could not resolve public IP location"
                )

            val place = geocodingProvider.reverseGeocode(spoofLat, spoofLng).getOrNull()
            val spoofCode = place?.countryCode?.uppercase(Locale.US).orEmpty()
            val spoofCountry = place?.countryName.orEmpty()
            val isMismatch = spoofCode.isNotEmpty() &&
                ipInfo.countryCode.isNotEmpty() &&
                !spoofCode.equals(ipInfo.countryCode, ignoreCase = true)

            VpnMismatchState(
                checked = true,
                ipAddress = ipInfo.ip,
                ipCountryCode = ipInfo.countryCode,
                ipCountryName = ipInfo.countryName,
                ipCity = ipInfo.city,
                spoofCountryCode = spoofCode,
                spoofCountryName = spoofCountry,
                isMismatch = isMismatch
            )
        }

    private fun getCachedOrFetchIpInfo(): IpInfo? {
        val cached = cachedIp
        if (cached != null && (System.currentTimeMillis() - cached.fetchedAtMs) < cacheTtlMs) {
            return cached
        }
        return fetchIpInfo()?.also { cachedIp = it }
    }

    private fun fetchIpInfo(): IpInfo? {
        val now = System.currentTimeMillis()
        // Primary: ipwho.is
        runCatching {
            val req = Request.Builder()
                .url("https://ipwho.is/")
                .header("User-Agent", "GhostPin-Android/1.0")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val obj = JSONObject(resp.body?.string().orEmpty())
                if (!obj.optBoolean("success", true)) return@runCatching null
                val code = obj.optString("country_code").uppercase(Locale.US)
                if (code.isBlank()) return@runCatching null
                return IpInfo(
                    ip = obj.optString("ip"),
                    countryCode = code,
                    countryName = obj.optString("country"),
                    city = obj.optString("city"),
                    fetchedAtMs = now
                )
            }
        }

        // Fallback: ipapi.co
        return runCatching {
            val req = Request.Builder()
                .url("https://ipapi.co/json/")
                .header("User-Agent", "GhostPin-Android/1.0")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val obj = JSONObject(resp.body?.string().orEmpty())
                if (obj.optBoolean("error", false)) return@use null
                val code = obj.optString("country_code").uppercase(Locale.US)
                if (code.isBlank()) return@use null
                IpInfo(
                    ip = obj.optString("ip"),
                    countryCode = code,
                    countryName = obj.optString("country_name"),
                    city = obj.optString("city"),
                    fetchedAtMs = now
                )
            }
        }.getOrNull()
    }
}
