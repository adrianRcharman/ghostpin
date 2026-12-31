package com.ghostpin.app.ui.screens

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ghostpin.app.GhostPinApp
import com.ghostpin.app.data.prefs.AppSettings
import com.ghostpin.app.domain.model.JoystickMode
import com.ghostpin.app.domain.model.SpeedUnit
import com.ghostpin.app.domain.model.ThemeMode
import com.ghostpin.app.engine.MockLocationChecker
import com.ghostpin.app.service.BatteryOptimizationHelper
import com.ghostpin.app.service.SpoofingStateHolder
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    app: GhostPinApp,
    settings: AppSettings
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val readiness = MockLocationChecker.checkReadiness(context)
    val vpnState by SpoofingStateHolder.vpnMismatch.collectAsState()

    val exportBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val json = app.backupManager.exportToJson()
                context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(json) }
            }.onSuccess {
                Toast.makeText(context, "Backup exported!", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(context, "Export failed: ${it.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
                app.backupManager.importFromJson(raw, replaceExisting = false).getOrThrow()
            }.onSuccess {
                Toast.makeText(context, "Restored favorites, routes & settings!", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(context, "Restore failed: ${it.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Settings & Readiness", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)

        // 1. System Readiness & Anti-Rubberbanding
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("System Readiness & Stability", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

                ReadinessRow("Mock Location App Selected", readiness.hasMockLocationSelected) {
                    runCatching { context.startActivity(MockLocationChecker.developerOptionsIntent()) }
                }
                ReadinessRow("Fine Location Permission", readiness.hasLocationPermission)
                ReadinessRow("Floating Overlay Permission", readiness.hasOverlayPermission) {
                    runCatching { context.startActivity(MockLocationChecker.overlaySettingsIntent(context)) }
                }
                ReadinessRow("Doze / Battery Exemption", readiness.hasBatteryExemption) {
                    runCatching { context.startActivity(BatteryOptimizationHelper.requestIgnoreBatteryOptimizationsIntent(context)) }
                }

                OutlinedButton(
                    onClick = {
                        runCatching { context.startActivity(BatteryOptimizationHelper.requestIgnoreBatteryOptimizationsIntent(context)) }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.BatteryChargingFull, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("1-Tap Disable Battery Killing (Doze)")
                }

                SettingSwitchRow(
                    title = "Auto-Resume After Reboot",
                    subtitle = "Restore last active spoofed pin on boot",
                    checked = settings.autoResumeOnBoot
                ) { v -> scope.launch { app.settingsRepository.update { it.copy(autoResumeOnBoot = v) } } }

                SettingSwitchRow(
                    title = "Hold Partial WakeLock",
                    subtitle = "Prevents CPU sleep while spoofing",
                    checked = settings.wakeLockEnabled
                ) { v -> scope.launch { app.settingsRepository.update { it.copy(wakeLockEnabled = v) } } }
            }
        }

        // 2. Realism & Signal Physics
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Realism, Physics & Polling", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

                Text("Update Rate (Polling): ${settings.pollingRateMs} ms", style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(250L, 500L, 1000L, 2000L).forEach { ms ->
                        FilterChip(
                            selected = settings.pollingRateMs == ms,
                            onClick = { scope.launch { app.settingsRepository.update { it.copy(pollingRateMs = ms) } } },
                            label = { Text("${ms}ms", fontSize = 11.sp) }
                        )
                    }
                }
                Slider(
                    value = settings.pollingRateMs.toFloat(),
                    onValueChange = { ms -> scope.launch { app.settingsRepository.update { it.copy(pollingRateMs = ms.toLong()) } } },
                    valueRange = 200f..2500f
                )

                SettingSwitchRow(
                    title = "Realistic GPS Jitter / Micro-Drift",
                    subtitle = "Natural ${String.format(java.util.Locale.US, "%.1f", settings.jitterMaxMeters)}m drift so pin never looks frozen",
                    checked = settings.jitterEnabled
                ) { v -> scope.launch { app.settingsRepository.update { it.copy(jitterEnabled = v) } } }
                if (settings.jitterEnabled) {
                    Slider(
                        value = settings.jitterMaxMeters.toFloat(),
                        onValueChange = { m -> scope.launch { app.settingsRepository.update { it.copy(jitterMaxMeters = m.toDouble()) } } },
                        valueRange = 0.5f..5.0f
                    )
                }

                SettingSwitchRow(
                    title = "Auto Terrain Altitude + Noise",
                    subtitle = "Fetches real ground elevation via Open-Meteo",
                    checked = settings.autoAltitudeEnabled
                ) { v -> scope.launch { app.settingsRepository.update { it.copy(autoAltitudeEnabled = v) } } }

                SettingSwitchRow(
                    title = "Fluctuating Accuracy Radius",
                    subtitle = "Varies ${settings.accuracyMinMeters.toInt()}m–${settings.accuracyMaxMeters.toInt()}m like real satellites",
                    checked = settings.accuracyFluctuationEnabled
                ) { v -> scope.launch { app.settingsRepository.update { it.copy(accuracyFluctuationEnabled = v) } } }

                SettingSwitchRow(
                    title = "Turn Slowdowns on Routes",
                    subtitle = "Slows naturally around sharp corners",
                    checked = settings.turnSlowdownsEnabled
                ) { v -> scope.launch { app.settingsRepository.update { it.copy(turnSlowdownsEnabled = v) } } }

                SettingSwitchRow(
                    title = "Intersection Stop Pauses",
                    subtitle = "Briefly pauses at sharp >70° intersections",
                    checked = settings.stopPausesEnabled
                ) { v -> scope.launch { app.settingsRepository.update { it.copy(stopPausesEnabled = v) } } }
            }
        }

        // 3. Joystick Overlay
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Floating Joystick Overlay", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    JoystickMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.joystickMode == mode,
                            onClick = { scope.launch { app.settingsRepository.update { it.copy(joystickMode = mode) } } },
                            label = { Text(mode.label) }
                        )
                    }
                }
                SettingSwitchRow(
                    title = "Compass Heading Mode",
                    subtitle = "Align joystick Up with phone compass",
                    checked = settings.compassModeEnabled
                ) { v -> scope.launch { app.settingsRepository.update { it.copy(compassModeEnabled = v) } } }

                Text("Size: ${settings.joystickSizeDp} dp")
                Slider(
                    value = settings.joystickSizeDp.toFloat(),
                    onValueChange = { sz -> scope.launch { app.settingsRepository.update { it.copy(joystickSizeDp = sz.toInt()) } } },
                    valueRange = 110f..220f
                )
                Text("Idle Fade Opacity: ${(settings.joystickIdleOpacity * 100).toInt()}%")
                Slider(
                    value = settings.joystickIdleOpacity,
                    onValueChange = { op -> scope.launch { app.settingsRepository.update { it.copy(joystickIdleOpacity = op) } } },
                    valueRange = 0.2f..0.9f
                )
            }
        }

        // 4. Safety, Cooldown & Stealth
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Safety, Cooldown & Stealth", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

                SettingSwitchRow(
                    title = "Discreet / Stealth Notification",
                    subtitle = "Disguises notification as 'System Sync Service'",
                    checked = settings.discreetNotification
                ) { v -> scope.launch { app.settingsRepository.update { it.copy(discreetNotification = v) } } }

                SettingSwitchRow(
                    title = "Smart Teleport Cooldown Timer",
                    subtitle = "Tracks jump distance & safe wait time",
                    checked = settings.cooldownEnabled
                ) { v -> scope.launch { app.settingsRepository.update { it.copy(cooldownEnabled = v) } } }

                SettingSwitchRow(
                    title = "VPN / IP-Location Mismatch Warning",
                    subtitle = "Warns when public IP country ≠ spoofed pin",
                    checked = settings.vpnMismatchCheckEnabled
                ) { v -> scope.launch { app.settingsRepository.update { it.copy(vpnMismatchCheckEnabled = v) } } }

                OutlinedButton(onClick = {
                    scope.launch {
                        val res = app.ipLocationChecker.checkMismatch(settings.lastLat, settings.lastLng)
                        SpoofingStateHolder.updateVpnMismatch(res)
                        val msg = if (res.error != null) res.error
                        else if (res.isMismatch) "Mismatch! IP=${res.ipCountryCode}, Pin=${res.spoofCountryCode}"
                        else "Match OK: IP=${res.ipCountryCode}"
                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                    }
                }) {
                    Text(
                        if (vpnState.checked && vpnState.error == null) {
                            "Check IP vs Pin (${vpnState.ipCountryCode} vs ${vpnState.spoofCountryCode})"
                        } else "Check IP vs Spoof Pin Now"
                    )
                }
            }
        }

        // 5. Theme & Units & Backup
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Appearance, Units & Backup", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.themeMode == mode,
                            onClick = { scope.launch { app.settingsRepository.update { it.copy(themeMode = mode) } } },
                            label = { Text(mode.label, fontSize = 11.sp) }
                        )
                    }
                }

                SettingSwitchRow(
                    title = "Material You Dynamic Color",
                    subtitle = "Use Android 12+ wallpaper accent colors",
                    checked = settings.dynamicColor
                ) { v -> scope.launch { app.settingsRepository.update { it.copy(dynamicColor = v) } } }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SpeedUnit.entries.forEach { unit ->
                        FilterChip(
                            selected = settings.speedUnit == unit,
                            onClick = { scope.launch { app.settingsRepository.update { it.copy(speedUnit = unit) } } },
                            label = { Text(unit.suffix.uppercase()) }
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = { exportBackupLauncher.launch("ghostpin-backup.json") },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Export JSON")
                    }
                    OutlinedButton(
                        onClick = { importBackupLauncher.launch(arrayOf("application/json", "*/*")) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Upload, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Restore JSON")
                    }
                }
            }
        }
    }
}

@Composable
private fun ReadinessRow(
    label: String,
    ok: Boolean,
    onFix: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
            Icon(
                imageVector = if (ok) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                contentDescription = null,
                tint = if (ok) Color(0xFF00D4AA) else Color(0xFFFBBF24)
            )
            Spacer(Modifier.width(8.dp))
            Text(label, style = MaterialTheme.typography.bodyMedium)
        }
        if (!ok && onFix != null) {
            OutlinedButton(onClick = onFix) { Text("Enable", fontSize = 11.sp) }
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
