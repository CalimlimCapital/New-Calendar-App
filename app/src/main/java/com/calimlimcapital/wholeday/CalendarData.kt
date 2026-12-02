package com.calimlimcapital.wholeday

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Instances
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

// ---------- What we read from the phone ----------

data class PhoneCalendar(
    val id: Long,
    val name: String,
    val account: String,
    val color: Int,
    val canWrite: Boolean,
)

data class CalendarEvent(
    val eventId: Long,
    val title: String,
    val begin: Long,
    val end: Long,
    val allDay: Boolean,
    val calendarId: Long,
    val color: Int,
    val location: String,
    val description: String,
    val isRepeating: Boolean,
) {
    /** A Zoom, Google Meet or Teams link found in the event, if there is one. */
    val meetingLink: String? by lazy { findMeetingLink("$location $description") }

    val meetingLabel: String
        get() = when {
            meetingLink == null -> ""
            "zoom" in meetingLink!! -> "Join Zoom"
            "meet.google" in meetingLink!! -> "Join Meet"
            "teams" in meetingLink!! -> "Join Teams"
            else -> "Join"
        }

    private val zone: ZoneId get() = if (allDay) ZoneOffset.UTC else ZoneId.systemDefault()

    fun startDate(): LocalDate = Instant.ofEpochMilli(begin).atZone(zone).toLocalDate()

    /** Every date this event touches, so multi-day events show on each day (capped at 31). */
    fun dates(): List<LocalDate> {
        val first = startDate()
        val lastMillis = if (end > begin) end - 1 else begin
        val last = Instant.ofEpochMilli(lastMillis).atZone(zone).toLocalDate()
        val result = mutableListOf<LocalDate>()
        var d = first
        while (!d.isAfter(last) && result.size < 31) {
            result += d
            d = d.plusDays(1)
        }
        return result
    }
}

private val meetingRegex = Regex(
    """https?://[^\s<>"]*(zoom\.us|meet\.google\.com|teams\.microsoft\.com|teams\.live\.com)[^\s<>"]*""",
    RegexOption.IGNORE_CASE,
)

fun findMeetingLink(text: String): String? = meetingRegex.find(text)?.value?.trimEnd('.', ',', ')')

// ---------- Reading ----------

object PhoneCalendarReader {

    fun calendars(context: Context): List<PhoneCalendar> {
        val columns = arrayOf(
            Calendars._ID,
            Calendars.CALENDAR_DISPLAY_NAME,
            Calendars.ACCOUNT_NAME,
            Calendars.CALENDAR_COLOR,
            Calendars.CALENDAR_ACCESS_LEVEL,
        )
        val result = mutableListOf<PhoneCalendar>()
        context.contentResolver.query(Calendars.CONTENT_URI, columns, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                result += PhoneCalendar(
                    id = c.getLong(0),
                    name = c.getString(1) ?: "Calendar",
                    account = c.getString(2) ?: "",
                    color = c.getInt(3),
                    canWrite = c.getInt(4) >= Calendars.CAL_ACCESS_CONTRIBUTOR,
                )
            }
        }
        return result
    }

    fun events(
        context: Context, fromMillis: Long, toMillis: Long,
        selection: String? = null, selectionArgs: Array<String>? = null,
    ): List<CalendarEvent> {
        val uri = Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, fromMillis)
            ContentUris.appendId(it, toMillis)
        }.build()
        val columns = arrayOf(
            Instances.EVENT_ID,
            Instances.TITLE,
            Instances.BEGIN,
            Instances.END,
            Instances.ALL_DAY,
            Instances.CALENDAR_ID,
            Instances.DISPLAY_COLOR,
            Instances.EVENT_LOCATION,
            Instances.DESCRIPTION,
            Instances.RRULE,
        )
        val result = mutableListOf<CalendarEvent>()
        context.contentResolver.query(uri, columns, selection, selectionArgs, "${Instances.BEGIN} ASC")?.use { c ->
            while (c.moveToNext()) {
                result += CalendarEvent(
                    eventId = c.getLong(0),
                    title = c.getString(1)?.takeIf { it.isNotBlank() } ?: "(No title)",
                    begin = c.getLong(2),
                    end = c.getLong(3),
                    allDay = c.getInt(4) == 1,
                    calendarId = c.getLong(5),
                    color = c.getInt(6),
                    location = c.getString(7) ?: "",
                    description = c.getString(8) ?: "",
                    isRepeating = !c.getString(9).isNullOrBlank(),
                )
            }
        }
        return result
    }
}

// ---------- Writing (changes sync back to Google, Outlook, etc. automatically) ----------

object PhoneCalendarWriter {

    /**
     * One-off events store an end time. Repeating events store a repeat rule plus a length
     * instead (that's how Android, Google and Outlook expect them).
     */
    private fun details(
        title: String, startMillis: Long, endMillis: Long, allDay: Boolean, location: String, rrule: String? = null,
    ) = ContentValues().apply {
        put(Events.TITLE, title.trim())
        put(Events.DTSTART, startMillis)
        put(Events.ALL_DAY, if (allDay) 1 else 0)
        put(Events.EVENT_TIMEZONE, if (allDay) "UTC" else ZoneId.systemDefault().id)
        put(Events.EVENT_LOCATION, location.trim())
        if (rrule == null) {
            put(Events.DTEND, endMillis)
        } else {
            val seconds = ((endMillis - startMillis) / 1000).coerceAtLeast(60)
            putNull(Events.DTEND)
            put(Events.RRULE, rrule)
            put(Events.DURATION, if (allDay) "P${(seconds / 86400).coerceAtLeast(1)}D" else "P${seconds}S")
        }
    }

    fun addEvent(
        context: Context,
        calendarId: Long,
        title: String,
        startMillis: Long,
        endMillis: Long,
        allDay: Boolean,
        location: String,
        rrule: String? = null,
    ): Long? {
        val values = details(title, startMillis, endMillis, allDay, location, rrule).apply {
            put(Events.CALENDAR_ID, calendarId)
        }
        return context.contentResolver.insert(Events.CONTENT_URI, values)?.let { ContentUris.parseId(it) }
    }

    /** Changes a one-off event (and can turn it into a repeating one). */
    fun updateEvent(
        context: Context,
        eventId: Long,
        title: String,
        startMillis: Long,
        endMillis: Long,
        allDay: Boolean,
        location: String,
        rrule: String? = null,
    ): Boolean {
        val uri = ContentUris.withAppendedId(Events.CONTENT_URI, eventId)
        return context.contentResolver.update(uri, details(title, startMillis, endMillis, allDay, location, rrule), null, null) > 0
    }

    /** Changes just one occurrence of a repeating event, leaving the rest of the series alone. */
    fun updateOneOccurrence(
        context: Context,
        eventId: Long,
        occurrenceBegin: Long,
        title: String,
        startMillis: Long,
        endMillis: Long,
        allDay: Boolean,
        location: String,
    ): Boolean {
        val values = details(title, startMillis, endMillis, allDay, location).apply {
            put(Events.ORIGINAL_INSTANCE_TIME, occurrenceBegin)
        }
        val uri = Uri.withAppendedPath(Events.CONTENT_EXCEPTION_URI, eventId.toString())
        return context.contentResolver.insert(uri, values) != null
    }

    /** Deletes the event, or the whole series if it repeats. */
    fun deleteEvent(context: Context, eventId: Long): Boolean =
        context.contentResolver.delete(ContentUris.withAppendedId(Events.CONTENT_URI, eventId), null, null) > 0

    /** Cancels just one occurrence of a repeating event. */
    fun deleteOneOccurrence(context: Context, eventId: Long, occurrenceBegin: Long): Boolean {
        val values = ContentValues().apply {
            put(Events.ORIGINAL_INSTANCE_TIME, occurrenceBegin)
            put(Events.STATUS, Events.STATUS_CANCELED)
        }
        val uri = Uri.withAppendedPath(Events.CONTENT_EXCEPTION_URI, eventId.toString())
        return context.contentResolver.insert(uri, values) != null
    }
}

// ---------- Conflicts ----------

/**
 * For each timed event, the other events it overlaps with. All-day events are ignored,
 * and the same meeting showing up in two calendars (same title and time) isn't a clash.
 */
fun findConflicts(events: List<CalendarEvent>): Map<CalendarEvent, List<CalendarEvent>> {
    val timed = events.filter { !it.allDay && it.end > it.begin }.sortedBy { it.begin }
    val result = mutableMapOf<CalendarEvent, MutableList<CalendarEvent>>()
    for (i in timed.indices) {
        val a = timed[i]
        var j = i + 1
        while (j < timed.size && timed[j].begin < a.end) {
            val b = timed[j]
            val sameMeeting = a.title == b.title && a.begin == b.begin && a.end == b.end
            if (!sameMeeting && a.eventId != b.eventId) {
                result.getOrPut(a) { mutableListOf() } += b
                result.getOrPut(b) { mutableListOf() } += a
            }
            j++
        }
    }
    return result
}

// ---------- Saved settings ----------

fun hiddenCalendars(context: Context): Set<String> =
    context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        .getStringSet("hidden", emptySet())?.toSet() ?: emptySet()
