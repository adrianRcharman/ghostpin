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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ghostpin.app.R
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
        title = { Text(stringResource(R.string.map_safety_jump_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.map_safety_destination, pending.label), fontWeight = FontWeight.SemiBold)
                if (pending.distanceMeters > 0.0) {
                    Text(stringResource(R.string.map_safety_distance, GeoMath.formatDistance(pending.distanceMeters)))
                }
                if (pending.cooldownRemainingSeconds > 0L) {
                    Text(
                        stringResource(R.string.map_safety_cooldown, GeoMath.formatDuration(pending.cooldownRemainingSeconds)),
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
            Button(onClick = onConfirm) { Text(stringResource(R.string.action_teleport_anyway)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}
