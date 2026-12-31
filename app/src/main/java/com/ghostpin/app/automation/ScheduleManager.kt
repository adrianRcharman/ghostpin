package com.ghostpin.app.automation

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.ghostpin.app.data.db.ScheduleEntity
import java.util.Calendar

class ScheduleManager(private val context: Context) {

    private val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    fun schedule(entity: ScheduleEntity) {
        cancel(entity.id)
        if (!entity.enabled) return
        val triggerAt = computeNextTriggerMillis(
            hour = entity.hour,
            minute = entity.minute,
            daysMask = entity.daysMask
        ) ?: return

        val intent = Intent(context, ScheduleTriggerReceiver::class.java).apply {
            action = ACTION_SCHEDULE_FIRE
            putExtra(EXTRA_SCHEDULE_ID, entity.id)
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

        /**
         * Pure JVM-testable next-trigger calculator.
         * daysMask bit 0 = Monday .. bit 6 = Sunday.
         */
        fun computeNextTriggerMillis(
            hour: Int,
            minute: Int,
            daysMask: Int,
            nowMillis: Long = System.currentTimeMillis()
        ): Long? {
            if (daysMask == 0) return null
            val cal = Calendar.getInstance().apply {
                timeInMillis = nowMillis
                set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
                set(Calendar.MINUTE, minute.coerceIn(0, 59))
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }

            // Check today and next 7 days
            for (offset in 0..7) {
                val candidate = (cal.clone() as Calendar).apply {
                    add(Calendar.DAY_OF_YEAR, offset)
                }
                if (candidate.timeInMillis <= nowMillis) continue
                val bitIndex = calendarDayToBit(candidate.get(Calendar.DAY_OF_WEEK))
                if ((daysMask and (1 shl bitIndex)) != 0) {
                    return candidate.timeInMillis
                }
            }
            return null
        }

        private fun calendarDayToBit(calendarDay: Int): Int = when (calendarDay) {
            Calendar.MONDAY -> 0
            Calendar.TUESDAY -> 1
            Calendar.WEDNESDAY -> 2
            Calendar.THURSDAY -> 3
            Calendar.FRIDAY -> 4
            Calendar.SATURDAY -> 5
            Calendar.SUNDAY -> 6
            else -> 0
        }
    }
}
