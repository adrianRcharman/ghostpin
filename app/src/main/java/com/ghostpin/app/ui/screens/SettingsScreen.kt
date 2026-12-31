package com.ghostpin.app.ui.screens

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ghostpin.app.R
import com.ghostpin.app.data.backup.BackupCrypto
import com.ghostpin.app.data.backup.BackupExportOptions
import com.ghostpin.app.data.backup.BackupImportOptions
import com.ghostpin.app.domain.model.JoystickMode
import com.ghostpin.app.domain.model.SpeedUnit
import com.ghostpin.app.domain.model.ThemeMode
import com.ghostpin.app.engine.MockLocationChecker
import com.ghostpin.app.service.BatteryOptimizationHelper
import com.ghostpin.app.service.SpoofingStateHolder
import com.ghostpin.app.ui.viewmodel.SettingsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.androidx.compose.koinViewModel
import java.io.File
import java.util.Locale

@Composable
fun SettingsScreen(
    onOpenDiagnostics: () -> Unit = {},
    viewModel: SettingsViewModel = koinViewModel()
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val settings by viewModel.settings.collectAsState()
    val profiles by viewModel.profiles.collectAsState()
    val vpnState by SpoofingStateHolder.vpnMismatch.collectAsState()

    // Fix #20: Refresh readiness state on ON_RESUME
    var readiness by remember { mutableStateOf(MockLocationChecker.checkReadiness(context)) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                readiness = MockLocationChecker.checkReadiness(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        viewModel.toast.collect { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        }
    }

    // Local slider state (commit on onValueChangeFinished to avoid DataStore spam #20)
    var pollingSlider by remember(settings.pollingRateMs) { mutableFloatStateOf(settings.pollingRateMs.toFloat()) }
    var jitterSlider by remember(settings.jitterMaxMeters) { mutableFloatStateOf(settings.jitterMaxMeters.toFloat()) }
    var manualAltSlider by remember(settings.manualAltitudeMeters) { mutableFloatStateOf(settings.manualAltitudeMeters.toFloat()) }
    var altVarSlider by remember(settings.altitudeVarianceMeters) { mutableFloatStateOf(settings.altitudeVarianceMeters.toFloat()) }
    var accMinSlider by remember(settings.accuracyMinMeters) { mutableFloatStateOf(settings.accuracyMinMeters) }
    var accMaxSlider by remember(settings.accuracyMaxMeters) { mutableFloatStateOf(settings.accuracyMaxMeters) }
    var pauseSecSlider by remember(settings.intersectionPauseSeconds) { mutableFloatStateOf(settings.intersectionPauseSeconds.toFloat()) }
    var joySizeSlider by remember(settings.joystickSizeDp) { mutableFloatStateOf(settings.joystickSizeDp.toFloat()) }
    var joyActiveOp by remember(settings.joystickActiveOpacity) { mutableFloatStateOf(settings.joystickActiveOpacity) }
    var joyIdleOp by remember(settings.joystickIdleOpacity) { mutableFloatStateOf(settings.joystickIdleOpacity) }
    var jumpThresholdSlider by remember(settings.largeJumpThresholdMeters) { mutableFloatStateOf(settings.largeJumpThresholdMeters.toFloat().coerceIn(500f, 50000f)) }

    // Custom endpoints text fields (#51)
    var osrmUrlText by remember(settings.customOsrmUrl) { mutableStateOf(settings.customOsrmUrl) }
    var geoUrlText by remember(settings.customGeocoderUrl) { mutableStateOf(settings.customGeocoderUrl) }
    var elevUrlText by remember(settings.customElevationUrl) { mutableStateOf(settings.customElevationUrl) }
    var mapStyleText by remember(settings.customMapStyleUri) { mutableStateOf(settings.customMapStyleUri) }

    // Dialog states
    var showSaveProfileDialog by remember { mutableStateOf(false) }
    var showExportDialog by remember { mutableStateOf(false) }
    var pendingExportOptions by remember { mutableStateOf(BackupExportOptions()) }
    var pendingImportRaw by remember { mutableStateOf<String?>(null) }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val payload = viewModel.exportBackup(pendingExportOptions)
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(payload) }
                }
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
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
                }
            }
            loaded.onSuccess { raw -> pendingImportRaw = raw }
                .onFailure { Toast.makeText(context, "Read failed: ${it.message}", Toast.LENGTH_LONG).show() }
        }
    }

    val importStyleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val savedPath = withContext(Dispatchers.IO) {
                runCatching {
                    val lower = uri.lastPathSegment.orEmpty().lowercase(Locale.US)
                    val ext = when {
                        lower.endsWith(".pmtiles") -> "pmtiles"
                        lower.endsWith(".mbtiles") -> "mbtiles"
                        else -> "json"
                    }
                    val dir = File(context.filesDir, "styles").apply { mkdirs() }
                    val out = File(dir, "custom_style.$ext")
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        out.outputStream().use { output -> input.copyTo(output) }
                    }
                    out.absolutePath
                }
            }
            savedPath.onSuccess { path ->
                mapStyleText = path
                viewModel.updateSettings { it.copy(customMapStyleUri = path) }
                Toast.makeText(context, "Loaded local map source", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(context, "Import failed: ${it.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)

        // 1. System Readiness & Stability (#33)
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.settings_readiness_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

                ReadinessRow("Mock Location App Selected", readiness.hasMockLocationSelected) {
                    runCatching { context.startActivity(MockLocationChecker.developerOptionsIntent()) }
                }
                ReadinessRow("Fine Location Permission", readiness.hasLocationPermission) {
                    runCatching { context.startActivity(MockLocationChecker.appDetailsSettingsIntent(context)) }
                }
                ReadinessRow("Background Location (Android 14/15)", readiness.hasBackgroundLocationPermission) {
                    runCatching { context.startActivity(MockLocationChecker.appDetailsSettingsIntent(context)) }
                }
                ReadinessRow("Notifications Permission", readiness.hasNotificationPermission) {
                    runCatching { context.startActivity(MockLocationChecker.appDetailsSettingsIntent(context)) }
                }
                ReadinessRow("Exact Alarms Permission", readiness.canScheduleExactAlarms) {
                    runCatching { context.startActivity(MockLocationChecker.exactAlarmSettingsIntent(context)) }
                }
                ReadinessRow("Floating Overlay Permission", readiness.hasOverlayPermission) {
                    runCatching { context.startActivity(MockLocationChecker.overlaySettingsIntent(context)) }
                }
                ReadinessRow("Doze / Battery Exemption", readiness.hasBatteryExemption) {
                    runCatching { context.startActivity(BatteryOptimizationHelper.requestIgnoreBatteryOptimizationsIntent(context)) }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { runCatching { context.startActivity(BatteryOptimizationHelper.requestIgnoreBatteryOptimizationsIntent(context)) } },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.BatteryChargingFull, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.settings_anti_doze), fontSize = 11.sp)
                    }
                    OutlinedButton(onClick = onOpenDiagnostics, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.HealthAndSafety, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.settings_diagnostics), fontSize = 11.sp)
                    }
                }

                SettingSwitchRow("Auto-Resume After Reboot", "Restore last active spoofed pin on boot", settings.autoResumeOnBoot) { v ->
                    viewModel.updateSettings { it.copy(autoResumeOnBoot = v) }
                }
                SettingSwitchRow("Hold Partial WakeLock", "Prevents CPU sleep while spoofing", settings.wakeLockEnabled) { v ->
                    viewModel.updateSettings { it.copy(wakeLockEnabled = v) }
                }
            }
        }

        // 2. Realism, Physics & Polling (#33)
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.settings_realism_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

                Text("Update Rate (Polling): ${pollingSlider.toLong()} ms", style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(100L, 250L, 500L, 1000L, 2000L).forEach { ms ->
                        FilterChip(
                            selected = settings.pollingRateMs == ms,
                            onClick = {
                                pollingSlider = ms.toFloat()
                                viewModel.updateSettings { it.copy(pollingRateMs = ms) }
                            },
                            label = { Text("${ms}ms", fontSize = 10.sp) }
                        )
                    }
                }
                Slider(
                    value = pollingSlider,
                    onValueChange = { pollingSlider = it },
                    onValueChangeFinished = { viewModel.updateSettings { it.copy(pollingRateMs = pollingSlider.toLong()) } },
                    valueRange = 100f..5000f
                )

                SettingSwitchRow(
                    "Realistic GPS Jitter / Micro-Drift",
                    "Natural ${String.format(Locale.US, "%.1f", jitterSlider)}m drift",
                    settings.jitterEnabled
                ) { v -> viewModel.updateSettings { it.copy(jitterEnabled = v) } }
                if (settings.jitterEnabled) {
                    Slider(
                        value = jitterSlider,
                        onValueChange = { jitterSlider = it },
                        onValueChangeFinished = { viewModel.updateSettings { it.copy(jitterMaxMeters = jitterSlider.toDouble()) } },
                        valueRange = 0.5f..15.0f
                    )
                }

                SettingSwitchRow("Auto Terrain Altitude + Noise", "Fetches real elevation via Open-Meteo", settings.autoAltitudeEnabled) { v ->
                    viewModel.updateSettings { it.copy(autoAltitudeEnabled = v) }
                }
                Text("Manual Altitude: ${manualAltSlider.toInt()} m", style = MaterialTheme.typography.bodySmall)
                Slider(
                    value = manualAltSlider,
                    onValueChange = { manualAltSlider = it },
                    onValueChangeFinished = { viewModel.updateSettings { it.copy(manualAltitudeMeters = manualAltSlider.toDouble()) } },
                    valueRange = -100f..4000f
                )
                Text("Altitude Noise Variance: ±${String.format(Locale.US, "%.1f", altVarSlider)} m", style = MaterialTheme.typography.bodySmall)
                Slider(
                    value = altVarSlider,
                    onValueChange = { altVarSlider = it },
                    onValueChangeFinished = { viewModel.updateSettings { it.copy(altitudeVarianceMeters = altVarSlider.toDouble()) } },
                    valueRange = 0f..10f
                )

                SettingSwitchRow(
                    "Fluctuating Accuracy Radius",
                    "Varies ${accMinSlider.toInt()}m–${accMaxSlider.toInt()}m",
                    settings.accuracyFluctuationEnabled
                ) { v -> viewModel.updateSettings { it.copy(accuracyFluctuationEnabled = v) } }
                Text("Accuracy Min: ${accMinSlider.toInt()} m / Max: ${accMaxSlider.toInt()} m", style = MaterialTheme.typography.bodySmall)
                Slider(
                    value = accMinSlider,
                    onValueChange = { accMinSlider = it },
                    onValueChangeFinished = { viewModel.updateSettings { it.copy(accuracyMinMeters = accMinSlider) } },
                    valueRange = 1f..30f
                )
                Slider(
                    value = accMaxSlider,
                    onValueChange = { accMaxSlider = it },
                    onValueChangeFinished = { viewModel.updateSettings { it.copy(accuracyMaxMeters = accMaxSlider.coerceAtLeast(accMinSlider + 0.5f)) } },
                    valueRange = 2f..60f
                )

                SettingSwitchRow("Turn Slowdowns on Routes", "Slows naturally around sharp corners", settings.turnSlowdownsEnabled) { v ->
                    viewModel.updateSettings { it.copy(turnSlowdownsEnabled = v) }
                }
                SettingSwitchRow("Intersection Stop Pauses", "Pause at sharp >70° intersections", settings.stopPausesEnabled) { v ->
                    viewModel.updateSettings { it.copy(stopPausesEnabled = v) }
                }
                Text("Intersection Pause Duration: ${String.format(Locale.US, "%.1f", pauseSecSlider)} s", style = MaterialTheme.typography.bodySmall)
                Slider(
                    value = pauseSecSlider,
                    onValueChange = { pauseSecSlider = it },
                    onValueChangeFinished = { viewModel.updateSettings { it.copy(intersectionPauseSeconds = pauseSecSlider.toDouble()) } },
                    valueRange = 0.5f..10.0f
                )
            }
        }

        // 3. Joystick Overlay (#33)
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.settings_joystick_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    JoystickMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.joystickMode == mode,
                            onClick = { viewModel.updateSettings { it.copy(joystickMode = mode) } },
                            label = { Text(mode.label) }
                        )
                    }
                }
                SettingSwitchRow("Compass Heading Mode", "Align joystick Up with phone compass", settings.compassModeEnabled) { v ->
                    viewModel.updateSettings { it.copy(compassModeEnabled = v) }
                }
                Text("Size: ${joySizeSlider.toInt()} dp")
                Slider(
                    value = joySizeSlider,
                    onValueChange = { joySizeSlider = it },
                    onValueChangeFinished = { viewModel.updateSettings { it.copy(joystickSizeDp = joySizeSlider.toInt()) } },
                    valueRange = 100f..260f
                )
                Text("Active Opacity: ${(joyActiveOp * 100).toInt()}%")
                Slider(
                    value = joyActiveOp,
                    onValueChange = { joyActiveOp = it },
                    onValueChangeFinished = { viewModel.updateSettings { it.copy(joystickActiveOpacity = joyActiveOp) } },
                    valueRange = 0.3f..1.0f
                )
                Text("Idle Fade Opacity: ${(joyIdleOp * 100).toInt()}%")
                Slider(
                    value = joyIdleOp,
                    onValueChange = { joyIdleOp = it },
                    onValueChangeFinished = { viewModel.updateSettings { it.copy(joystickIdleOpacity = joyIdleOp) } },
                    valueRange = 0.15f..0.9f
                )
                SettingSwitchRow(stringResource(R.string.settings_joystick_haptics_title), stringResource(R.string.settings_joystick_haptics_desc), settings.joystickHapticsEnabled) { v ->
                    viewModel.updateSettings { it.copy(joystickHapticsEnabled = v) }
                }
                SettingSwitchRow(stringResource(R.string.settings_hud_place_title), stringResource(R.string.settings_hud_place_desc), settings.hudShowPlaceName) { v ->
                    viewModel.updateSettings { it.copy(hudShowPlaceName = v) }
                }
                SettingSwitchRow(stringResource(R.string.settings_hud_stats_title), stringResource(R.string.settings_hud_stats_desc), settings.hudShowSessionStats) { v ->
                    viewModel.updateSettings { it.copy(hudShowSessionStats = v) }
                }
            }
        }

        // 4. Custom Use-Case Profiles (#54)
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.settings_profiles_title, profiles.size), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    OutlinedButton(onClick = { showSaveProfileDialog = true }) {
                        Icon(Icons.Default.Add, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.settings_save_current), fontSize = 11.sp)
                    }
                }
                profiles.forEach { p ->
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(p.name, fontWeight = FontWeight.Medium)
                            Text("${p.subtitle} • ${p.pollingRateMs}ms", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = { viewModel.applyProfile(p) }) { Text("Apply") }
                        if (!p.isBuiltIn) {
                            IconButton(onClick = { viewModel.deleteProfile(p) }) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete profile", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }

        // 5. Safety, Cooldown & Stealth (#56)
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.settings_safety_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                SettingSwitchRow("Discreet / Stealth Notification", "Disguises as 'System Sync Service' (no action buttons)", settings.discreetNotification) { v ->
                    viewModel.updateSettings { it.copy(discreetNotification = v) }
                }
                SettingSwitchRow("Smart Teleport Cooldown Timer", "Persists active cooldown across restarts", settings.cooldownEnabled) { v ->
                    viewModel.updateSettings { it.copy(cooldownEnabled = v) }
                }
                SettingSwitchRow("Confirm Large Jumps / Active Cooldown", "Prevents accidental long-press teleports", settings.confirmLargeJumps) { v ->
                    viewModel.updateSettings { it.copy(confirmLargeJumps = v) }
                }
                Text("Large Jump Threshold: ${(jumpThresholdSlider / 1000f).toInt()} km", style = MaterialTheme.typography.bodySmall)
                Slider(
                    value = jumpThresholdSlider,
                    onValueChange = { jumpThresholdSlider = it },
                    onValueChangeFinished = { viewModel.updateSettings { it.copy(largeJumpThresholdMeters = jumpThresholdSlider.toDouble()) } },
                    valueRange = 500f..50000f
                )
                SettingSwitchRow("VPN / IP-Location Mismatch Warning", "Warns when public IP country ≠ spoofed pin", settings.vpnMismatchCheckEnabled) { v ->
                    viewModel.updateSettings { it.copy(vpnMismatchCheckEnabled = v) }
                }
                OutlinedButton(onClick = viewModel::checkIpMismatch) {
                    Text(
                        if (vpnState.checked && vpnState.error == null) "Check IP (${vpnState.ipCountryCode} vs ${vpnState.spoofCountryCode})"
                        else "Check IP vs Spoof Pin Now"
                    )
                }
            }
        }

        // 6. Advanced Self-Hosted Endpoints & Local Map Sources (#51)
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.settings_endpoints_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                EndpointRow("OSRM Routing URL", osrmUrlText, { osrmUrlText = it }) {
                    viewModel.updateSettings { it.copy(customOsrmUrl = osrmUrlText) }
                    viewModel.testEndpoint("OSRM", osrmUrlText)
                }
                EndpointRow("Geocoder URL (Nominatim / Photon)", geoUrlText, { geoUrlText = it }) {
                    viewModel.updateSettings { it.copy(customGeocoderUrl = geoUrlText) }
                    viewModel.testEndpoint("Geocoder", geoUrlText)
                }
                SettingSwitchRow("Use Photon GeoJSON Protocol", "Enable when pointing Geocoder URL at Photon", settings.usePhotonGeocoder) { v ->
                    viewModel.updateSettings { it.copy(usePhotonGeocoder = v) }
                }
                EndpointRow("Elevation API URL", elevUrlText, { elevUrlText = it }) {
                    viewModel.updateSettings { it.copy(customElevationUrl = elevUrlText) }
                    viewModel.testEndpoint("Elevation", elevUrlText)
                }
                EndpointRow("Custom MapLibre Style / MBTiles / PMTiles", mapStyleText, { mapStyleText = it }) {
                    viewModel.updateSettings { it.copy(customMapStyleUri = mapStyleText) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { importStyleLauncher.launch(arrayOf("*/*")) }) {
                        Text("Import .json / .mbtiles / .pmtiles")
                    }
                    if (mapStyleText.isNotBlank()) {
                        TextButton(onClick = {
                            mapStyleText = ""
                            viewModel.updateSettings { it.copy(customMapStyleUri = "") }
                        }) { Text("Reset") }
                    }
                }
            }
        }

        // 7. Appearance, Language, Units & Encrypted Backup (#58, #62)
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.settings_appearance_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.themeMode == mode,
                            onClick = { viewModel.updateSettings { it.copy(themeMode = mode) } },
                            label = { Text(mode.label, fontSize = 11.sp) }
                        )
                    }
                }
                SettingSwitchRow(stringResource(R.string.settings_dynamic_color_title), stringResource(R.string.settings_dynamic_color_desc), settings.dynamicColor) { v ->
                    viewModel.updateSettings { it.copy(dynamicColor = v) }
                }
                Text(stringResource(R.string.settings_language), style = MaterialTheme.typography.labelMedium)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("" to "System", "en" to "English", "es" to "Español", "de" to "Deutsch", "fr" to "Français", "ja" to "日本語").forEach { (tag, label) ->
                        FilterChip(
                            selected = settings.appLanguageTag == tag,
                            onClick = {
                                viewModel.updateSettings { it.copy(appLanguageTag = tag) }
                                AppCompatDelegate.setApplicationLocales(
                                    if (tag.isEmpty()) LocaleListCompat.getEmptyLocaleList()
                                    else LocaleListCompat.forLanguageTags(tag)
                                )
                            },
                            label = { Text(label, fontSize = 11.sp) }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SpeedUnit.entries.forEach { unit ->
                        FilterChip(
                            selected = settings.speedUnit == unit,
                            onClick = { viewModel.updateSettings { it.copy(speedUnit = unit) } },
                            label = { Text(unit.suffix.uppercase(Locale.US)) }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(onClick = { showExportDialog = true }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.Download, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.settings_export_backup))
                    }
                    OutlinedButton(onClick = { importBackupLauncher.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.Upload, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.settings_restore_backup))
                    }
                }
            }
        }
    }

    if (showSaveProfileDialog) {
        var name by remember { mutableStateOf("") }
        var sub by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showSaveProfileDialog = false },
            title = { Text("Save Current Settings as Profile") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Profile Name") }, singleLine = true)
                    OutlinedTextField(value = sub, onValueChange = { sub = it }, label = { Text("Description") }, singleLine = true)
                }
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.saveCurrentAsProfile(name, sub)
                    showSaveProfileDialog = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showSaveProfileDialog = false }) { Text("Cancel") } }
        )
    }

    if (showExportDialog) {
        var favs by remember { mutableStateOf(true) }
        var routes by remember { mutableStateOf(true) }
        var schedules by remember { mutableStateOf(true) }
        var profs by remember { mutableStateOf(true) }
        var hist by remember { mutableStateOf(true) }
        var sets by remember { mutableStateOf(true) }
        var excludeSecrets by remember { mutableStateOf(true) }
        var passphrase by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showExportDialog = false },
            title = { Text("Export Backup") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    CheckRow("Favorites & Folders", favs) { favs = it }
                    CheckRow("Saved Routes", routes) { routes = it }
                    CheckRow("Schedules", schedules) { schedules = it }
                    CheckRow("Custom Profiles", profs) { profs = it }
                    CheckRow("History", hist) { hist = it }
                    CheckRow("Settings", sets) { sets = it }
                    CheckRow("Exclude API Keys / Tokens", excludeSecrets) { excludeSecrets = it }
                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = { passphrase = it },
                        label = { Text("AES-256 Passphrase (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    pendingExportOptions = BackupExportOptions(favs, routes, schedules, profs, hist, sets, excludeSecrets, passphrase)
                    showExportDialog = false
                    val ext = if (passphrase.isNotBlank()) "gpbackup" else "json"
                    exportBackupLauncher.launch("ghostpin-backup.$ext")
                }) { Text("Export") }
            },
            dismissButton = { TextButton(onClick = { showExportDialog = false }) { Text("Cancel") } }
        )
    }

    pendingImportRaw?.let { raw ->
        val encrypted = remember(raw) { BackupCrypto.isEncrypted(raw) }
        var replace by remember { mutableStateOf(false) }
        var favs by remember { mutableStateOf(true) }
        var routes by remember { mutableStateOf(true) }
        var schedules by remember { mutableStateOf(true) }
        var profs by remember { mutableStateOf(true) }
        var hist by remember { mutableStateOf(true) }
        var sets by remember { mutableStateOf(true) }
        var passphrase by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { pendingImportRaw = null },
            title = { Text(if (encrypted) "Restore Encrypted Backup" else "Restore Backup") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = !replace, onClick = { replace = false }, label = { Text("Merge") })
                        FilterChip(selected = replace, onClick = { replace = true }, label = { Text("Replace Existing") })
                    }
                    CheckRow("Favorites & Folders", favs) { favs = it }
                    CheckRow("Saved Routes", routes) { routes = it }
                    CheckRow("Schedules", schedules) { schedules = it }
                    CheckRow("Custom Profiles", profs) { profs = it }
                    CheckRow("History", hist) { hist = it }
                    CheckRow("Settings", sets) { sets = it }
                    if (encrypted) {
                        OutlinedTextField(
                            value = passphrase,
                            onValueChange = { passphrase = it },
                            label = { Text("Decryption Passphrase") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val opts = BackupImportOptions(replace, favs, routes, schedules, profs, hist, sets, passphrase)
                    pendingImportRaw = null
                    scope.launch {
                        viewModel.importBackup(raw, opts)
                            .onSuccess { Toast.makeText(context, "Backup restored!", Toast.LENGTH_SHORT).show() }
                            .onFailure { Toast.makeText(context, "Restore failed: ${it.message}", Toast.LENGTH_LONG).show() }
                    }
                }) { Text("Restore") }
            },
            dismissButton = { TextButton(onClick = { pendingImportRaw = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun EndpointRow(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    onSaveAndTest: () -> Unit
) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = { Text(label, fontSize = 11.sp) },
            singleLine = true,
            modifier = Modifier.weight(1f)
        )
        OutlinedButton(onClick = onSaveAndTest) { Text("Test", fontSize = 11.sp) }
    }
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text(label, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ReadinessRow(label: String, ok: Boolean, onFix: (() -> Unit)? = null) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
            Icon(
                imageVector = if (ok) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                contentDescription = if (ok) "Enabled" else "Needs setup",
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
private fun SettingSwitchRow(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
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
