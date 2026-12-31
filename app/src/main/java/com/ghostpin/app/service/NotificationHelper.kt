package com.ghostpin.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.ghostpin.app.MainActivity
import com.ghostpin.app.R
import com.ghostpin.app.domain.math.CoordinateParser
import com.ghostpin.app.domain.math.GeoMath
import com.ghostpin.app.domain.model.SpeedUnit
import com.ghostpin.app.domain.model.SpoofStatus
import com.ghostpin.app.domain.model.TelemetrySnapshot
import java.util.Locale

object NotificationHelper {

    const val CHANNEL_SPOOF = "ghostpin_spoof_active"
    const val CHANNEL_STEALTH = "ghostpin_system_sync"
    const val CHANNEL_RECORDER = "ghostpin_gps_recorder"
    const val CHANNEL_LOCAL_API = "ghostpin_local_api"

    const val NOTIFICATION_ID_SPOOF = 1001
    const val NOTIFICATION_ID_RECORDER = 1002
    const val NOTIFICATION_ID_RESUME_PROMPT = 1003
    const val NOTIFICATION_ID_LOCAL_API = 1004

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val spoofChannel = NotificationChannel(
            CHANNEL_SPOOF,
            context.getString(R.string.notification_channel_spoof),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = context.getString(R.string.notification_channel_spoof_desc)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        val stealthChannel = NotificationChannel(
            CHANNEL_STEALTH,
            context.getString(R.string.notification_channel_stealth),
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            description = context.getString(R.string.notification_channel_stealth_desc)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_SECRET
        }

        val recorderChannel = NotificationChannel(
            CHANNEL_RECORDER,
            context.getString(R.string.notification_channel_recorder),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = context.getString(R.string.notification_channel_recorder_desc)
            setShowBadge(false)
        }

        val apiChannel = NotificationChannel(
            CHANNEL_LOCAL_API,
            context.getString(R.string.notification_channel_local_api),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = context.getString(R.string.notification_channel_local_api_desc)
            setShowBadge(false)
        }

        nm.createNotificationChannel(spoofChannel)
        nm.createNotificationChannel(stealthChannel)
        nm.createNotificationChannel(recorderChannel)
        nm.createNotificationChannel(apiChannel)
    }

    fun showResumeFallbackNotification(context: Context, label: String, lat: Double, lng: Double) {
        ensureChannels(context)
        val openIntent = PendingIntent.getActivity(
            context,
            301,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("resume_lat", lat)
                putExtra("resume_lng", lng)
                putExtra("resume_name", label)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(context, CHANNEL_SPOOF)
            .setSmallIcon(R.drawable.ic_tile_ghostpin)
            .setContentTitle(context.getString(R.string.notif_resume_title))
            .setContentText(context.getString(R.string.notif_resume_text, label))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(openIntent)
            .build()
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching { nm.notify(NOTIFICATION_ID_RESUME_PROMPT, notif) }
    }

    fun buildSpoofNotification(
        context: Context,
        snapshot: TelemetrySnapshot,
        discreetMode: Boolean,
        speedUnit: SpeedUnit = SpeedUnit.KMH
    ): Notification {
        val openIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Discreet stealth mode omits Pause/Stop actions & uses generic system sync copy
        if (discreetMode) {
            return NotificationCompat.Builder(context, CHANNEL_STEALTH)
                .setSmallIcon(R.drawable.ic_stealth_sync)
                .setContentTitle(context.getString(R.string.notif_stealth_title))
                .setContentText(context.getString(R.string.notif_stealth_text))
                .setVisibility(NotificationCompat.VISIBILITY_SECRET)
                .setOngoing(true)
                .setSilent(true)
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setContentIntent(openIntent)
                .build()
        }

        val isPaused = snapshot.status == SpoofStatus.PAUSED || snapshot.status == SpoofStatus.ROUTE_PAUSED
        val toggleActionIntent = PendingIntent.getBroadcast(
            context,
            101,
            Intent(context, NotificationActionReceiver::class.java).apply {
                action = if (isPaused) {
                    NotificationActionReceiver.ACTION_RESUME
                } else {
                    NotificationActionReceiver.ACTION_PAUSE
                }
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getBroadcast(
            context,
            102,
            Intent(context, NotificationActionReceiver::class.java).apply {
                action = NotificationActionReceiver.ACTION_KILL_SWITCH
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val coords = snapshot.actualEmitted ?: snapshot.targetPin
        val playlistActive = snapshot.activePlaylistStepCount > 0 && snapshot.activePlaylistName.isNotBlank()
        val title = when {
            playlistActive -> "${snapshot.activePlaylistName} (${snapshot.activePlaylistStepIndex}/${snapshot.activePlaylistStepCount})"
            snapshot.status == SpoofStatus.ROUTE_PLAYING -> context.getString(R.string.notif_route_playing)
            snapshot.status == SpoofStatus.ROUTE_PAUSED -> context.getString(R.string.notif_route_paused)
            snapshot.status == SpoofStatus.PAUSED -> context.getString(R.string.notif_paused)
            else -> if (snapshot.pinName.isNotBlank()) "GhostPin • ${snapshot.pinName}" else context.getString(R.string.notif_active)
        }

        val speedDisplay = speedUnit.fromKmh(snapshot.speedMps * 3.6)
        val coordsText = coords?.let { CoordinateParser.formatDecimal(it, 5) } ?: context.getString(R.string.notif_waiting_fix)
        val cooldownText = if (snapshot.cooldownRemainingSeconds > 0) {
            " • CD ${GeoMath.formatDuration(snapshot.cooldownRemainingSeconds)}"
        } else {
            ""
        }
        val playlistPrefix = if (playlistActive && snapshot.activePlaylistStepLabel.isNotBlank()) {
            "${snapshot.activePlaylistStepLabel} • "
        } else {
            ""
        }
        val contentText = "$playlistPrefix$coordsText • ${String.format(Locale.US, "%.1f", speedDisplay)} ${speedUnit.suffix}$cooldownText"

        return NotificationCompat.Builder(context, CHANNEL_SPOOF)
            .setSmallIcon(R.drawable.ic_tile_ghostpin)
            .setContentTitle(title)
            .setContentText(contentText)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openIntent)
            .addAction(
                0,
                context.getString(if (isPaused) R.string.action_resume else R.string.action_pause),
                toggleActionIntent
            )
            .addAction(0, context.getString(R.string.notif_kill_stop), stopIntent)
            .build()
    }
}
