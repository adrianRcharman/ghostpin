package com.ghostpin.app.automation

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.ghostpin.app.data.db.ScheduleEntity
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class ScheduleManager(private val context: Context) {

    private val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    fun schedule(entity: ScheduleEntity, afterEpochMs: Long = System.currentTimeMillis()) {
        cancel(entity.id)
        if (!entity.enabled) return
        val triggerAt = computeNextTriggerMillis(
            hour = entity.hour,
            minute = entity.minute,
            daysMask = entity.daysMask,
            nowMillis = afterEpochMs
        ) ?: return

        val intent = Intent(context, ScheduleTriggerReceiver::class.java).apply {
            action = ACTION_SCHEDULE_FIRE
            putExtra(EXTRA_SCHEDULE_ID, entity.id)
            putExtra(EXTRA_SCHEDULED_TRIGGER_MS, triggerAt)
        }
        val pi = PendingIntent.getBroadcast(
            context,
            entity.id.toInt() + 10_000,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else {
            true
        }

        runCatching {
            if (canExact) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            }
        }
    }

    fun cancel(scheduleId: Long) {
        val intent = Intent(context, ScheduleTriggerReceiver::class.java).apply {
            action = ACTION_SCHEDULE_FIRE
        }
        val pi = PendingIntent.getBroadcast(
            context,
            scheduleId.toInt() + 10_000,
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (pi != null) {
            alarmManager.cancel(pi)
            pi.cancel()
        }
    }

    companion object {
        const val ACTION_SCHEDULE_FIRE = "com.ghostpin.app.ACTION_SCHEDULE_FIRE"
        const val EXTRA_SCHEDULE_ID = "schedule_id"
        const val EXTRA_SCHEDULED_TRIGGER_MS = "scheduled_trigger_ms"

        /**
         * Pure JVM-testable, DST-safe next-trigger calculator using java.time.ZonedDateTime.
         * daysMask bit 0 = Monday .. bit 6 = Sunday.
         *
         * Handles spring-forward gaps automatically (ZonedDateTime.of shifts forward to valid
         * local time) and fall-back overlaps (chooses earliest valid occurrence).
         */
        fun computeNextTriggerMillis(
            hour: Int,
            minute: Int,
            daysMask: Int,
            nowMillis: Long = System.currentTimeMillis(),
            zoneId: ZoneId = ZoneId.systemDefault()
        ): Long? {
            if (daysMask == 0) return null
            val safeTime = LocalTime.of(hour.coerceIn(0, 23), minute.coerceIn(0, 59))
            val nowZdt = Instant.ofEpochMilli(nowMillis).atZone(zoneId)
            val baseDate = nowZdt.toLocalDate()

            for (offset in 0L..7L) {
                val candidateDate = baseDate.plusDays(offset)
                val bitIndex = dayOfWeekToBit(candidateDate.dayOfWeek)
                if ((daysMask and (1 shl bitIndex)) == 0) continue

                val candidate = ZonedDateTime.of(candidateDate, safeTime, zoneId)
                val candidateMillis = candidate.toInstant().toEpochMilli()
                if (candidateMillis > nowMillis) {
                    return candidateMillis
                }
            }
            return null
        }

        fun dayOfWeekToBit(day: DayOfWeek): Int = when (day) {
            DayOfWeek.MONDAY -> 0
            DayOfWeek.TUESDAY -> 1
            DayOfWeek.WEDNESDAY -> 2
            DayOfWeek.THURSDAY -> 3
            DayOfWeek.FRIDAY -> 4
            DayOfWeek.SATURDAY -> 5
            DayOfWeek.SUNDAY -> 6
        }
    }
}
