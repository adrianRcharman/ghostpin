package com.ghostpin.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * Internal (exported="false") receiver handling notification Pause/Resume/Stop actions
 * safely on Android 8+ without PendingIntent.getService() background-start crashes.
 */
class NotificationActionReceiver : BroadcastReceiver(), KoinComponent {

    private val dispatcher: SpoofingCommandDispatcher by inject()

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (action) {
                    ACTION_PAUSE -> dispatcher.dispatch(SpoofCommand.Pause)
                    ACTION_RESUME -> dispatcher.dispatch(SpoofCommand.Resume)
                    ACTION_KILL_SWITCH -> dispatcher.dispatch(SpoofCommand.Stop)
                }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_PAUSE = "com.ghostpin.app.notif.PAUSE"
        const val ACTION_RESUME = "com.ghostpin.app.notif.RESUME"
        const val ACTION_KILL_SWITCH = "com.ghostpin.app.notif.KILL_SWITCH"
    }
}
