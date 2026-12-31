package com.ghostpin.app.data.remote

import com.ghostpin.app.domain.model.VpnMismatchState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Checks public IP country via ipwho.is (fallback ipapi.co) and compares it against
 * the reverse-geocoded country of the active spoofed GPS pin.
 */
class IpLocationChecker(
    private val nominatimClient: NominatimClient,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()
) {
    private data class IpInfo(
        val ip: String,
        val countryCode: String,
        val countryName: String,
        val city: String
    )

    suspend fun checkMismatch(spoofLat: Double, spoofLng: Double): VpnMismatchState =
        withContext(Dispatchers.IO) {
            val ipInfo = fetchIpInfo()
                ?: return@withContext VpnMismatchState(
                    checked = true,
                    error = "Could not resolve public IP location"
                )

            val place = nominatimClient.reverseGeocode(spoofLat, spoofLng).getOrNull()
            val spoofCode = place?.countryCode?.uppercase().orEmpty()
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

    private fun fetchIpInfo(): IpInfo? {
        // Primary: ipwho.is (no API key, generous rate limit)
        runCatching {
            val req = Request.Builder()
                .url("https://ipwho.is/")
                .header("User-Agent", "GhostPin-Android/1.0")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val obj = JSONObject(resp.body?.string().orEmpty())
                if (!obj.optBoolean("success", true)) return@runCatching null
                return IpInfo(
                    ip = obj.optString("ip"),
                    countryCode = obj.optString("country_code").uppercase(),
                    countryName = obj.optString("country"),
                    city = obj.optString("city")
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
                IpInfo(
                    ip = obj.optString("ip"),
                    countryCode = obj.optString("country_code").uppercase(),
                    countryName = obj.optString("country_name"),
                    city = obj.optString("city")
                )
            }
        }.getOrNull()
    }
}
