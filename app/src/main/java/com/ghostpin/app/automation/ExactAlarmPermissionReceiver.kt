package com.ghostpin.app.automation

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.ghostpin.app.domain.ports.SchedulesRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * Re-arms all enabled spoofing schedules whenever Android 12+ SCHEDULE_EXACT_ALARM
 * permission is granted or revoked (since revocation clears all previously registered alarms).
 */
class ExactAlarmPermissionReceiver : BroadcastReceiver(), KoinComponent {

    private val schedulesRepository: SchedulesRepository by inject()
    private val scheduleManager: ScheduleManager by inject()

    override fun onReceive(context: Context, intent: Intent?) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        if (intent?.action != AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED) return

        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                schedulesRepository.getEnabled().forEach { scheduleManager.schedule(it) }
            } finally {
                pending.finish()
            }
        }
    }
}
