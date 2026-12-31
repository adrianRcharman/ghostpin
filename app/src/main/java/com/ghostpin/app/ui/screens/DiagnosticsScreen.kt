package com.ghostpin.app.ui.screens

import android.widget.Toast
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ghostpin.app.R
import com.ghostpin.app.engine.MockLocationChecker
import com.ghostpin.app.ui.viewmodel.DiagnosticsViewModel
import org.koin.androidx.compose.koinViewModel

@Composable
fun DiagnosticsScreen(
    onBack: () -> Unit,
    viewModel: DiagnosticsViewModel = koinViewModel()
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val diag by viewModel.diagnostics.collectAsState()
    val telemetry by viewModel.telemetry.collectAsState()
    val readiness = MockLocationChecker.checkReadiness(context)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
            }
            Text(stringResource(R.string.diag_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.diag_pipeline_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("Status: ${telemetry.status} • Mock Flag: ${if (telemetry.isMockFlagActive) "ON" else "OFF"}", fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                Text("Ticks: #${telemetry.tickCount} • Dropped: ${diag.droppedTicks} • Latency: ${diag.lastTickLatencyMs}ms", fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                Text("Fused Play Services Mock: ${if (diag.fusedMockActive) "ACTIVE" else "INACTIVE"}", fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                telemetry.lastError?.let {
                    Text("Last error: $it", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.diag_providers_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (diag.providers.isEmpty()) {
                    Text(
                        stringResource(R.string.diag_providers_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    diag.providers.forEach { p ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Icon(
                                    imageVector = if (p.active && p.lastError == null) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                                    contentDescription = null,
                                    tint = if (p.active && p.lastError == null) Color(0xFF00D4AA) else Color(0xFFFBBF24)
                                )
                                Spacer(Modifier.width(8.dp))
                                Column {
                                    Text(p.name, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                    Text(
                                        "ok=${p.successCount} fail=${p.failureCount} • ${p.lastLatencyMs}ms" +
                                            (if (p.lastError != null) " • ${p.lastError}" else ""),
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = if (p.lastError != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.diag_permissions_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("Fine Location: ${readiness.hasLocationPermission}", fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                Text("Background Location: ${readiness.hasBackgroundLocationPermission}", fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                Text("Mock App Selected: ${readiness.hasMockLocationSelected}", fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                Text("Notifications: ${readiness.hasNotificationPermission}", fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                Text("Overlay: ${readiness.hasOverlayPermission}", fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                Text("Battery Exemption: ${readiness.hasBatteryExemption}", fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                Text("Exact Alarms: ${readiness.canScheduleExactAlarms}", fontSize = 12.sp, fontFamily = FontFamily.Monospace)
            }
        }

        Button(
            onClick = {
                val report = viewModel.buildRedactedReport(context)
                clipboard.setText(AnnotatedString(report))
                Toast.makeText(context, "Copied redacted diagnostics report", Toast.LENGTH_SHORT).show()
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.ContentCopy, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.diag_copy_report))
        }
    }
}
