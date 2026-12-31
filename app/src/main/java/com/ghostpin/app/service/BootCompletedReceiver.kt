package com.ghostpin.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ghostpin.app.GhostPinApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Restores the last active spoofed pin after device reboot (if enabled)
 * and reschedules all enabled time-based spoofing alarms.
 */
class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_LOCKED_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) return

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val app = context.applicationContext as GhostPinApp
                // Reschedule all enabled alarms
                val schedules = app.database.scheduleDao().getEnabled()
                schedules.forEach { app.scheduleManager.schedule(it) }

                // Auto-resume last active spoofed location if enabled
                val settings = app.settingsRepository.current()
                if (settings.autoResumeOnBoot && settings.wasActiveBeforeShutdown) {
                    SpoofingForegroundService.sendTeleport(
                        context = context,
                        lat = settings.lastLat,
                        lng = settings.lastLng,
                        name = settings.lastName,
                        sourceType = "BOOT_RESUME"
                    )
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
