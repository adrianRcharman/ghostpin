package com.ghostpin.wear

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import kotlinx.coroutines.launch
import java.util.Locale

class WearMainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WearStateStore.load(this)

        setContent {
            val state by WearStateStore.state.collectAsState()
            val scope = rememberCoroutineScope()
            val speedDisplay = if (state.speedUnit == "mph") state.speedKmh * 0.621371 else state.speedKmh

            MaterialTheme {
                ScalingLazyColumn(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    item {
                        Text(
                            text = "${state.status} • ${String.format(Locale.US, "%.1f %s", speedDisplay, state.speedUnit)}",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = when {
                                state.status == "IDLE" -> Color(0xFF94A3B8)
                                state.isPaused -> Color(0xFFFBBF24)
                                else -> Color(0xFF00D4AA)
                            }
                        )
                    }
                    if (state.pinName.isNotBlank()) {
                        item {
                            Text(state.pinName.take(18), fontSize = 11.sp, color = Color(0xFFCBD5E1))
                        }
                    }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Button(onClick = { scope.launch { WearPhoneClient.sendTogglePause(this@WearMainActivity) } }) {
                                Text(if (state.isPaused) "▶" else "⏸", fontSize = 14.sp)
                            }
                            Button(onClick = { scope.launch { WearPhoneClient.sendCycleSpeed(this@WearMainActivity) } }) {
                                Text("SPD", fontSize = 11.sp)
                            }
                            Button(
                                onClick = { scope.launch { WearPhoneClient.sendKill(this@WearMainActivity) } },
                                colors = ButtonDefaults.buttonColors(backgroundColor = Color(0xFFDC2626))
                            ) {
                                Text("KILL", fontSize = 10.sp)
                            }
                        }
                    }
                    items(state.favorites.take(4)) { fav ->
                        Chip(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { scope.launch { WearPhoneClient.sendTeleportFavorite(this@WearMainActivity, fav.id) } },
                            label = { Text(fav.name, fontSize = 12.sp) },
                            colors = ChipDefaults.primaryChipColors(backgroundColor = Color(0xFF162230))
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        WearStateStore.load(this)
    }
}
