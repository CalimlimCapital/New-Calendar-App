package com.calimlimcapital.wholeday

import android.provider.CalendarContract.Instances
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

private val resultDay = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy")
private val resultTime = DateTimeFormatter.ofPattern("h:mm a")

/** Search every shown calendar, a year back and a year ahead, by name or place. */
@Composable
fun SearchScreen(hidden: Set<String>, onClose: () -> Unit, onEdit: (CalendarEvent) -> Unit) {
    val context = LocalContext.current
    BackHandler(onBack = onClose)
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<CalendarEvent>?>(null) }
    var calendars by remember { mutableStateOf<List<PhoneCalendar>>(emptyList()) }
    var selected by remember { mutableStateOf<CalendarEvent?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }
    val focus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        calendars = withContext(Dispatchers.IO) { PhoneCalendarReader.calendars(context) }
        runCatching { focus.requestFocus() }
    }

    LaunchedEffect(query, reloadKey) {
        val text = query.trim()
        if (text.length < 2) { results = null; return@LaunchedEffect }
        delay(250) // Wait for a pause in typing.
        val now = System.currentTimeMillis()
        val year = 365L * 86_400_000L
        val like = "%" + text.replace("%", "").replace("_", "") + "%"
        results = withContext(Dispatchers.IO) {
            PhoneCalendarReader.events(
                context, now - year, now + year,
                "(${Instances.TITLE} LIKE ? OR ${Instances.EVENT_LOCATION} LIKE ?)", arrayOf(like, like),
            ).filter { it.calendarId.toString() !in hidden }
        }
    }

    val calendarsById = calendars.associateBy { it.id }
    val now = System.currentTimeMillis()
    val (upcoming, past) = results.orEmpty().partition { it.end >= now }

    Scaffold { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp, bottom = 8.dp)) {
                OutlinedTextField(
                    value = query, onValueChange = { query = it },
                    placeholder = { Text("Search events") }, singleLine = true,
                    modifier = Modifier.weight(1f).focusRequester(focus),
                )
                TextButton(onClick = onClose) { Text("Done") }
            }
            LazyColumn(
                contentPadding = PaddingValues(bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (results != null && results!!.isEmpty()) {
                    item { Text("No events match \"${query.trim()}\".", color = Grey) }
                }
                if (upcoming.isNotEmpty()) {
                    item { Text("UPCOMING", fontSize = 12.sp, color = Grey, modifier = Modifier.padding(top = 8.dp)) }
                    items(upcoming) { ev -> ResultRow(ev, calendarsById[ev.calendarId]?.name ?: "") { selected = ev } }
                }
                if (past.isNotEmpty()) {
                    item { Text("PAST", fontSize = 12.sp, color = Grey, modifier = Modifier.padding(top = 16.dp)) }
                    items(past.reversed()) { ev -> ResultRow(ev, calendarsById[ev.calendarId]?.name ?: "") { selected = ev } }
                }
            }
        }
    }

    selected?.let { ev ->
        EventDetails(
            ev = ev,
            calendar = calendarsById[ev.calendarId],
            clashesWith = emptyList(),
            onClose = { selected = null },
            onEdit = { selected = null; onEdit(ev) },
            onDeleted = { selected = null; reloadKey++ },
        )
    }
}

@Composable
private fun ResultRow(ev: CalendarEvent, calendarName: String, onClick: () -> Unit) {
    val zone = if (ev.allDay) ZoneOffset.UTC else ZoneId.systemDefault()
    val start = Instant.ofEpochMilli(ev.begin).atZone(zone)
    val whenText = start.format(resultDay) + if (ev.allDay) " · All day" else " · " + start.format(resultTime)
    androidx.compose.material3.Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            ColorDot(ev.color, 10)
            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                Text(ev.title)
                Text("$whenText · $calendarName", fontSize = 12.sp, color = Grey)
            }
        }
    }
}
