package com.ghostpin.app.automation.tasker

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ghostpin.app.R
import com.ghostpin.app.data.prefs.AppSettings
import com.ghostpin.app.domain.model.LoopMode
import com.ghostpin.app.domain.ports.FavoritesRepository
import com.ghostpin.app.domain.ports.ProfilesRepository
import com.ghostpin.app.domain.ports.RoutesRepository
import com.ghostpin.app.domain.ports.SettingsStore
import com.ghostpin.app.ui.theme.GhostPinTheme
import org.koin.android.ext.android.inject

/**
 * Native Locale/Tasker action configuration UI allowing Tasker and MacroDroid users
 * to configure GhostPin actions visually instead of typing raw `am broadcast` extras.
 */
class TaskerActionConfigActivity : AppCompatActivity() {

    private val settingsStore: SettingsStore by inject()
    private val favoritesRepository: FavoritesRepository by inject()
    private val routesRepository: RoutesRepository by inject()
    private val profilesRepository: ProfilesRepository by inject()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val existing = TaskerPluginContract.decodeAction(intent?.getBundleExtra(TaskerPluginContract.EXTRA_BUNDLE))

        setContent {
            val settings by settingsStore.settingsFlow.collectAsState(initial = AppSettings())
            val favorites by favoritesRepository.observeAll().collectAsState(initial = emptyList())
            val routes by routesRepository.observeAll().collectAsState(initial = emptyList())
            val profiles by profilesRepository.observeAll().collectAsState(initial = emptyList())

            var actionType by remember { mutableStateOf(existing?.type ?: TaskerActionType.TELEPORT) }
            var latText by remember { mutableStateOf(existing?.lat?.toString() ?: settings.lastLat.toString()) }
            var lngText by remember { mutableStateOf(existing?.lng?.toString() ?: settings.lastLng.toString()) }
            var labelText by remember { mutableStateOf(existing?.name.orEmpty()) }
            var radiusText by remember { mutableStateOf((existing?.radiusMeters ?: 500.0).toInt().toString()) }
            var speedText by remember { mutableStateOf(existing?.speedKmh?.toString().orEmpty()) }
            var selectedRouteId by remember(routes) { mutableStateOf(existing?.routeId?.takeIf { it > 0 } ?: routes.firstOrNull()?.id ?: -1L) }
            var selectedLoop by remember { mutableStateOf(existing?.loopMode) }
            var selectedProfileId by remember(profiles) { mutableStateOf(existing?.profileId?.takeIf { it > 0 } ?: profiles.firstOrNull()?.id ?: -1L) }

            GhostPinTheme(themeMode = settings.themeMode, dynamicColor = settings.dynamicColor) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .statusBarsPadding()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(stringResource(R.string.tasker_action_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        if (!settings.automationBroadcastEnabled) {
                            Text(
                                stringResource(R.string.tasker_opt_in_warning),
                                color = MaterialTheme.colorScheme.error,
                                fontSize = 12.sp
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            TaskerActionType.entries.forEach { t ->
                                FilterChip(
                                    selected = actionType == t,
                                    onClick = { actionType = t },
                                    label = { Text(t.label, fontSize = 11.sp) }
                                )
                            }
                        }

                        when (actionType) {
                            TaskerActionType.TELEPORT, TaskerActionType.START_PATROL -> {
                                if (favorites.isNotEmpty()) {
                                    Text("Pick Favorite", style = MaterialTheme.typography.labelMedium)
                                    Row(
                                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        favorites.take(10).forEach { fav ->
                                            FilterChip(
                                                selected = labelText == fav.name,
                                                onClick = {
                                                    latText = fav.lat.toString()
                                                    lngText = fav.lng.toString()
                                                    labelText = fav.name
                                                },
                                                label = { Text(fav.name, fontSize = 11.sp) }
                                            )
                                        }
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedTextField(value = latText, onValueChange = { latText = it }, label = { Text("Lat") }, modifier = Modifier.weight(1f), singleLine = true)
                                    OutlinedTextField(value = lngText, onValueChange = { lngText = it }, label = { Text("Lng") }, modifier = Modifier.weight(1f), singleLine = true)
                                }
                                OutlinedTextField(value = labelText, onValueChange = { labelText = it }, label = { Text("Label") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                                if (actionType == TaskerActionType.START_PATROL) {
                                    OutlinedTextField(value = radiusText, onValueChange = { radiusText = it.filter(Char::isDigit) }, label = { Text("Radius (m)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                                    OutlinedTextField(value = speedText, onValueChange = { speedText = it }, label = { Text("Speed km/h (optional)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                                }
                            }
                            TaskerActionType.START_ROUTE -> {
                                Text("Select Route", style = MaterialTheme.typography.labelMedium)
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    routes.forEach { rt ->
                                        FilterChip(
                                            selected = selectedRouteId == rt.id,
                                            onClick = { selectedRouteId = rt.id },
                                            label = { Text(rt.name, fontSize = 11.sp) }
                                        )
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    LoopMode.entries.forEach { mode ->
                                        FilterChip(
                                            selected = selectedLoop == mode,
                                            onClick = { selectedLoop = if (selectedLoop == mode) null else mode },
                                            label = { Text(mode.label, fontSize = 11.sp) }
                                        )
                                    }
                                }
                                OutlinedTextField(value = speedText, onValueChange = { speedText = it }, label = { Text("Speed km/h override (optional)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                            }
                            TaskerActionType.APPLY_PROFILE -> {
                                Text("Select Profile", style = MaterialTheme.typography.labelMedium)
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    profiles.forEach { p ->
                                        FilterChip(
                                            selected = selectedProfileId == p.id,
                                            onClick = { selectedProfileId = p.id },
                                            label = { Text(p.name, fontSize = 11.sp) }
                                        )
                                    }
                                }
                            }
                            else -> Unit
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(onClick = { setResult(Activity.RESULT_CANCELED); finish() }, modifier = Modifier.weight(1f)) {
                                Text(stringResource(R.string.action_cancel))
                            }
                            Button(
                                onClick = {
                                    val routeObj = routes.firstOrNull { it.id == selectedRouteId }
                                    val profileObj = profiles.firstOrNull { it.id == selectedProfileId }
                                    val spec = TaskerActionSpec(
                                        type = actionType,
                                        lat = latText.toDoubleOrNull() ?: settings.lastLat,
                                        lng = lngText.toDoubleOrNull() ?: settings.lastLng,
                                        name = labelText,
                                        routeId = selectedRouteId,
                                        routeName = routeObj?.name.orEmpty(),
                                        speedKmh = speedText.toDoubleOrNull()?.takeIf { it > 0.0 },
                                        loopMode = selectedLoop,
                                        radiusMeters = radiusText.toDoubleOrNull()?.coerceAtLeast(20.0) ?: 500.0,
                                        profileId = selectedProfileId,
                                        profileName = profileObj?.name.orEmpty()
                                    )
                                    val resIntent = Intent().apply {
                                        putExtra(TaskerPluginContract.EXTRA_BUNDLE, TaskerPluginContract.encodeAction(spec))
                                        putExtra(TaskerPluginContract.EXTRA_BLURB, TaskerPluginContract.buildActionBlurb(spec))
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
