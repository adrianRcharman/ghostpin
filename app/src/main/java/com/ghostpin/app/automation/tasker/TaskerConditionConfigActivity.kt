package com.ghostpin.app.automation.tasker

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ghostpin.app.R
import com.ghostpin.app.data.prefs.AppSettings
import com.ghostpin.app.domain.ports.SettingsStore
import com.ghostpin.app.ui.theme.GhostPinTheme
import org.koin.android.ext.android.inject

/**
 * Native Locale/Tasker condition configuration UI exposing live GhostPin spoof status
 * and `%ghostpin_*` Tasker variables.
 */
class TaskerConditionConfigActivity : AppCompatActivity() {

    private val settingsStore: SettingsStore by inject()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val existing = TaskerPluginContract.decodeCondition(intent?.getBundleExtra(TaskerPluginContract.EXTRA_BUNDLE))

        setContent {
            val settings by settingsStore.settingsFlow.collectAsState(initial = AppSettings())
            var selected by remember { mutableStateOf(existing ?: TaskerConditionState.ANY_ACTIVE) }

            GhostPinTheme(themeMode = settings.themeMode, dynamicColor = settings.dynamicColor) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .statusBarsPadding()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(stringResource(R.string.tasker_condition_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        TaskerConditionState.entries.forEach { state ->
                            FilterChip(
                                selected = selected == state,
                                onClick = { selected = state },
                                label = { Text(state.label) },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        Text(
                            "Exposed Tasker variables:\n%ghostpin_status, %ghostpin_lat, %ghostpin_lng, %ghostpin_pin_name, %ghostpin_speed_kmh",
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(onClick = { setResult(Activity.RESULT_CANCELED); finish() }, modifier = Modifier.weight(1f)) {
                                Text(stringResource(R.string.action_cancel))
                            }
                            Button(
                                onClick = {
                                    val resIntent = Intent().apply {
                                        putExtra(TaskerPluginContract.EXTRA_BUNDLE, TaskerPluginContract.encodeCondition(selected))
                                        putExtra(TaskerPluginContract.EXTRA_BLURB, selected.label)
                                    }
                                    setResult(Activity.RESULT_OK, resIntent)
                                    finish()
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(stringResource(R.string.action_save))
                            }
                        }
                    }
                }
            }
        }
    }
}
