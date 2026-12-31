package com.ghostpin.app.ui.screens.map

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ghostpin.app.domain.math.GeoMath
import com.ghostpin.app.domain.model.TravelTimeEstimate
import com.ghostpin.app.ui.viewmodel.PendingSafetyTeleport

@Composable
fun SafetyConfirmDialog(
    pending: PendingSafetyTeleport,
    estimate: TravelTimeEstimate,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Confirm Large Jump / Cooldown") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Destination: ${pending.label}", fontWeight = FontWeight.SemiBold)
                if (pending.distanceMeters > 0.0) {
                    Text("Jump distance: ${GeoMath.formatDistance(pending.distanceMeters)}")
                }
                if (pending.cooldownRemainingSeconds > 0L) {
                    Text(
                        "Active cooldown remaining: ${GeoMath.formatDuration(pending.cooldownRemainingSeconds)}",
                        color = Color(0xFFFBBF24),
                        fontWeight = FontWeight.Bold
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Walk: ${GeoMath.formatDuration(estimate.walkSeconds)}", style = MaterialTheme.typography.bodySmall)
                    Text("Drive: ${GeoMath.formatDuration(estimate.driveSeconds)}", style = MaterialTheme.typography.bodySmall)
                    Text("Flight: ${GeoMath.formatDuration(estimate.flightSeconds)}", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(onClick = onConfirm) { Text("Teleport Anyway") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
