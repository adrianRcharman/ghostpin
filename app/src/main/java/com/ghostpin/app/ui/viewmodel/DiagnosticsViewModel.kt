package com.ghostpin.app.ui.viewmodel

import android.content.Context
import android.os.Build
import androidx.lifecycle.ViewModel
import com.ghostpin.app.BuildConfig
import com.ghostpin.app.domain.model.ProviderDiagnosticsSnapshot
import com.ghostpin.app.domain.model.ReadinessState
import com.ghostpin.app.engine.MockLocationChecker
import com.ghostpin.app.service.SpoofingStateHolder
import kotlinx.coroutines.flow.StateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class DiagnosticsViewModel : ViewModel() {

    val diagnostics: StateFlow<ProviderDiagnosticsSnapshot> = SpoofingStateHolder.providerDiagnostics
    val telemetry = SpoofingStateHolder.telemetry

    /** Builds a redacted bug-report bundle scrubbing API keys, tokens, and exact coordinates. */
    fun buildRedactedReport(context: Context): String {
        val diag = diagnostics.value
        val t = telemetry.value
        val readiness: ReadinessState = MockLocationChecker.checkReadiness(context)
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.US).format(Date())

        return buildString {
            appendLine("GhostPin Diagnostics Report (Redacted)")
            appendLine("Generated: $ts")
            appendLine("App Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})")
            appendLine()
            appendLine("== System Readiness ==")
            appendLine("Mock Location Selected: ${readiness.hasMockLocationSelected}")
            appendLine("Fine Location: ${readiness.hasLocationPermission}")
            appendLine("Background Location: ${readiness.hasBackgroundLocationPermission}")
            appendLine("Notifications: ${readiness.hasNotificationPermission}")
            appendLine("Overlay: ${readiness.hasOverlayPermission}")
            appendLine("Battery Exemption: ${readiness.hasBatteryExemption}")
            appendLine("Exact Alarms: ${readiness.canScheduleExactAlarms}")
            appendLine()
            appendLine("== Session State ==")
            appendLine("Status: ${t.status}")
            appendLine("Mock Active Flag: ${t.isMockFlagActive}")
            appendLine("Polling Rate: ${t.pollingRateMs} ms")
            appendLine("Tick Count: ${t.tickCount}")
            appendLine("Dropped Ticks: ${diag.droppedTicks}")
            appendLine("Last Tick Latency: ${diag.lastTickLatencyMs} ms")
            appendLine("Coordinates: [REDACTED]")
            appendLine("API Keys / Tokens: [REDACTED]")
            if (!t.lastError.isNullOrBlank()) {
                appendLine("Last Error: ${redactSensitive(t.lastError)}")
            }
            appendLine()
            appendLine("== Provider Health ==")
            if (diag.providers.isEmpty()) {
                appendLine("No providers started yet.")
            } else {
                diag.providers.forEach { p ->
                    appendLine("- ${p.name}: active=${p.active}, ok=${p.successCount}, fail=${p.failureCount}, latency=${p.lastLatencyMs}ms${if (p.lastError != null) ", err=${redactSensitive(p.lastError)}" else ""}")
                }
            }
        }
    }

    private fun redactSensitive(raw: String): String =
        raw.replace(Regex("""(?i)(api[_-]?key|token|secret|passphrase|password|authorization|bearer)\s*[:=]\s*[^\s,;]+"""), "$1=[REDACTED]")
            .replace(Regex("""-?\d{1,3}\.\d{3,}"""), "[COORD]")
}
