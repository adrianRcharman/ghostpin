package com.ghostpin.app.automation.tasker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ghostpin.app.domain.ports.SettingsStore
import com.ghostpin.app.service.SpoofingStateHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * Evaluates live GhostPin [com.ghostpin.app.domain.model.SpoofStatus] for Tasker/MacroDroid
 * state/condition plugins and populates `%ghostpin_*` variables when automation is opted in.
 */
class TaskerQueryReceiver : BroadcastReceiver(), KoinComponent {

    private val settingsStore: SettingsStore by inject()

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != TaskerPluginContract.ACTION_QUERY_CONDITION) return
        val expected = TaskerPluginContract.decodeCondition(intent.getBundleExtra(TaskerPluginContract.EXTRA_BUNDLE))
            ?: run {
                resultCode = TaskerPluginContract.RESULT_CONDITION_UNKNOWN
                return
            }

        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (!settingsStore.current().automationBroadcastEnabled) {
                    setResultCode(TaskerPluginContract.RESULT_CONDITION_UNKNOWN)
                    return@launch
                }
                val telemetry = SpoofingStateHolder.telemetry.value
                val satisfied = TaskerPluginContract.evaluateCondition(expected, telemetry.status)
                setResultCode(
                    if (satisfied) TaskerPluginContract.RESULT_CONDITION_SATISFIED
                    else TaskerPluginContract.RESULT_CONDITION_UNSATISFIED
                )
                getResultExtras(true).putBundle(
                    TaskerPluginContract.EXTRA_VARIABLES,
                    TaskerPluginContract.buildVariablesBundle(telemetry)
                )
            } finally {
                pending.finish()
            }
        }
    }
}
