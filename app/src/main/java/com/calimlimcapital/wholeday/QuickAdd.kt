package com.calimlimcapital.wholeday

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.Month
import java.time.temporal.TemporalAdjusters

/**
 * What Quick add understood from a sentence like "Lunch with Sam Friday 1pm for 90 min".
 * Anything it couldn't find is null, so the form keeps its current value for that field.
 */
data class QuickAddResult(
    val title: String,
    val date: LocalDate? = null,
    val start: LocalTime? = null,
    val end: LocalTime? = null,
    val minutes: Int? = null,
    val allDay: Boolean = false,
)

private val dayNames = mapOf(
    "mon" to DayOfWeek.MONDAY, "monday" to DayOfWeek.MONDAY,
    "tue" to DayOfWeek.TUESDAY, "tues" to DayOfWeek.TUESDAY, "tuesday" to DayOfWeek.TUESDAY,
    "wed" to DayOfWeek.WEDNESDAY, "weds" to DayOfWeek.WEDNESDAY, "wednesday" to DayOfWeek.WEDNESDAY,
    "thu" to DayOfWeek.THURSDAY, "thur" to DayOfWeek.THURSDAY, "thurs" to DayOfWeek.THURSDAY, "thursday" to DayOfWeek.THURSDAY,
    "fri" to DayOfWeek.FRIDAY, "friday" to DayOfWeek.FRIDAY,
    "sat" to DayOfWeek.SATURDAY, "saturday" to DayOfWeek.SATURDAY,
    "sun" to DayOfWeek.SUNDAY, "sunday" to DayOfWeek.SUNDAY,
)

private val monthNames = mapOf(
    "jan" to Month.JANUARY, "january" to Month.JANUARY, "feb" to Month.FEBRUARY, "february" to Month.FEBRUARY,
    "mar" to Month.MARCH, "march" to Month.MARCH, "apr" to Month.APRIL, "april" to Month.APRIL,
    "may" to Month.MAY, "jun" to Month.JUNE, "june" to Month.JUNE, "jul" to Month.JULY, "july" to Month.JULY,
    "aug" to Month.AUGUST, "august" to Month.AUGUST, "sep" to Month.SEPTEMBER, "sept" to Month.SEPTEMBER,
    "september" to Month.SEPTEMBER, "oct" to Month.OCTOBER, "october" to Month.OCTOBER,
    "nov" to Month.NOVEMBER, "november" to Month.NOVEMBER, "dec" to Month.DECEMBER, "december" to Month.DECEMBER,
)

private const val DAY = "(mon|monday|tue|tues|tuesday|wed|weds|wednesday|thu|thur|thurs|thursday|fri|friday|sat|saturday|sun|sunday)"
private const val MONTH = "(jan|january|feb|february|mar|march|apr|april|may|jun|june|jul|july|aug|august|sep|sept|september|oct|october|nov|november|dec|december)"
private const val TIME = """(\d{1,2})(?::(\d{2}))?\s*(am|pm|a\.m\.|p\.m\.)?"""

private fun rx(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)

private val reRange = rx("""\b(?:from\s+)?$TIME\s*(?:-|–|to|until|till)\s*$TIME\b""")
private val reAt = rx("""\b(?:at\s+)?$TIME\b""")
private val reNoon = rx("""\b(?:at\s+)?(noon|midday|midnight)\b""")
private val reFor = rx("""\bfor\s+(an?|\d+(?:\.\d+)?)\s*(hours?|hrs?|h|minutes?|mins?|m)\b""")
private val reAllDay = rx("""\ball[\s-]?day\b""")
private val reToday = rx("""\b(today|tonight|this evening)\b""")
private val reTomorrow = rx("""\b(tomorrow|tmrw|tmr)\b""")
private val reWeekday = rx("""\b(?:on\s+)?(next\s+|this\s+)?$DAY\b""")
private val reMonthDay = rx("""\b(?:on\s+)?$MONTH\.?\s+(\d{1,2})(?:st|nd|rd|th)?(?:,?\s*(\d{4}))?\b""")
private val reDayMonth = rx("""\b(?:on\s+)?(\d{1,2})(?:st|nd|rd|th)?\s+(?:of\s+)?$MONTH\b""")
private val reNumericDate = rx("""\b(?:on\s+)?(\d{1,2})/(\d{1,2})(?:/(\d{2,4}))?\b""")
private val reIsoDate = rx("""\b(\d{4})-(\d{2})-(\d{2})\b""")

/** Turns "1", "1:30", "pm" into a time. A bare hour with no am/pm: 1–7 means afternoon. */
private fun toTime(hourText: String, minuteText: String?, ampm: String?, assumePm: Boolean = true): LocalTime? {
    var hour = hourText.toIntOrNull() ?: return null
    val minute = minuteText?.toIntOrNull() ?: 0
    if (hour > 23 || minute > 59) return null
    val marker = ampm?.lowercase()?.replace(".", "")
    when {
        marker == "pm" && hour < 12 -> hour += 12
        marker == "am" && hour == 12 -> hour = 0
        marker == null && assumePm && hour in 1..7 -> hour += 12
    }
    return LocalTime.of(hour, minute)
}

private fun upcoming(today: LocalDate, month: Month, day: Int, year: Int?): LocalDate? {
    return runCatching {
        if (year != null) return LocalDate.of(year, month, day)
        val thisYear = LocalDate.of(today.year, month, day)
        if (thisYear.isBefore(today)) thisYear.plusYears(1) else thisYear
    }.getOrNull()
}

fun parseQuickAdd(input: String, today: LocalDate = LocalDate.now()): QuickAddResult {
    var text = " ${input.trim()} "
    var date: LocalDate? = null
    var start: LocalTime? = null
    var end: LocalTime? = null
    var minutes: Int? = null
    var allDay = false

    fun cut(match: MatchResult) {
        text = text.removeRange(match.range).let { " $it " }
    }

    reAllDay.find(text)?.let { allDay = true; cut(it) }

    reFor.find(text)?.let { m ->
        val amount = m.groupValues[1].lowercase().let { if (it == "a" || it == "an") 1.0 else it.toDoubleOrNull() ?: 1.0 }
        val unit = m.groupValues[2].lowercase()
        minutes = if (unit.startsWith("h")) (amount * 60).toInt() else amount.toInt()
        cut(m)
    }

    // Dates
    reIsoDate.find(text)?.let { m ->
        date = runCatching { LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) }.getOrNull()
        if (date != null) cut(m)
    }
    if (date == null) reMonthDay.find(text)?.let { m ->
        date = upcoming(today, monthNames.getValue(m.groupValues[1].lowercase()), m.groupValues[2].toInt(), m.groupValues[3].toIntOrNull())
        if (date != null) cut(m)
    }
    if (date == null) reDayMonth.find(text)?.let { m ->
        date = upcoming(today, monthNames.getValue(m.groupValues[2].lowercase()), m.groupValues[1].toInt(), null)
        if (date != null) cut(m)
    }
    if (date == null) reNumericDate.find(text)?.let { m ->
        // Month/day, as written in Canada and the US.
        val month = m.groupValues[1].toInt()
        val day = m.groupValues[2].toInt()
        val year = m.groupValues[3].toIntOrNull()?.let { if (it < 100) 2000 + it else it }
        if (month in 1..12) {
            date = upcoming(today, Month.of(month), day, year)
            if (date != null) cut(m)
        }
    }
    if (date == null) reToday.find(text)?.let { m ->
        date = today
        if (m.groupValues[1].lowercase() != "today" && start == null) start = LocalTime.of(19, 0)
        cut(m)
    }
    if (date == null) reTomorrow.find(text)?.let { date = today.plusDays(1); cut(it) }
    if (date == null) reWeekday.find(text)?.let { m ->
        val dow = dayNames.getValue(m.groupValues[2].lowercase())
        var d = today.with(TemporalAdjusters.nextOrSame(dow))
        if (m.groupValues[1].trim().lowercase() == "next") {
            // "next Friday" = the Friday of next week (Mon–Sun weeks).
            val endOfThisWeek = today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
            if (!d.isAfter(endOfThisWeek)) d = d.plusWeeks(1)
        }
        date = d
        cut(m)
    }

    // Times
    reRange.find(text)?.let { m ->
        val g = m.groupValues
        // "1-3pm": the am/pm written once applies to both ends.
        val endMarker = g[6].ifBlank { null }
        val startMarker = g[3].ifBlank { null } ?: endMarker
        val s = toTime(g[1], g[2].ifBlank { null }, startMarker)
        val e = toTime(g[4], g[5].ifBlank { null }, endMarker)
        if (s != null && e != null) { start = s; end = e; cut(m) } // An end before the start means it runs past midnight.
    }
    if (start == null) reNoon.find(text)?.let { m ->
        start = if (m.groupValues[1].lowercase() == "midnight") LocalTime.MIDNIGHT else LocalTime.NOON
        cut(m)
    }
    if (start == null) {
        // Only take a bare number as a time if it has am/pm, a colon, or "at" in front.
        reAt.findAll(text).firstOrNull { m ->
            m.value.trim().lowercase().startsWith("at") || m.groupValues[2].isNotBlank() || m.groupValues[3].isNotBlank()
        }?.let { m ->
            toTime(m.groupValues[1], m.groupValues[2].ifBlank { null }, m.groupValues[3].ifBlank { null })?.let { start = it; cut(m) }
        }
    }

    val title = text.replace(Regex("\\s+"), " ").trim()
        .replace(Regex("(?i)\\s+(on|at|from|for|by)$"), "")
        .replace(Regex("(?i)^(on|at)\\s+"), "")
        .trim()
    return QuickAddResult(title = title, date = date, start = start, end = end, minutes = minutes, allDay = allDay)
}
