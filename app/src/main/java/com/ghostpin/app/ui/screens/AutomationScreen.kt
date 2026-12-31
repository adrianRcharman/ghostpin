package com.ghostpin.app.ui.screens

import android.widget.Toast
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Key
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ghostpin.app.GhostPinApp
import com.ghostpin.app.data.db.ScheduleEntity
import com.ghostpin.app.data.prefs.AppSettings
import com.ghostpin.app.service.SpoofingStateHolder
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

@Composable
fun AutomationScreen(
    app: GhostPinApp,
    settings: AppSettings
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    val serverRunning by SpoofingStateHolder.localServerRunning.collectAsState()
    val serverUrl by SpoofingStateHolder.localServerUrl.collectAsState()
    val schedules by app.database.scheduleDao().observeAll().collectAsState(initial = emptyList())
    val routes by app.database.savedRouteDao().observeAll().collectAsState(initial = emptyList())

    var showAddSchedule by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Automation & Power APIs", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)

        // 1. Local HTTP / WebSocket API Server
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Local HTTP / WebSocket Server", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (serverRunning) "Running: $serverUrl (WS: /ws)" else "Stopped • Built-in Web Remote + REST + WS API",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (serverRunning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = serverRunning,
                        onCheckedChange = { enable ->
                            scope.launch {
                                app.settingsRepository.update { it.copy(localApiEnabled = enable) }
                                if (enable) app.localApiServer.start(settings) else app.localApiServer.stop()
                            }
                        }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Allow LAN access (0.0.0.0)", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = settings.localApiBindAll,
                        onCheckedChange = { bindAll ->
                            scope.launch {
                                app.settingsRepository.update { it.copy(localApiBindAll = bindAll) }
                            }
                        }
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        val tok = UUID.randomUUID().toString().replace("-", "").take(16)
                        scope.launch { app.settingsRepository.update { it.copy(localApiToken = tok) } }
                        Toast.makeText(context, "Generated API token", Toast.LENGTH_SHORT).show()
                    }) {
                        Icon(Icons.Default.Key, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Rotate Token")
                    }
                    if (settings.localApiToken.isNotBlank()) {
                        OutlinedButton(onClick = {
                            clipboard.setText(AnnotatedString(settings.localApiToken))
                            Toast.makeText(context, "Token copied", Toast.LENGTH_SHORT).show()
                        }) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("Copy Token")
                        }
                    }
                }
                Text(
                    "Endpoints: GET /api/status • POST /api/teleport {lat,lng} • POST /api/speed {speed_kmh} • POST /api/move • POST /api/stop • WS /ws",
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // 2. Tasker / MacroDroid & ADB Broadcast Intents API
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Tasker / MacroDroid / ADB API", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Switch(
                        checked = settings.automationBroadcastEnabled,
                        onCheckedChange = { en ->
                            scope.launch { app.settingsRepository.update { it.copy(automationBroadcastEnabled = en) } }
                        }
                    )
                }

                val adbTeleport = """adb shell am broadcast -a com.ghostpin.app.ACTION_TELEPORT --ef lat 35.6762 --ef lng 139.6503 --es name "Tokyo""""
                val adbStop = """adb shell am broadcast -a com.ghostpin.app.ACTION_STOP_MOCK"""
                val adbSpeed = """adb shell am broadcast -a com.ghostpin.app.ACTION_SET_SPEED --ef speed_kmh 15.0"""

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
                            Icon(Icons.Default.ContentCopy, contentDescription = "Copy")
                        }
                    }
                }
            }
        }

        // 3. Time-Based Scheduled Spoofing
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Scheduled Spoofing (${schedules.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Button(onClick = { showAddSchedule = true }) {
                        Icon(Icons.Default.Add, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Add")
                    }
                }

                if (schedules.isEmpty()) {
                    Text(
                        "Automatically switch coordinates, start a route, or stop spoofing at specific times of day.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    schedules.forEach { sched ->
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        "${String.format(Locale.US, "%02d:%02d", sched.hour, sched.minute)} • ${sched.name}",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        "${sched.actionType}${if (sched.actionType == "START_PIN") " (${String.format(Locale.US, "%.4f, %.4f", sched.targetLat, sched.targetLng)})" else ""}",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = sched.enabled,
                                    onCheckedChange = { enabled ->
                                        scope.launch {
                                            val updated = sched.copy(enabled = enabled)
                                            app.database.scheduleDao().update(updated)
                                            if (enabled) app.scheduleManager.schedule(updated) else app.scheduleManager.cancel(sched.id)
                                        }
                                    }
                                )
                                IconButton(onClick = {
                                    scope.launch {
                                        app.scheduleManager.cancel(sched.id)
                                        app.database.scheduleDao().delete(sched)
                                    }
                                }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddSchedule) {
        var name by remember { mutableStateOf("Work Hours Pin") }
        var hour by remember { mutableIntStateOf(9) }
        var minute by remember { mutableIntStateOf(0) }
        var actionType by remember { mutableStateOf("START_PIN") }
        var latText by remember { mutableStateOf(settings.lastLat.toString()) }
        var lngText by remember { mutableStateOf(settings.lastLng.toString()) }
        var daysMask by remember { mutableIntStateOf(0b0011111) } // Mon-Fri

        AlertDialog(
            onDismissRequest = { showAddSchedule = false },
            title = { Text("Add Spoof Schedule") },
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
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("START_PIN" to "Teleport", "START_ROUTE" to "Route", "STOP" to "Kill Stop").forEach { (act, lbl) ->
                            FilterChip(selected = actionType == act, onClick = { actionType = act }, label = { Text(lbl, fontSize = 11.sp) })
                        }
                    }
                    if (actionType == "START_PIN") {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(value = latText, onValueChange = { latText = it }, label = { Text("Lat") }, modifier = Modifier.weight(1f))
                            OutlinedTextField(value = lngText, onValueChange = { lngText = it }, label = { Text("Lng") }, modifier = Modifier.weight(1f))
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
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
                    scope.launch {
                        val entity = ScheduleEntity(
                            name = name.ifBlank { "Schedule" },
                            hour = hour,
                            minute = minute,
                            daysMask = if (daysMask == 0) 0b1111111 else daysMask,
                            actionType = actionType,
                            targetLat = latText.toDoubleOrNull() ?: settings.lastLat,
                            targetLng = lngText.toDoubleOrNull() ?: settings.lastLng,
                            targetName = name,
                            routeId = routes.firstOrNull()?.id,
                            enabled = true
                        )
                        val id = app.database.scheduleDao().insert(entity)
                        app.scheduleManager.schedule(entity.copy(id = id))
                    }
                    showAddSchedule = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showAddSchedule = false }) { Text("Cancel") } }
        )
    }
}
