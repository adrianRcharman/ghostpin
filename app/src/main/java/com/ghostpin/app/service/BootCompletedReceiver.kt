package com.ghostpin.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager
import com.ghostpin.app.automation.ScheduleManager
import com.ghostpin.app.domain.ports.SchedulesRepository
import com.ghostpin.app.domain.ports.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * Restores the last active spoofed pin after device reboot (if enabled & permitted by Android)
 * and reschedules all enabled time-based spoofing alarms.
 * Guards against Direct Boot CE storage access crashes.
 */
class BootCompletedReceiver : BroadcastReceiver(), KoinComponent {

    private val schedulesRepository: SchedulesRepository by inject()
    private val scheduleManager: ScheduleManager by inject()
    private val settingsStore: SettingsStore by inject()
    private val dispatcher: SpoofingCommandDispatcher by inject()

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return

        // Guard Credential-Encrypted (Room / DataStore) access
        val um = context.getSystemService(Context.USER_SERVICE) as? UserManager
        if (um != null && !um.isUserUnlocked) return

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                // Reschedule all enabled alarms
                val schedules = schedulesRepository.getEnabled()
                schedules.forEach { scheduleManager.schedule(it) }

                // Auto-resume last active spoofed location if enabled (safe notification fallback on Android 14/15)
                val settings = settingsStore.current()
                if (settings.autoResumeOnBoot && settings.wasActiveBeforeShutdown) {
                    dispatcher.dispatch(
                        SpoofCommand.Teleport(
                            lat = settings.lastLat,
                            lng = settings.lastLng,
                            name = settings.lastName,
                            sourceType = "BOOT_RESUME"
                        )
                    )
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
