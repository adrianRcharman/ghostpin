package com.ghostpin.app.service

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.ghostpin.app.MainActivity
import com.ghostpin.app.R
import com.ghostpin.app.domain.model.SpoofStatus
import com.ghostpin.app.engine.RealGpsRecorder
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.android.ext.android.inject

/**
 * Keeps RealGpsRecorder running reliably with screen off or app backgrounded
 * using Android's location foreground service type.
 */
class GpsRecorderForegroundService : LifecycleService() {

    private val gpsRecorder: RealGpsRecorder by inject()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val action = intent?.action ?: ACTION_STOP

        if (action == ACTION_STOP) {
            gpsRecorder.stop()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        if (action == ACTION_START) {
            promoteForeground()
            lifecycleScope.launch {
                // Ensure any active mock provider teardown completes before recording real hardware GPS
                if (SpoofingStateHolder.telemetry.value.status != SpoofStatus.IDLE) {
                    runCatching {
                        SpoofingForegroundService.sendAction(
                            applicationContext,
                            SpoofingForegroundService.ACTION_KILL_SWITCH
                        )
                    }
                    withTimeoutOrNull(2500L) {
                        SpoofingStateHolder.telemetry.first { it.status == SpoofStatus.IDLE }
                    }
                }
                val res = gpsRecorder.start()
                if (res.isFailure) {
                    ServiceCompat.stopForeground(
                        this@GpsRecorderForegroundService,
                        ServiceCompat.STOP_FOREGROUND_REMOVE
                    )
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun promoteForeground() {
        NotificationHelper.ensureChannels(this)
        val openPi = PendingIntent.getActivity(
            this,
            20,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(this, NotificationHelper.CHANNEL_RECORDER)
            .setSmallIcon(R.drawable.ic_tile_ghostpin)
            .setContentTitle(getString(R.string.notification_channel_recorder))
            .setContentText("Recording hardware GPS track…")
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openPi)
            .build()
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(
                    this,
                    NotificationHelper.NOTIFICATION_ID_RECORDER,
                    notif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                )
            } else {
                startForeground(NotificationHelper.NOTIFICATION_ID_RECORDER, notif)
            }
        }
    }

    override fun onDestroy() {
        gpsRecorder.stop()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.ghostpin.app.recorder.START"
        const val ACTION_STOP = "com.ghostpin.app.recorder.STOP"

        fun start(context: Context): Result<Unit> = runCatching {
            val intent = Intent(context, GpsRecorderForegroundService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            runCatching {
                val intent = Intent(context, GpsRecorderForegroundService::class.java).apply {
                    action = ACTION_STOP
                }
                context.startService(intent)
            }
        }
    }
}
