package com.ghostpin.app.automation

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
import com.ghostpin.app.domain.ports.SettingsStore
import com.ghostpin.app.service.NotificationHelper
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

/**
 * Keeps the embedded LocalApiServer alive reliably in the background when enabled.
 */
class LocalApiForegroundService : LifecycleService() {

    private val localApiServer: LocalApiServer by inject()
    private val settingsStore: SettingsStore by inject()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val action = intent?.action ?: ACTION_START

        if (action == ACTION_STOP) {
            lifecycleScope.launch {
                localApiServer.stopAsync()
                ServiceCompat.stopForeground(this@LocalApiForegroundService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            return START_NOT_STICKY
        }

        promoteForeground()
        lifecycleScope.launch {
            val s = settingsStore.current()
            localApiServer.startAsync(s)
        }
        return START_STICKY
    }

    private fun promoteForeground() {
        NotificationHelper.ensureChannels(this)
        val openPi = PendingIntent.getActivity(
            this,
            30,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(this, NotificationHelper.CHANNEL_LOCAL_API)
            .setSmallIcon(R.drawable.ic_tile_ghostpin)
            .setContentTitle("GhostPin Local API Server")
            .setContentText("HTTP / WebSocket remote control running")
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openPi)
            .build()
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(
                    this,
                    NotificationHelper.NOTIFICATION_ID_LOCAL_API,
                    notif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(NotificationHelper.NOTIFICATION_ID_LOCAL_API, notif)
            }
        }
    }

    override fun onDestroy() {
        localApiServer.stop()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.ghostpin.app.localapi.START"
        const val ACTION_STOP = "com.ghostpin.app.localapi.STOP"

        fun start(context: Context) {
            val intent = Intent(context, LocalApiForegroundService::class.java).apply { action = ACTION_START }
            runCatching { ContextCompat.startForegroundService(context, intent) }
        }

        fun stop(context: Context) {
            val intent = Intent(context, LocalApiForegroundService::class.java).apply { action = ACTION_STOP }
            runCatching { context.startService(intent) }
        }
    }
}
