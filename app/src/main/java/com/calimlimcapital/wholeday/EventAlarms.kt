package com.calimlimcapital.wholeday

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentUris
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.provider.CalendarContract
import android.provider.CalendarContract.Instances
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
import java.time.ZoneOffset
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

    /**
     * One alarm. Timed events ring [minutesBefore] the start; all-day events ring at
     * [minuteOfDay] (minutes after midnight) on the day, or [dayOffset] days from it.
     */
    data class Alarm(
        val id: Int,
        val title: String,
        val ringAt: Long,
        val eventId: Long,
        val eventBegin: Long,
        val allDay: Boolean = false,
        val minutesBefore: Int = 0,
        val dayOffset: Int = 0,
        val minuteOfDay: Int = 0,
        val snoozed: Boolean = false,
    ) {
        /** When this alarm should ring for an event starting at [begin]. */
        fun ringTimeFor(begin: Long): Long =
            if (allDay) {
                Instant.ofEpochMilli(begin).atZone(ZoneOffset.UTC).toLocalDate()
                    .plusDays(dayOffset.toLong())
                    .atTime(minuteOfDay / 60, minuteOfDay % 60)
                    .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            } else {
                begin - minutesBefore * 60_000L
            }
    }

    /** Choices for timed events: minutes before the start. */
    val choices = listOf(
        0 to "When it starts", 10 to "10 minutes before", 30 to "30 minutes before",
        60 to "1 hour before", 1440 to "1 day before",
    )

    /** Choices for all-day events, like Google's: (days from the event, minutes after midnight, label). */
    val allDayChoices = listOf(
        Triple(0, 7 * 60, "On the day at 7:00 AM"),
        Triple(0, 9 * 60, "On the day at 9:00 AM"),
        Triple(-1, 17 * 60, "The day before at 5:00 PM"),
        Triple(-1, 20 * 60, "The day before at 8:00 PM"),
    )

    private val timeFormat = DateTimeFormatter.ofPattern("h:mm a")
    private val dayTimeFormat = DateTimeFormatter.ofPattern("EEE, MMM d 'at' h:mm a")

    fun timeText(millis: Long): String = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(timeFormat)
    fun dayTimeText(millis: Long): String = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(dayTimeFormat)

    // ----- Saved list -----

    private fun prefs(context: Context) = context.getSharedPreferences("alarms", Context.MODE_PRIVATE)

    @Synchronized
    fun all(context: Context): List<Alarm> {
        val raw = prefs(context).getString("list", "[]") ?: "[]"
        val array = runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
        return (0 until array.length()).mapNotNull { i ->
            runCatching {
                val o = array.getJSONObject(i)
                Alarm(
                    id = o.getInt("id"), title = o.getString("title"), ringAt = o.getLong("ringAt"),
                    eventId = o.getLong("eventId"), eventBegin = o.getLong("eventBegin"),
                    allDay = o.optBoolean("allDay", false), minutesBefore = o.optInt("minutesBefore", 0),
                    dayOffset = o.optInt("dayOffset", 0), minuteOfDay = o.optInt("minuteOfDay", 0),
                    snoozed = o.optBoolean("snoozed", false),
                )
            }.getOrNull()
        }
    }

    @Synchronized
    private fun saveAll(context: Context, alarms: List<Alarm>) {
        val array = JSONArray()
        alarms.forEach {
            array.put(
                JSONObject().put("id", it.id).put("title", it.title).put("ringAt", it.ringAt)
                    .put("eventId", it.eventId).put("eventBegin", it.eventBegin)
                    .put("allDay", it.allDay).put("minutesBefore", it.minutesBefore)
                    .put("dayOffset", it.dayOffset).put("minuteOfDay", it.minuteOfDay)
                    .put("snoozed", it.snoozed)
            )
        }
        prefs(context).edit().putString("list", array.toString()).commit()
    }

    fun forEvent(context: Context, ev: CalendarEvent): List<Alarm> =
        all(context).filter { it.eventId == ev.eventId && it.eventBegin == ev.begin }.sortedBy { it.ringAt }

    // ----- Setting and removing -----

    private fun addAlarm(context: Context, draft: Alarm): Alarm? {
        val alarm = draft.copy(ringAt = draft.ringTimeFor(draft.eventBegin))
        if (alarm.ringAt <= System.currentTimeMillis()) return null
        saveAll(context, all(context) + alarm)
        schedule(context, alarm)
        CalendarChangeJob.schedule(context)
        return alarm
    }

    /** A timed event: ring [minutesBefore] its start. Null if that time has passed. */
    fun add(context: Context, ev: CalendarEvent, minutesBefore: Int): Alarm? = addAlarm(
        context, Alarm(newId(), ev.title, 0, ev.eventId, ev.begin, minutesBefore = minutesBefore),
    )

    /** An all-day event: ring at [minuteOfDay] on the day, or [dayOffset] days from it. */
    fun addAllDay(context: Context, ev: CalendarEvent, dayOffset: Int, minuteOfDay: Int): Alarm? = addAlarm(
        context, Alarm(newId(), ev.title, 0, ev.eventId, ev.begin, allDay = true, dayOffset = dayOffset, minuteOfDay = minuteOfDay),
    )

    private fun newId() = Random.nextInt(1_000, Int.MAX_VALUE)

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
        if (future.isNotEmpty()) CalendarChangeJob.schedule(context)
    }

    // ----- Following events when they move -----

    private data class Found(val eventId: Long, val begin: Long, val title: String)

    private fun instances(context: Context, selection: String, args: Array<String>): List<Pair<Found, Boolean>> {
        val now = System.currentTimeMillis()
        val uri = Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, now - 3 * 86_400_000L)
            ContentUris.appendId(it, now + 3L * 365 * 86_400_000L)
        }.build()
        val columns = arrayOf(Instances.EVENT_ID, Instances.BEGIN, Instances.TITLE, Instances.RRULE)
        val result = mutableListOf<Pair<Found, Boolean>>()
        context.contentResolver.query(uri, columns, selection, args, "${Instances.BEGIN} ASC")?.use { c ->
            while (c.moveToNext()) {
                result += Found(c.getLong(0), c.getLong(1), c.getString(2) ?: "") to !c.getString(3).isNullOrBlank()
            }
        }
        return result
    }

    /** Where the alarm's event is now; null if it was deleted. */
    private fun locate(context: Context, alarm: Alarm): Found? {
        // One occurrence of a repeating event that was edited on its own becomes a separate "exception" event.
        instances(
            context, "${Instances.ORIGINAL_ID}=? AND ${Instances.ORIGINAL_INSTANCE_TIME}=?",
            arrayOf(alarm.eventId.toString(), alarm.eventBegin.toString()),
        ).firstOrNull()?.let { return it.first }

        val matches = instances(context, "${Instances.EVENT_ID}=?", arrayOf(alarm.eventId.toString()))
        if (matches.isEmpty()) return null
        val repeating = matches.first().second
        if (!repeating) return matches.first().first
        // Repeating: the same occurrence if it's still there, else the nearest one within a day and a half
        // (the whole series was moved). Nothing that close means this occurrence was deleted.
        matches.firstOrNull { it.first.begin == alarm.eventBegin }?.let { return it.first }
        return matches.map { it.first }
            .filter { kotlin.math.abs(it.begin - alarm.eventBegin) <= 36 * 3_600_000L }
            .minByOrNull { kotlin.math.abs(it.begin - alarm.eventBegin) }
    }

    /**
     * Checks every alarm against the calendar: moves alarms whose event moved, renames them,
     * and removes alarms whose event was deleted. Runs whenever the calendar changes.
     */
    fun reconcile(context: Context) {
        if (context.checkSelfPermission(android.Manifest.permission.READ_CALENDAR) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return
        val now = System.currentTimeMillis()
        all(context).forEach { alarm ->
            val found = runCatching { locate(context, alarm) }.getOrElse { return@forEach }
            if (found == null) {
                remove(context, alarm.id)
                return@forEach
            }
            if (found.eventId == alarm.eventId && found.begin == alarm.eventBegin && found.title == alarm.title) return@forEach
            var ringAt = if (alarm.snoozed) alarm.ringAt else alarm.ringTimeFor(found.begin)
            if (ringAt <= now) {
                if (found.begin <= now) { remove(context, alarm.id); return@forEach }
                ringAt = now + 5_000 // The event moved earlier and the alarm time has passed: ring now.
            }
            val moved = alarm.copy(eventId = found.eventId, eventBegin = found.begin, title = found.title, ringAt = ringAt)
            saveAll(context, all(context).map { if (it.id == alarm.id) moved else it })
            schedule(context, moved)
        }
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
        // Last check before ringing: the event may have moved or been deleted since.
        val before = all(context).firstOrNull { it.id == id } ?: return
        if (!before.snoozed) runCatching { reconcile(context) }
        val alarm = all(context).firstOrNull { it.id == id } ?: return
        if (alarm.ringAt > System.currentTimeMillis() + 60_000) return // Moved later: it'll ring at the new time.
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
        val again = alarm.copy(ringAt = System.currentTimeMillis() + SNOOZE_MINUTES * 60_000L, snoozed = true)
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
            WholedayTheme(dark = true) {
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

/**
 * Wakes up whenever anything in the phone's calendars changes (in Wholeday, Google Calendar,
 * Outlook…), moves or removes alarms to match, and refreshes the home screen widget.
 */
class CalendarChangeJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Thread {
            runCatching { EventAlarms.reconcile(applicationContext) }
            runCatching { kotlinx.coroutines.runBlocking { TodayWidget.refresh(applicationContext) } }
            schedule(applicationContext) // Each trigger fires once, so listen again.
            jobFinished(params, false)
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = true

    companion object {
        private const val JOB_ID = 4201

        fun schedule(context: Context) {
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, CalendarChangeJob::class.java))
                .addTriggerContentUri(
                    JobInfo.TriggerContentUri(CalendarContract.CONTENT_URI, JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS)
                )
                .setTriggerContentUpdateDelay(2_000)
                .setTriggerContentMaxDelay(15_000)
                .build()
            context.getSystemService(JobScheduler::class.java).schedule(job)
        }
    }
}
