package com.calimlimcapital.wholeday

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Instances
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

// ---------- Data: what we read from the phone ----------

data class PhoneCalendar(val id: Long, val name: String, val account: String, val color: Int)

data class CalendarEvent(
    val title: String,
    val begin: Long,
    val allDay: Boolean,
    val calendarId: Long,
    val color: Int,
)

/** Reads calendars and events that Android has already synced from the user's accounts. */
object PhoneCalendarReader {

    fun calendars(context: Context): List<PhoneCalendar> {
        val columns = arrayOf(
            Calendars._ID,
            Calendars.CALENDAR_DISPLAY_NAME,
            Calendars.ACCOUNT_NAME,
            Calendars.CALENDAR_COLOR,
        )
        val result = mutableListOf<PhoneCalendar>()
        context.contentResolver.query(Calendars.CONTENT_URI, columns, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                result += PhoneCalendar(
                    id = c.getLong(0),
                    name = c.getString(1) ?: "Calendar",
                    account = c.getString(2) ?: "",
                    color = c.getInt(3),
                )
            }
        }
        return result
    }

    fun events(context: Context, fromMillis: Long, toMillis: Long): List<CalendarEvent> {
        val uri = Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, fromMillis)
            ContentUris.appendId(it, toMillis)
        }.build()
        val columns = arrayOf(
            Instances.TITLE,
            Instances.BEGIN,
            Instances.ALL_DAY,
            Instances.CALENDAR_ID,
            Instances.DISPLAY_COLOR,
        )
        val result = mutableListOf<CalendarEvent>()
        context.contentResolver.query(uri, columns, null, null, "${Instances.BEGIN} ASC")?.use { c ->
            while (c.moveToNext()) {
                result += CalendarEvent(
                    title = c.getString(0)?.takeIf { it.isNotBlank() } ?: "(No title)",
                    begin = c.getLong(1),
                    allDay = c.getInt(2) == 1,
                    calendarId = c.getLong(3),
                    color = c.getInt(4),
                )
            }
        }
        return result
    }
}

// ---------- App ----------

private val Blue = Color(0xFF1D4ED8)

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

@Composable
fun App() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("settings", Context.MODE_PRIVATE) }

    var hasAccess by remember {
        mutableStateOf(
            context.checkSelfPermission(Manifest.permission.READ_CALENDAR) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var wasDenied by remember { mutableStateOf(false) }
    var setupDone by remember { mutableStateOf(prefs.getBoolean("setupDone", false)) }
    var hidden by remember {
        mutableStateOf(prefs.getStringSet("hidden", emptySet())?.toSet() ?: emptySet())
    }

    // Shows Android's own "Allow access to your calendar?" pop-up. This is the one tap.
    val askForAccess = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { allowed ->
        hasAccess = allowed
        wasDenied = !allowed
    }

    val toggle: (Long) -> Unit = { id ->
        val key = id.toString()
        hidden = if (key in hidden) hidden - key else hidden + key
        prefs.edit().putStringSet("hidden", hidden).apply()
    }

    when {
        !hasAccess -> WelcomeScreen(wasDenied) {
            askForAccess.launch(Manifest.permission.READ_CALENDAR)
        }
        !setupDone -> FoundScreen(hidden, toggle) {
            setupDone = true
            prefs.edit().putBoolean("setupDone", true).apply()
        }
        else -> CalendarScreen(hidden, toggle)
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
                            Text(cal.account, fontSize = 13.sp, color = Color(0xFF475569))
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

@Composable
fun CalendarScreen(hidden: Set<String>, onToggle: (Long) -> Unit) {
    val context = LocalContext.current
    var calendars by remember { mutableStateOf<List<PhoneCalendar>>(emptyList()) }
    var events by remember { mutableStateOf<List<CalendarEvent>?>(null) }

    LaunchedEffect(Unit) {
        val zone = ZoneId.systemDefault()
        val start = LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
        val end = LocalDate.now(zone).plusDays(7).atStartOfDay(zone).toInstant().toEpochMilli()
        val (foundCalendars, foundEvents) = withContext(Dispatchers.IO) {
            PhoneCalendarReader.calendars(context) to PhoneCalendarReader.events(context, start, end)
        }
        calendars = foundCalendars
        events = foundEvents
    }

    val names = calendars.associate { it.id to it.name }
    val shown = events.orEmpty().filter { it.calendarId.toString() !in hidden }
    val byDay = shown.groupBy { ev ->
        val zone = if (ev.allDay) ZoneOffset.UTC else ZoneId.systemDefault()
        Instant.ofEpochMilli(ev.begin).atZone(zone).toLocalDate()
    }.toSortedMap()

    Scaffold { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Next 7 days", fontSize = 28.sp, fontWeight = FontWeight.Bold)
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
            }
            LazyColumn(
                Modifier.fillMaxSize().padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (events != null && byDay.isEmpty()) {
                    item { Text("Nothing in the next 7 days.", color = Color(0xFF475569)) }
                }
                byDay.forEach { (day, dayEvents) ->
                    item(key = day.toString()) {
                        Text(
                            day.format(dayHeader).uppercase(),
                            fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFF475569),
                            modifier = Modifier.padding(top = 12.dp),
                        )
                    }
                    items(dayEvents) { ev ->
                        Card(Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    if (ev.allDay) "All day"
                                    else Instant.ofEpochMilli(ev.begin).atZone(ZoneId.systemDefault()).format(timeFormat),
                                    modifier = Modifier.width(76.dp), fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
                                )
                                ColorDot(ev.color, 10)
                                Spacer(Modifier.width(12.dp))
                                Column {
                                    Text(ev.title, fontWeight = FontWeight.SemiBold)
                                    Text(names[ev.calendarId] ?: "", fontSize = 12.sp, color = Color(0xFF475569))
                                }
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

@Composable
fun ColorDot(color: Int, sizeDp: Int) {
    Box(Modifier.size(sizeDp.dp).background(Color(color), CircleShape))
}
