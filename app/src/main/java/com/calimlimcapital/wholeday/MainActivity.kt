package com.calimlimcapital.wholeday

import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateFormat
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

private val Blue = Color(0xFF1D4ED8)
private val Red = Color(0xFFB91C1C)
private val Grey = Color(0xFF475569)
private const val DAYS_SHOWN = 14L

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Blue)) {
                App()
            }
        }
    }
}

private fun Context.has(permission: String) =
    checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

@Composable
fun App() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("settings", Context.MODE_PRIVATE) }

    var hasAccess by remember { mutableStateOf(context.has(Manifest.permission.READ_CALENDAR)) }
    var wasDenied by remember { mutableStateOf(false) }
    var setupDone by remember { mutableStateOf(prefs.getBoolean("setupDone", false)) }
    var hidden by remember { mutableStateOf(hiddenCalendars(context)) }
    var adding by remember { mutableStateOf(false) }
    var reloadKey by remember { mutableIntStateOf(0) }

    // Android's own pop-up. Reading and changing calendars are one permission group, so it's one "Allow".
    val askForAccess = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        hasAccess = results[Manifest.permission.READ_CALENDAR] == true
        wasDenied = !hasAccess
    }
    val calendarPermissions = arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)

    // People who installed draft 1 only gave read access; Android grants the rest without a new pop-up.
    LaunchedEffect(hasAccess) {
        if (hasAccess && !context.has(Manifest.permission.WRITE_CALENDAR)) askForAccess.launch(calendarPermissions)
    }

    val askForNotifications = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { ConflictCheckWorker.schedule(context) }

    val toggle: (Long) -> Unit = { id ->
        val key = id.toString()
        hidden = if (key in hidden) hidden - key else hidden + key
        prefs.edit().putStringSet("hidden", hidden).apply()
    }

    when {
        !hasAccess -> WelcomeScreen(wasDenied) { askForAccess.launch(calendarPermissions) }

        !setupDone -> FoundScreen(hidden, toggle) {
            setupDone = true
            prefs.edit().putBoolean("setupDone", true).apply()
            // Ask once whether we may send the morning clash alert.
            if (Build.VERSION.SDK_INT >= 33 && !context.has(Manifest.permission.POST_NOTIFICATIONS) &&
                !prefs.getBoolean("askedNotifications", false)
            ) {
                prefs.edit().putBoolean("askedNotifications", true).apply()
                askForNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                ConflictCheckWorker.schedule(context)
            }
        }

        adding -> AddEventScreen(
            hidden = hidden,
            onCancel = { adding = false },
            onSaved = { adding = false; reloadKey++ },
        )

        else -> CalendarScreen(
            hidden = hidden,
            reloadKey = reloadKey,
            onToggle = toggle,
            onAdd = { adding = true },
            onManageCalendars = {
                setupDone = false
                prefs.edit().putBoolean("setupDone", false).apply()
            },
            onChanged = { reloadKey++ },
        )
    }
}

// ---------- Screen 1: Welcome ----------

@Composable
fun WelcomeScreen(wasDenied: Boolean, onStart: () -> Unit) {
    Scaffold { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(28.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Spacer(Modifier.height(32.dp))
                Text("Wholeday Calendar", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Blue)
                Text("All your calendars.\nOne tap.", fontSize = 36.sp, fontWeight = FontWeight.Bold, lineHeight = 40.sp)
                Text(
                    "Gmail, Outlook, work and family calendars in one place. " +
                        "No extra sign-ins: we use the accounts already on your phone.",
                    fontSize = 17.sp,
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (wasDenied) {
                    Text(
                        "We need calendar access to show your events. Tap below to try again, " +
                            "or allow it in your phone's Settings > Apps.",
                        color = Color(0xFF9A3412),
                    )
                }
                Button(onClick = onStart, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                    Text("Get started", fontSize = 17.sp)
                }
                Text("Your events stay on your phone.", modifier = Modifier.align(Alignment.CenterHorizontally))
            }
        }
    }
}

// ---------- Screen 2: Calendars we found ----------

@Composable
fun FoundScreen(hidden: Set<String>, onToggle: (Long) -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    var calendars by remember { mutableStateOf<List<PhoneCalendar>?>(null) }
    var reloadCount by remember { mutableIntStateOf(0) }

    LaunchedEffect(reloadCount) {
        calendars = withContext(Dispatchers.IO) { PhoneCalendarReader.calendars(context) }
    }

    Scaffold { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            val list = calendars
            Text(
                when {
                    list == null -> "Looking for your calendars…"
                    list.isEmpty() -> "No calendars on this phone yet"
                    else -> "We found ${list.size} calendars on your phone"
                },
                fontSize = 28.sp, fontWeight = FontWeight.Bold, lineHeight = 32.sp,
            )
            Text("Untick any you'd rather hide. You can change this later.")

            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(list ?: emptyList(), key = { it.id }) { cal ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onToggle(cal.id) }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ColorDot(cal.color, 14)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(cal.name, fontWeight = FontWeight.SemiBold)
                            Text(cal.account, fontSize = 13.sp, color = Grey)
                        }
                        Checkbox(checked = cal.id.toString() !in hidden, onCheckedChange = { onToggle(cal.id) })
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Missing one?")
                TextButton(onClick = { context.startActivity(Intent(Settings.ACTION_ADD_ACCOUNT)) }) {
                    Text("Add an account")
                }
                TextButton(onClick = { reloadCount++ }) { Text("Check again") }
            }
            Button(onClick = onDone, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                Text("Show my calendar", fontSize = 17.sp)
            }
        }
    }
}

// ---------- Screen 3: One combined calendar ----------

private val dayHeader = DateTimeFormatter.ofPattern("EEEE, MMM d")
private val timeFormat = DateTimeFormatter.ofPattern("h:mm a")

private fun formatTime(millis: Long) = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(timeFormat)

@Composable
fun CalendarScreen(
    hidden: Set<String>,
    reloadKey: Int,
    onToggle: (Long) -> Unit,
    onAdd: () -> Unit,
    onManageCalendars: () -> Unit,
    onChanged: () -> Unit,
) {
    val context = LocalContext.current
    var calendars by remember { mutableStateOf<List<PhoneCalendar>>(emptyList()) }
    var events by remember { mutableStateOf<List<CalendarEvent>?>(null) }
    var selected by remember { mutableStateOf<CalendarEvent?>(null) }

    LaunchedEffect(reloadKey) {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val start = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = today.plusDays(DAYS_SHOWN).atStartOfDay(zone).toInstant().toEpochMilli()
        val (foundCalendars, foundEvents) = withContext(Dispatchers.IO) {
            PhoneCalendarReader.calendars(context) to PhoneCalendarReader.events(context, start, end)
        }
        calendars = foundCalendars
        events = foundEvents
    }

    val calendarsById = calendars.associateBy { it.id }
    val shown = events.orEmpty().filter { it.calendarId.toString() !in hidden }
    val conflicts = findConflicts(shown)
    val today = LocalDate.now()
    val lastDay = today.plusDays(DAYS_SHOWN - 1)
    val byDay = shown
        .flatMap { ev -> ev.dates().map { it to ev } }
        .filter { (day, _) -> !day.isBefore(today) && !day.isAfter(lastDay) }
        .groupBy({ it.first }, { it.second })
        .toSortedMap()
    val clashCount = conflicts.size / 2 + conflicts.size % 2

    Scaffold(
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = onAdd, containerColor = Blue, contentColor = Color.White) {
                Text("+  Add event", fontWeight = FontWeight.SemiBold)
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Next 2 weeks", fontSize = 28.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    TextButton(onClick = onManageCalendars) { Text("Calendars") }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(calendars, key = { it.id }) { cal ->
                        FilterChip(
                            selected = cal.id.toString() !in hidden,
                            onClick = { onToggle(cal.id) },
                            label = { Text(cal.name) },
                            leadingIcon = { ColorDot(cal.color, 10) },
                        )
                    }
                }
                if (clashCount > 0) {
                    Text(
                        if (clashCount == 1) "1 clash coming up. It's marked in red."
                        else "$clashCount clashes coming up. They're marked in red.",
                        color = Red, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFFFEF2F2), RoundedCornerShape(10.dp))
                            .padding(12.dp),
                    )
                }
            }
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (events != null && byDay.isEmpty()) {
                    item { Text("Nothing in the next 2 weeks. Tap Add event to plan something.", color = Grey) }
                }
                byDay.forEach { (day, dayEvents) ->
                    item(key = "header-$day") {
                        Text(
                            if (day == today) "TODAY" else day.format(dayHeader).uppercase(),
                            fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Grey,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                    }
                    items(dayEvents) { ev ->
                        EventCard(
                            ev = ev,
                            day = day,
                            calendarName = calendarsById[ev.calendarId]?.name ?: "",
                            clashesWith = conflicts[ev].orEmpty(),
                            onClick = { selected = ev },
                        )
                    }
                }
            }
        }
    }

    selected?.let { ev ->
        EventDetails(
            ev = ev,
            calendar = calendarsById[ev.calendarId],
            clashesWith = conflicts[ev].orEmpty(),
            onClose = { selected = null },
            onDeleted = { selected = null; onChanged() },
        )
    }
}

@Composable
fun EventCard(
    ev: CalendarEvent,
    day: LocalDate,
    calendarName: String,
    clashesWith: List<CalendarEvent>,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val clash = clashesWith.isNotEmpty()
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(
            Modifier
                .background(if (clash) Color(0xFFFEF2F2) else Color.Transparent)
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                when {
                    ev.allDay -> "All day"
                    day != ev.startDate() -> "Ongoing"
                    else -> formatTime(ev.begin)
                },
                modifier = Modifier.width(76.dp), fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
                color = if (clash) Red else Color.Unspecified,
            )
            ColorDot(ev.color, 10)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(ev.title, fontWeight = FontWeight.SemiBold)
                Text(calendarName, fontSize = 12.sp, color = Grey)
                if (clash) {
                    Text("Clashes with ${clashesWith.first().title}", fontSize = 12.sp, color = Red, fontWeight = FontWeight.SemiBold)
                }
            }
            ev.meetingLink?.let { link ->
                TextButton(onClick = { openLink(context, link) }) { Text(ev.meetingLabel) }
            }
        }
    }
}

private fun openLink(context: Context, link: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)))
    } catch (e: Exception) {
        Toast.makeText(context, "Couldn't open the meeting link.", Toast.LENGTH_SHORT).show()
    }
}

// ---------- Event details and deleting ----------

@Composable
fun EventDetails(
    ev: CalendarEvent,
    calendar: PhoneCalendar?,
    clashesWith: List<CalendarEvent>,
    onClose: () -> Unit,
    onDeleted: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirming by remember { mutableStateOf(false) }

    fun delete(justThisOne: Boolean) {
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                if (justThisOne) PhoneCalendarWriter.deleteOneOccurrence(context, ev.eventId, ev.begin)
                else PhoneCalendarWriter.deleteEvent(context, ev.eventId)
            }
            Toast.makeText(context, if (ok) "Event deleted" else "Couldn't delete this event", Toast.LENGTH_SHORT).show()
            onDeleted()
        }
    }

    if (confirming) {
        val account = calendar?.account?.takeIf { it.isNotBlank() } ?: "its original calendar"
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Delete this event?") },
            text = {
                Text(
                    "\"${ev.title}\" will also be removed from $account. " +
                        if (ev.isRepeating) "It repeats: delete just this one, or every time it happens?" else "This can't be undone."
                )
            },
            confirmButton = {
                if (ev.isRepeating) {
                    Column(horizontalAlignment = Alignment.End) {
                        TextButton(onClick = { delete(justThisOne = true) }) { Text("Just this one", color = Red) }
                        TextButton(onClick = { delete(justThisOne = false) }) { Text("Every time", color = Red) }
                    }
                } else {
                    TextButton(onClick = { delete(justThisOne = false) }) { Text("Delete", color = Red) }
                }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("Keep it") } },
        )
        return
    }

    val whenText = when {
        ev.allDay -> ev.startDate().format(dayHeader) + " · All day"
        else -> Instant.ofEpochMilli(ev.begin).atZone(ZoneId.systemDefault()).format(dayHeader) +
            " · " + formatTime(ev.begin) + " – " + formatTime(ev.end)
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(ev.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(whenText)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ColorDot(ev.color, 10)
                    Spacer(Modifier.width(8.dp))
                    Text(listOfNotNull(calendar?.name, calendar?.account).joinToString(" · "), color = Grey)
                }
                if (ev.location.isNotBlank() && ev.location != ev.meetingLink) Text(ev.location, color = Grey)
                clashesWith.forEach { other ->
                    Text(
                        "Clashes with ${other.title} (${formatTime(other.begin)} – ${formatTime(other.end)})",
                        color = Red, fontWeight = FontWeight.SemiBold,
                    )
                }
                if (calendar?.canWrite == true) {
                    TextButton(onClick = { confirming = true }, contentPadding = PaddingValues(0.dp)) {
                        Text("Delete event", color = Red)
                    }
                } else {
                    Text("This calendar is read-only, so the event can't be deleted here.", fontSize = 12.sp, color = Grey)
                }
            }
        },
        confirmButton = {
            ev.meetingLink?.let { link ->
                Button(onClick = { openLink(context, link) }) { Text(ev.meetingLabel) }
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Close") } },
    )
}

// ---------- Screen 4: Add an event ----------

private val dateButtonFormat = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy")
private val timeButtonFormat = DateTimeFormatter.ofPattern("h:mm a")

@Composable
fun AddEventScreen(hidden: Set<String>, onCancel: () -> Unit, onSaved: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    BackHandler(onBack = onCancel)

    var writable by remember { mutableStateOf<List<PhoneCalendar>>(emptyList()) }
    var calendarId by remember { mutableStateOf<Long?>(null) }
    var title by remember { mutableStateOf("") }
    var allDay by remember { mutableStateOf(false) }
    var date by remember { mutableStateOf(LocalDate.now()) }
    val nextHour = LocalTime.now().withMinute(0).withSecond(0).withNano(0).plusHours(1)
    var startTime by remember { mutableStateOf(nextHour) }
    var endTime by remember { mutableStateOf(nextHour.plusHours(1)) }
    var link by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var clashWarning by remember { mutableStateOf<List<CalendarEvent>?>(null) }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val all = withContext(Dispatchers.IO) { PhoneCalendarReader.calendars(context) }.filter { it.canWrite }
        val visibleFirst = all.sortedBy { it.id.toString() in hidden }
        writable = visibleFirst
        calendarId = visibleFirst.firstOrNull()?.id
    }

    fun millisRange(): Pair<Long, Long> {
        return if (allDay) {
            date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() to
                date.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        } else {
            val zone = ZoneId.systemDefault()
            date.atTime(startTime).atZone(zone).toInstant().toEpochMilli() to
                date.atTime(endTime).atZone(zone).toInstant().toEpochMilli()
        }
    }

    fun save() {
        val (start, end) = millisRange()
        saving = true
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                PhoneCalendarWriter.addEvent(context, calendarId!!, title, start, end, allDay, link)
            }
            saving = false
            if (ok) {
                Toast.makeText(context, "Event added", Toast.LENGTH_SHORT).show()
                onSaved()
            } else {
                error = "Couldn't save the event. Please try again."
            }
        }
    }

    fun checkThenSave() {
        error = when {
            title.isBlank() -> "Give the event a name."
            calendarId == null -> "There's no calendar on this phone that can take new events."
            !allDay && !endTime.isAfter(startTime) -> "The end time needs to be after the start time."
            link.isNotBlank() && !link.trim().startsWith("http") -> "Meeting links start with https://"
            else -> null
        }
        if (error != null) return
        if (allDay) { save(); return }
        val (start, end) = millisRange()
        scope.launch {
            val clashes = withContext(Dispatchers.IO) {
                PhoneCalendarReader.events(context, start, end)
                    .filter { !it.allDay && it.calendarId.toString() !in hidden && it.begin < end && it.end > start }
            }
            if (clashes.isEmpty()) save() else clashWarning = clashes
        }
    }

    clashWarning?.let { clashes ->
        AlertDialog(
            onDismissRequest = { clashWarning = null },
            title = { Text("This clashes with your calendar") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    clashes.take(3).forEach {
                        Text("${it.title}, ${formatTime(it.begin)} – ${formatTime(it.end)}", color = Red)
                    }
                    Text("Add it anyway?")
                }
            },
            confirmButton = { TextButton(onClick = { clashWarning = null; save() }) { Text("Add anyway") } },
            dismissButton = { TextButton(onClick = { clashWarning = null }) { Text("Change time") } },
        )
    }

    Scaffold { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("New event", fontSize = 28.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = onCancel) { Text("Cancel") }
            }

            OutlinedTextField(
                value = title, onValueChange = { title = it },
                label = { Text("What's happening?") }, singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Text("Add to", fontWeight = FontWeight.SemiBold)
            if (writable.isEmpty()) {
                Text("None of your calendars accept new events.", color = Grey)
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(writable, key = { it.id }) { cal ->
                    FilterChip(
                        selected = cal.id == calendarId,
                        onClick = { calendarId = cal.id },
                        label = { Text(cal.name) },
                        leadingIcon = { ColorDot(cal.color, 10) },
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("All day", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Switch(checked = allDay, onCheckedChange = { allDay = it })
            }

            OutlinedButton(
                onClick = {
                    DatePickerDialog(context, { _, y, m, d -> date = LocalDate.of(y, m + 1, d) },
                        date.year, date.monthValue - 1, date.dayOfMonth).show()
                },
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) { Text(date.format(dateButtonFormat)) }

            if (!allDay) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(
                        onClick = {
                            TimePickerDialog(context, { _, h, min ->
                                val length = java.time.Duration.between(startTime, endTime)
                                startTime = LocalTime.of(h, min)
                                val newEnd = startTime.plus(if (length.isNegative || length.isZero) java.time.Duration.ofHours(1) else length)
                                endTime = if (newEnd.isAfter(startTime)) newEnd else LocalTime.of(23, 59)
                            }, startTime.hour, startTime.minute, DateFormat.is24HourFormat(context)).show()
                        },
                        modifier = Modifier.weight(1f).height(52.dp),
                    ) { Text("Starts " + startTime.format(timeButtonFormat)) }
                    OutlinedButton(
                        onClick = {
                            TimePickerDialog(context, { _, h, min -> endTime = LocalTime.of(h, min) },
                                endTime.hour, endTime.minute, DateFormat.is24HourFormat(context)).show()
                        },
                        modifier = Modifier.weight(1f).height(52.dp),
                    ) { Text("Ends " + endTime.format(timeButtonFormat)) }
                }
            }

            OutlinedTextField(
                value = link, onValueChange = { link = it },
                label = { Text("Zoom or Meet link (optional)") },
                placeholder = { Text("Paste the meeting link") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )

            error?.let { Text(it, color = Red) }

            Button(
                onClick = { checkThenSave() },
                enabled = !saving,
                colors = ButtonDefaults.buttonColors(containerColor = Blue),
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) { Text(if (saving) "Saving…" else "Add event", fontSize = 17.sp) }
        }
    }
}

@Composable
fun ColorDot(color: Int, sizeDp: Int) {
    Box(Modifier.size(sizeDp.dp).background(Color(color), CircleShape))
}
