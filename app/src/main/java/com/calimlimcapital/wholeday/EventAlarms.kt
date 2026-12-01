package com.calimlimcapital.wholeday

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.random.Random

/**
 * Wholeday's own alarms for calendar events. They ring with the phone's alarm sound,
 * can be set any number of days ahead, and survive a restart.
 */
object EventAlarms {
    private const val CHANNEL_ID = "event_alarms"
    const val ACTION_FIRE = "com.calimlimcapital.wholeday.ALARM_FIRE"
    const val ACTION_STOP = "com.calimlimcapital.wholeday.ALARM_STOP"
    const val ACTION_SNOOZE = "com.calimlimcapital.wholeday.ALARM_SNOOZE"
    const val EXTRA_ID = "alarm_id"
    const val SNOOZE_MINUTES = 10L

    data class Alarm(val id: Int, val title: String, val ringAt: Long, val eventId: Long, val eventBegin: Long)

    /** How early an alarm rings, in minutes before the event starts. */
    val choices = listOf(
        0 to "When it starts", 10 to "10 minutes before", 30 to "30 minutes before",
        60 to "1 hour before", 1440 to "1 day before",
    )

    private val timeFormat = DateTimeFormatter.ofPattern("h:mm a")
    private val dayTimeFormat = DateTimeFormatter.ofPattern("EEE, MMM d 'at' h:mm a")

    fun timeText(millis: Long): String = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(timeFormat)
    fun dayTimeText(millis: Long): String = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(dayTimeFormat)

    // ----- Saved list -----

    private fun prefs(context: Context) = context.getSharedPreferences("alarms", Context.MODE_PRIVATE)

    fun all(context: Context): List<Alarm> {
        val raw = prefs(context).getString("list", "[]") ?: "[]"
        val array = runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
        return (0 until array.length()).mapNotNull { i ->
            runCatching {
                val o = array.getJSONObject(i)
                Alarm(o.getInt("id"), o.getString("title"), o.getLong("ringAt"), o.getLong("eventId"), o.getLong("eventBegin"))
            }.getOrNull()
        }
    }

    private fun saveAll(context: Context, alarms: List<Alarm>) {
        val array = JSONArray()
        alarms.forEach {
            array.put(JSONObject().put("id", it.id).put("title", it.title).put("ringAt", it.ringAt)
                .put("eventId", it.eventId).put("eventBegin", it.eventBegin))
        }
        prefs(context).edit().putString("list", array.toString()).apply()
    }

    fun forEvent(context: Context, ev: CalendarEvent): List<Alarm> =
        all(context).filter { it.eventId == ev.eventId && it.eventBegin == ev.begin }.sortedBy { it.ringAt }

    // ----- Setting and removing -----

    /** Returns the new alarm, or null if that time has already passed. */
    fun add(context: Context, ev: CalendarEvent, minutesBefore: Int): Alarm? {
        val ringAt = ev.begin - minutesBefore * 60_000L
        if (ringAt <= System.currentTimeMillis()) return null
        val alarm = Alarm(Random.nextInt(1_000, Int.MAX_VALUE), ev.title, ringAt, ev.eventId, ev.begin)
        saveAll(context, all(context) + alarm)
        schedule(context, alarm)
        return alarm
    }

    fun remove(context: Context, id: Int) {
        context.getSystemService(AlarmManager::class.java).cancel(firePendingIntent(context, id))
        context.getSystemService(NotificationManager::class.java).cancel(id)
        saveAll(context, all(context).filter { it.id != id })
    }

    /** Sets every future alarm again (after a restart) and forgets old ones. */
    fun rescheduleAll(context: Context) {
        val now = System.currentTimeMillis()
        val (future, past) = all(context).partition { it.ringAt > now }
        if (past.isNotEmpty()) saveAll(context, future)
        future.forEach { schedule(context, it) }
    }

    private fun firePendingIntent(context: Context, id: Int): PendingIntent = PendingIntent.getBroadcast(
        context, id,
        Intent(context, EventAlarmReceiver::class.java).setAction(ACTION_FIRE).putExtra(EXTRA_ID, id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun schedule(context: Context, alarm: Alarm) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val fire = firePendingIntent(context, alarm.id)
        val canExact = Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()
        if (canExact) {
            // Shows the alarm clock icon in the status bar and rings on time, even in battery saver.
            val open = PendingIntent.getActivity(
                context, alarm.id, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
            )
            alarms.setAlarmClock(AlarmManager.AlarmClockInfo(alarm.ringAt, open), fire)
        } else {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, alarm.ringAt, fire)
        }
    }

    // ----- Ringing -----

    fun ring(context: Context, id: Int) {
        val alarm = all(context).firstOrNull { it.id == id } ?: return
        val manager = context.getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(CHANNEL_ID, "Event alarms", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 800, 600, 800, 600)
            setBypassDnd(true)
        }
        manager.createNotificationChannel(channel)

        val ringScreen = PendingIntent.getActivity(
            context, id,
            Intent(context, AlarmRingActivity::class.java).putExtra(EXTRA_ID, id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        fun action(act: String, label: String) = Notification.Action.Builder(
            null, label,
            PendingIntent.getBroadcast(
                context, id + act.hashCode(),
                Intent(context, EventAlarmReceiver::class.java).setAction(act).putExtra(EXTRA_ID, id),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        ).build()

        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(alarm.title)
            .setContentText("Starts at ${timeText(alarm.eventBegin)}")
            .setCategory(Notification.CATEGORY_ALARM)
            .setContentIntent(ringScreen)
            .setFullScreenIntent(ringScreen, true)
            .setOngoing(true)
            .addAction(action(ACTION_STOP, "Stop"))
            .addAction(action(ACTION_SNOOZE, "Snooze $SNOOZE_MINUTES min"))
            .build()
        // Keep ringing until Stop or Snooze is tapped.
        notification.flags = notification.flags or Notification.FLAG_INSISTENT
        manager.notify(id, notification)
    }

    fun stop(context: Context, id: Int) = remove(context, id)

    fun snooze(context: Context, id: Int) {
        val alarm = all(context).firstOrNull { it.id == id } ?: return
        context.getSystemService(NotificationManager::class.java).cancel(id)
        val again = alarm.copy(ringAt = System.currentTimeMillis() + SNOOZE_MINUTES * 60_000L)
        saveAll(context, all(context).map { if (it.id == id) again else it })
        schedule(context, again)
    }
}

class EventAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra(EventAlarms.EXTRA_ID, -1)
        when (intent.action) {
            EventAlarms.ACTION_FIRE -> EventAlarms.ring(context, id)
            EventAlarms.ACTION_STOP -> EventAlarms.stop(context, id)
            EventAlarms.ACTION_SNOOZE -> EventAlarms.snooze(context, id)
        }
    }
}

/** The full-screen "ringing" page, shown over the lock screen. */
class AlarmRingActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        val id = intent.getIntExtra(EventAlarms.EXTRA_ID, -1)
        val alarm = EventAlarms.all(this).firstOrNull { it.id == id }
        if (alarm == null) { finish(); return }

        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF1D4ED8))) {
                Surface(Modifier.fillMaxSize(), color = Color(0xFF0F172A)) {
                    Column(
                        Modifier.fillMaxSize().padding(32.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("Wholeday alarm", color = Color(0xFF93C5FD), fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 48.dp))
                            Text(EventAlarms.timeText(System.currentTimeMillis()), color = Color.White, fontSize = 64.sp, fontWeight = FontWeight.Bold)
                            Text(alarm.title, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                            Text("Starts at ${EventAlarms.timeText(alarm.eventBegin)}", color = Color(0xFFCBD5E1), fontSize = 18.sp)
                        }
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(
                                onClick = { EventAlarms.stop(this@AlarmRingActivity, id); finish() },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1D4ED8)),
                                modifier = Modifier.fillMaxWidth().height(64.dp),
                            ) { Text("Stop", fontSize = 20.sp) }
                            OutlinedButton(
                                onClick = { EventAlarms.snooze(this@AlarmRingActivity, id); finish() },
                                modifier = Modifier.fillMaxWidth().height(56.dp),
                            ) { Text("Snooze ${EventAlarms.SNOOZE_MINUTES} minutes", color = Color.White, fontSize = 17.sp) }
                        }
                    }
                }
            }
        }
    }
}
