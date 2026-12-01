package com.calimlimcapital.wholeday

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * The 6:00 AM clash alert. Uses an exact alarm so it arrives on time even when the phone
 * is asleep, and sets itself up again after a restart or a time-zone change.
 */
object DailyAlert {
    const val ACTION_FIRE = "com.calimlimcapital.wholeday.DAILY_ALERT"
    private const val CHANNEL_ID = "morning_clashes"
    private const val NOTIFICATION_ID = 6
    private val ALERT_TIME: LocalTime = LocalTime.of(6, 0)

    /** Sets the alarm for the next 6:00 AM. Safe to call any number of times. */
    fun schedule(context: Context) {
        val now = LocalDateTime.now()
        var next = now.toLocalDate().atTime(ALERT_TIME)
        if (!next.isAfter(now)) next = next.plusDays(1)
        val triggerAt = next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

        val pending = PendingIntent.getBroadcast(
            context, 0,
            Intent(context, DailyAlertReceiver::class.java).setAction(ACTION_FIRE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val alarms = context.getSystemService(AlarmManager::class.java)
        val exactAllowed = Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()
        if (exactAllowed) {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
        } else {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
        }
    }

    /** Looks at today's events and, if any clash, posts one notification. */
    fun notifyIfClashes(context: Context) {
        if (context.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) return
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return

        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val start = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val hidden = hiddenCalendars(context)
        val events = PhoneCalendarReader.events(context, start, end).filter { it.calendarId.toString() !in hidden }
        val conflicts = findConflicts(events)
        if (conflicts.isEmpty()) return

        val first = conflicts.keys.minBy { it.begin }
        val other = conflicts.getValue(first).first()
        val time = Instant.ofEpochMilli(first.begin).atZone(zone).format(DateTimeFormatter.ofPattern("h:mm a"))
        val extra = conflicts.size - 2
        val text = "${first.title} and ${other.title} overlap at $time." +
            if (extra > 0) " Plus $extra more clashing event${if (extra == 1) "" else "s"}." else ""

        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "6 AM clash alerts", NotificationManager.IMPORTANCE_HIGH)
        )
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Calendar clash today")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }
}

class DailyAlertReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == DailyAlert.ACTION_FIRE) {
            try {
                DailyAlert.notifyIfClashes(context)
            } catch (e: Exception) {
                // Never let one bad read stop tomorrow's alert from being set.
            }
        }
        // Fired, phone restarted, or the time changed: set up the next 6:00 AM.
        DailyAlert.schedule(context)
        // After a restart or time change, set every event alarm again too.
        if (intent.action != DailyAlert.ACTION_FIRE) EventAlarms.rescheduleAll(context)
    }
}
