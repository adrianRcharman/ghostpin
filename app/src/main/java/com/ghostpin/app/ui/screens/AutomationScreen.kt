package com.ghostpin.app.ui.screens

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ghostpin.app.R
import com.ghostpin.app.automation.LocalApiForegroundService
import com.ghostpin.app.data.db.ScheduleEntity
import com.ghostpin.app.service.SpoofingStateHolder
import com.ghostpin.app.ui.viewmodel.AutomationViewModel
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.json.JSONObject
import org.koin.androidx.compose.koinViewModel
import java.util.Locale

@Composable
fun AutomationScreen(
    viewModel: AutomationViewModel = koinViewModel()
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    val settings by viewModel.settings.collectAsState()
    val schedules by viewModel.schedules.collectAsState()
    val routes by viewModel.routes.collectAsState()
    val playlists by viewModel.playlists.collectAsState()
    val serverRunning by SpoofingStateHolder.localServerRunning.collectAsState()
    val serverUrl by SpoofingStateHolder.localServerUrl.collectAsState()
    val tlsFingerprint by SpoofingStateHolder.localServerTlsFingerprint.collectAsState()
    val mdnsActive by SpoofingStateHolder.localServerMdnsActive.collectAsState()

    var showAddSchedule by remember { mutableStateOf(false) }
    var showQrDialog by remember { mutableStateOf(false) }
    var revealBroadcastKey by remember { mutableStateOf(false) }
    var portInput by remember(settings.localApiPort) { mutableStateOf(settings.localApiPort.toString()) }

    LaunchedEffect(Unit) {
        viewModel.toast.collect { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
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
        Text(stringResource(R.string.auto_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)

        // 1. Local HTTP(S) / WebSocket API Server (#7, #16, #33, #61)
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.auto_local_api_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (serverRunning) {
                                "Running: $serverUrl${if (mdnsActive) " • mDNS _ghostpin._tcp" else ""}"
                            } else stringResource(R.string.auto_local_api_stopped),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (serverRunning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = serverRunning,
                        onCheckedChange = { enable ->
                            viewModel.setLocalApiEnabled(enable) { start ->
                                if (start) LocalApiForegroundService.start(context)
                                else LocalApiForegroundService.stop(context)
                            }
                        }
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = portInput,
                        onValueChange = { portInput = it.filter(Char::isDigit).take(5) },
                        label = { Text("Port (1024-65535)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(onClick = {
                        val port = portInput.toIntOrNull()
                        if (port != null && port in 1024..65535) {
                            viewModel.updateLocalApiConfig(port = port)
                        } else {
                            Toast.makeText(context, "Invalid port", Toast.LENGTH_SHORT).show()
                        }
                    }) { Text("Apply") }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.auto_lan_access), style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = settings.localApiBindAll,
                        onCheckedChange = { viewModel.updateLocalApiConfig(bindAll = it) }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.auto_enable_tls), style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = settings.localApiTlsEnabled,
                        onCheckedChange = { viewModel.updateLocalApiConfig(tlsEnabled = it) }
                    )
                }

                if (tlsFingerprint.isNotBlank()) {
                    Text(
                        "TLS SHA-256: $tlsFingerprint",
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(onClick = viewModel::rotateLocalApiToken) {
                        Icon(Icons.Default.Key, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.auto_rotate_token))
                    }
                    if (settings.localApiToken.isNotBlank()) {
                        OutlinedButton(onClick = {
                            clipboard.setText(AnnotatedString(settings.localApiToken))
                            Toast.makeText(context, "Token copied", Toast.LENGTH_SHORT).show()
                        }) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.auto_copy_token))
                        }
                    }
                    if (serverRunning && settings.localApiToken.isNotBlank()) {
                        OutlinedButton(onClick = { showQrDialog = true }) {
                            Icon(Icons.Default.QrCode, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.auto_qr_pair))
                        }
                    }
                }
                Text(
                    "Endpoints: /api/status • /api/teleport • /api/speed • /api/move • /api/route/start • /api/route/scrub • /api/patrol/start • /api/profiles • /ws",
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // 2. Tasker / MacroDroid & ADB Broadcast Intents API (#5, #27)
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.auto_broadcast_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (settings.automationBroadcastEnabled) stringResource(R.string.auto_broadcast_enabled) else stringResource(R.string.auto_broadcast_disabled),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.automationBroadcastEnabled,
                        onCheckedChange = viewModel::setBroadcastAutomationEnabled
                    )
                }

                // API key management card (#5)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val displayedKey = if (settings.automationApiKey.isBlank()) {
                        "Not generated yet"
                    } else if (revealBroadcastKey) {
                        settings.automationApiKey
                    } else {
                        "••••••••••••••••"
                    }
                    Text(
                        "Key: $displayedKey",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { revealBroadcastKey = !revealBroadcastKey }) {
                        Icon(if (revealBroadcastKey) Icons.Default.VisibilityOff else Icons.Default.Visibility, contentDescription = "Reveal API key")
                    }
                    IconButton(onClick = viewModel::rotateBroadcastApiKey) {
                        Icon(Icons.Default.Key, contentDescription = "Rotate API key")
                    }
                    if (settings.automationApiKey.isNotBlank()) {
                        IconButton(onClick = {
                            clipboard.setText(AnnotatedString(settings.automationApiKey))
                            Toast.makeText(context, "Copied Broadcast API key", Toast.LENGTH_SHORT).show()
                        }) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "Copy API key")
                        }
                    }
                }

                val keyPlaceholder = settings.automationApiKey.ifBlank { "YOUR_KEY" }
                val pkg = context.packageName
                val component = "$pkg/com.ghostpin.app.automation.AutomationBroadcastReceiver"
                val adbTeleport = """adb shell am broadcast -n $component -a com.ghostpin.app.ACTION_TELEPORT --es api_key "$keyPlaceholder" --ef lat 35.6762 --ef lng 139.6503 --es name "Tokyo""""
                val adbSpeed = """adb shell am broadcast -n $component -a com.ghostpin.app.ACTION_SET_SPEED --es api_key "$keyPlaceholder" --ef speed_kmh 15.0"""
                val adbStop = """adb shell am broadcast -n $component -a com.ghostpin.app.ACTION_STOP_MOCK --es api_key "$keyPlaceholder""""

                listOf("Teleport" to adbTeleport, "Set Speed" to adbSpeed, "Kill Stop" to adbStop).forEach { (label, cmd) ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(label, style = MaterialTheme.typography.labelMedium)
                            Text(cmd, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = {
                            clipboard.setText(AnnotatedString(cmd))
                            Toast.makeText(context, "Copied $label ADB command", Toast.LENGTH_SHORT).show()
                        }) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "Copy $label command")
                        }
                    }
                }
            }
        }

        // 3. Time-Based Scheduled Spoofing (#25)
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.auto_schedules_title, schedules.size), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Button(onClick = { showAddSchedule = true }) {
                        Icon(Icons.Default.Add, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.action_add))
                    }
                }

                if (schedules.isEmpty()) {
                    Text(
                        stringResource(R.string.auto_schedules_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    schedules.forEach { sched ->
                        val routeName = sched.routeId?.let { id -> routes.firstOrNull { it.id == id }?.name }
                        val playlistName = sched.playlistId?.let { id -> playlists.firstOrNull { it.playlist.id == id }?.playlist?.name }
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        "${String.format(Locale.US, "%02d:%02d", sched.hour, sched.minute)} • ${sched.name}",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                    val detail = when (sched.actionType) {
                                        "START_PIN" -> " (${String.format(Locale.US, "%.4f, %.4f", sched.targetLat, sched.targetLng)})"
                                        "START_ROUTE" -> " (${routeName ?: "No route linked"})"
                                        "START_PLAYLIST" -> " (${playlistName ?: "No playlist linked"})"
                                        else -> ""
                                    }
                                    Text(
                                        "${sched.actionType}$detail",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = sched.enabled,
                                    onCheckedChange = { enabled -> viewModel.toggleSchedule(sched, enabled) }
                                )
                                IconButton(onClick = { viewModel.deleteSchedule(sched) }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete schedule", tint = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showQrDialog) {
        val payload = remember(serverUrl, settings.localApiToken, tlsFingerprint) {
            JSONObject()
                .put("url", serverUrl)
                .put("token", settings.localApiToken)
                .put("tls_sha256", tlsFingerprint)
                .toString()
        }
        val qrBitmap = remember(payload) { generateQrBitmap(payload, 512) }
        AlertDialog(
            onDismissRequest = { showQrDialog = false },
            title = { Text(stringResource(R.string.auto_pair_title)) },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    qrBitmap?.let {
                        Image(bitmap = it.asImageBitmap(), contentDescription = "Pairing QR code", modifier = Modifier.size(220.dp))
                    }
                    Text(serverUrl, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                    if (tlsFingerprint.isNotBlank()) {
                        Text("Pin: ${tlsFingerprint.take(29)}…", fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showQrDialog = false }) { Text("Close") }
            }
        )
    }

    if (showAddSchedule) {
        var name by remember { mutableStateOf("Work Hours Pin") }
        var hour by remember { mutableIntStateOf(9) }
        var minute by remember { mutableIntStateOf(0) }
        var actionType by remember { mutableStateOf("START_PIN") }
        var latText by remember { mutableStateOf(settings.lastLat.toString()) }
        var lngText by remember { mutableStateOf(settings.lastLng.toString()) }
        var selectedRouteId by remember { mutableStateOf(routes.firstOrNull()?.id) }
        var selectedPlaylistId by remember { mutableStateOf(playlists.firstOrNull()?.playlist?.id) }
        var daysMask by remember { mutableIntStateOf(0b0011111) }

        AlertDialog(
            onDismissRequest = { showAddSchedule = false },
            title = { Text(stringResource(R.string.auto_add_schedule_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Label") }, singleLine = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = hour.toString(),
                            onValueChange = { hour = it.toIntOrNull()?.coerceIn(0, 23) ?: hour },
                            label = { Text("Hour (0-23)") },
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = minute.toString(),
                            onValueChange = { minute = it.toIntOrNull()?.coerceIn(0, 59) ?: minute },
                            label = { Text("Min (0-59)") },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("START_PIN" to "Teleport", "START_ROUTE" to "Route", "START_PLAYLIST" to "Playlist", "STOP" to "Kill Stop").forEach { (act, lbl) ->
                            FilterChip(selected = actionType == act, onClick = { actionType = act }, label = { Text(lbl, fontSize = 11.sp) })
                        }
                    }
                    if (actionType == "START_PIN") {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(value = latText, onValueChange = { latText = it }, label = { Text("Lat") }, modifier = Modifier.weight(1f))
                            OutlinedTextField(value = lngText, onValueChange = { lngText = it }, label = { Text("Lng") }, modifier = Modifier.weight(1f))
                        }
                    }
                    if (actionType == "START_ROUTE") {
                        if (routes.isEmpty()) {
                            Text("Save a route first on the Map or Routes tab.", color = MaterialTheme.colorScheme.error, fontSize = 11.sp)
                        } else {
                            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                routes.forEach { rt ->
                                    FilterChip(
                                        selected = selectedRouteId == rt.id,
                                        onClick = { selectedRouteId = rt.id },
                                        label = { Text(rt.name, fontSize = 11.sp) }
                                    )
                                }
                            }
                        }
                    }
                    if (actionType == "START_PLAYLIST") {
                        if (playlists.isEmpty()) {
                            Text("Create a playlist first on the Routes tab.", color = MaterialTheme.colorScheme.error, fontSize = 11.sp)
                        } else {
                            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                playlists.forEach { plw ->
                                    FilterChip(
                                        selected = selectedPlaylistId == plw.playlist.id,
                                        onClick = { selectedPlaylistId = plw.playlist.id },
                                        label = { Text(plw.playlist.name, fontSize = 11.sp) }
                                    )
                                }
                            }
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("M", "T", "W", "T", "F", "S", "S").forEachIndexed { idx, d ->
                            val bit = 1 shl idx
                            val selected = (daysMask and bit) != 0
                            FilterChip(
                                selected = selected,
                                onClick = { daysMask = daysMask xor bit },
                                label = { Text(d, fontSize = 10.sp) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val lat = latText.toDoubleOrNull()
                    val lng = lngText.toDoubleOrNull()
                    if (actionType == "START_PIN" && (lat == null || lng == null || lat !in -90.0..90.0 || lng !in -180.0..180.0)) {
                        Toast.makeText(context, "Enter valid lat (-90..90) and lng (-180..180)", Toast.LENGTH_SHORT).show()
                        return@Button
                    }
                    if (actionType == "START_ROUTE" && selectedRouteId == null) {
                        Toast.makeText(context, "Select a saved route", Toast.LENGTH_SHORT).show()
                        return@Button
                    }
                    if (actionType == "START_PLAYLIST" && selectedPlaylistId == null) {
                        Toast.makeText(context, "Select a playlist", Toast.LENGTH_SHORT).show()
                        return@Button
                    }
                    viewModel.addSchedule(
                        ScheduleEntity(
                            name = name.ifBlank { "Schedule" },
                            hour = hour,
                            minute = minute,
                            daysMask = if (daysMask == 0) 0b1111111 else daysMask,
                            actionType = actionType,
                            targetLat = lat ?: settings.lastLat,
                            targetLng = lng ?: settings.lastLng,
                            targetName = name,
                            routeId = if (actionType == "START_ROUTE") selectedRouteId else null,
                            playlistId = if (actionType == "START_PLAYLIST") selectedPlaylistId else null,
                            enabled = true
                        )
                    )
                    showAddSchedule = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showAddSchedule = false }) { Text("Cancel") } }
        )
    }
}

private fun generateQrBitmap(content: String, sizePx: Int): Bitmap? = runCatching {
    val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx)
    val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.RGB_565)
    for (x in 0 until sizePx) {
        for (y in 0 until sizePx) {
            bmp.setPixel(x, y, if (matrix.get(x, y)) AndroidColor.BLACK else AndroidColor.WHITE)
        }
    }
    bmp
}.getOrNull()
