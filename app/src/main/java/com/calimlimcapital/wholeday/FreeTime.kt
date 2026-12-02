package com.calimlimcapital.wholeday

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** A busy stretch of time, as local date-times. */
data class Busy(val start: LocalDateTime, val end: LocalDateTime)

/**
 * Open slots of [length] across all the given busy times, looking [days] days ahead from [now],
 * only between [dayStart] and [dayEnd]. At most [perDay] suggestions a day, [max] in total.
 */
fun findFreeSlots(
    busy: List<Busy>,
    now: LocalDateTime,
    length: Duration,
    days: Int = 7,
    dayStart: LocalTime = LocalTime.of(8, 0),
    dayEnd: LocalTime = LocalTime.of(20, 0),
    perDay: Int = 3,
    max: Int = 15,
): List<LocalDateTime> {
    val result = mutableListOf<LocalDateTime>()
    val sorted = busy.sortedBy { it.start }
    for (offset in 0 until days) {
        val date = now.toLocalDate().plusDays(offset.toLong())
        var cursor = date.atTime(dayStart)
        if (cursor.isBefore(now)) cursor = roundUp(now)
        val closing = date.atTime(dayEnd)
        var found = 0
        while (!cursor.plus(length).isAfter(closing) && found < perDay && result.size < max) {
            val end = cursor.plus(length)
            val clash = sorted.firstOrNull { it.start.isBefore(end) && it.end.isAfter(cursor) }
            if (clash == null) {
                result += cursor
                found++
                cursor = end // Next suggestion starts after this one.
            } else {
                cursor = roundUp(clash.end)
            }
        }
    }
    return result
}

/** The next quarter hour at or after [t]. */
private fun roundUp(t: LocalDateTime): LocalDateTime {
    val base = t.withSecond(0).withNano(0)
    val extra = (15 - base.minute % 15) % 15
    val rounded = base.plusMinutes(extra.toLong())
    return if (rounded.isBefore(t)) rounded.plusMinutes(15) else rounded
}

private val slotDay = DateTimeFormatter.ofPattern("EEE, MMM d")
private val slotTime = DateTimeFormatter.ofPattern("h:mm a")

/** Lists free times across every shown calendar; tapping one fills in the event's start. */
@Composable
fun FreeTimeDialog(length: Duration, hidden: Set<String>, onDismiss: () -> Unit, onPick: (LocalDateTime) -> Unit) {
    val context = LocalContext.current
    var slots by remember { mutableStateOf<List<LocalDateTime>?>(null) }

    LaunchedEffect(length) {
        val zone = ZoneId.systemDefault()
        val now = LocalDateTime.now(zone)
        val from = now.toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        val to = now.toLocalDate().plusDays(8).atStartOfDay(zone).toInstant().toEpochMilli()
        slots = withContext(Dispatchers.IO) {
            val busy = PhoneCalendarReader.events(context, from, to)
                .filter { !it.allDay && it.calendarId.toString() !in hidden }
                .map {
                    Busy(
                        LocalDateTime.ofInstant(Instant.ofEpochMilli(it.begin), zone),
                        LocalDateTime.ofInstant(Instant.ofEpochMilli(it.end), zone),
                    )
                }
            findFreeSlots(busy, now, length)
        }
    }

    val minutes = length.toMinutes()
    val lengthText = if (minutes % 60 == 0L) "${minutes / 60} hr" else if (minutes > 60) "${minutes / 60} hr ${minutes % 60} min" else "$minutes min"

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Free times") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Open $lengthText slots in the next 7 days, 8 AM to 8 PM, across your shown calendars.", color = Grey, fontSize = 14.sp)
                val list = slots
                when {
                    list == null -> Text("Looking…")
                    list.isEmpty() -> Text("No free slot that long this week. Try a shorter event.")
                    else -> LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        items(list) { slot ->
                            Text(
                                "${slot.format(slotDay)}  ·  ${slot.format(slotTime)} – ${slot.plus(length).format(slotTime)}",
                                modifier = Modifier.fillMaxWidth().clickable { onPick(slot) }.padding(vertical = 14.dp),
                            )
                            HorizontalDivider()
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
