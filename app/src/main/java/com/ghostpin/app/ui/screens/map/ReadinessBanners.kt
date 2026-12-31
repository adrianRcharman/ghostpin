package com.ghostpin.app.ui.screens.map

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ghostpin.app.R
import com.ghostpin.app.domain.math.GeoMath
import com.ghostpin.app.domain.model.TravelTimeEstimate
import com.ghostpin.app.domain.model.VpnMismatchState

@Composable
fun ReadinessBanner(
    message: String,
    onFix: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xEE7F1D1D)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(Icons.Default.Warning, contentDescription = null, tint = Color(0xFFFDE047), modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(message, color = Color.White, fontSize = 11.sp)
            }
            TextButton(onClick = onFix) { Text(stringResource(R.string.action_fix), color = Color(0xFFFDE047)) }
        }
    }
}

@Composable
fun VpnMismatchBanner(mismatch: VpnMismatchState) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xEE78350F)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.Warning, contentDescription = null, tint = Color(0xFFFBBF24), modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                stringResource(R.string.map_vpn_mismatch, mismatch.ipCountryCode, mismatch.ipCity, mismatch.spoofCountryCode),
                color = Color.White,
                fontSize = 11.sp
            )
        }
    }
}

@Composable
fun CooldownPill(cooldownRemainingSeconds: Long, travelEst: TravelTimeEstimate?) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (cooldownRemainingSeconds > 0L) {
                Text(
                    stringResource(R.string.map_cooldown_remaining, GeoMath.formatDuration(cooldownRemainingSeconds)),
                    color = Color(0xFFFBBF24),
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )
            } else {
                Text(
                    stringResource(R.string.map_last_jump, GeoMath.formatDistance(travelEst?.distanceMeters ?: 0.0)),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            travelEst?.let { est ->
                Text(
                    stringResource(R.string.map_travel_summary, GeoMath.formatDuration(est.driveSeconds), GeoMath.formatDuration(est.flightSeconds)),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
