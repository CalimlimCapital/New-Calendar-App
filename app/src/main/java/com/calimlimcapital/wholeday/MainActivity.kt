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
import androidx.activity.SystemBarStyle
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter


class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val prefs = getSharedPreferences("settings", Context.MODE_PRIVATE)
        setContent {
            var themeMode by remember {
                mutableStateOf(runCatching { ThemeMode.valueOf(prefs.getString("theme", null) ?: "") }.getOrDefault(ThemeMode.SYSTEM))
            }
            val dark = isDark(themeMode)
            // Status bar icons: light on dark backgrounds, dark on light ones.
            LaunchedEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { dark },
                    navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { dark },
                )
            }
            WholedayTheme(dark) {
                App(themeMode = themeMode, onThemeChange = {
                    themeMode = it
                    prefs.edit().putString("theme", it.name).apply()
                })
            }
        }
    }
}

private fun Context.has(permission: String) =
    checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

@Composable
fun App(themeMode: ThemeMode, onThemeChange: (ThemeMode) -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("settings", Context.MODE_PRIVATE) }

    var hasAccess by remember { mutableStateOf(context.has(Manifest.permission.READ_CALENDAR)) }
    var wasDenied by remember { mutableStateOf(false) }
    var setupDone by remember { mutableStateOf(prefs.getBoolean("setupDone", false)) }
    var hidden by remember { mutableStateOf(hiddenCalendars(context)) }
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<CalendarEvent?>(null) }
    var searching by remember { mutableStateOf(false) }
    val widgetScope = rememberCoroutineScope()
    var reloadKey by remember { mutableIntStateOf(0) }

    // Make sure tomorrow's 6 AM alert is always set whenever the app is opened.
    LaunchedEffect(hasAccess, setupDone) {
        if (hasAccess && setupDone) {
            DailyAlert.schedule(context)
            withContext(Dispatchers.IO) {
                EventAlarms.reconcile(context)
                EventAlarms.rescheduleAll(context)
                CalendarChangeJob.schedule(context) // Keeps alarms and the widget in step with calendar changes.
            }
            TodayWidget.refresh(context)
        }
    }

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
    ) { DailyAlert.schedule(context) }

    val toggle: (Long) -> Unit = { id ->
        val key = id.toString()
        hidden = if (key in hidden) hidden - key else hidden + key
        prefs.edit().putStringSet("hidden", hidden).apply()
    }

    when {
        !hasAccess -> WelcomeScreen(wasDenied) { askForAccess.launch(calendarPermissions) }

        !setupDone -> FoundScreen(hidden, toggle, onSetHidden = { newHidden ->
            hidden = newHidden
            prefs.edit().putStringSet("hidden", newHidden).apply()
        }) {
            setupDone = true
            prefs.edit().putBoolean("setupDone", true).apply()
            // Ask once whether we may send the morning clash alert.
            if (Build.VERSION.SDK_INT >= 33 && !context.has(Manifest.permission.POST_NOTIFICATIONS) &&
                !prefs.getBoolean("askedNotifications", false)
            ) {
                prefs.edit().putBoolean("askedNotifications", true).apply()
                askForNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                DailyAlert.schedule(context)
            }
        }

        searching && editing == null -> SearchScreen(
            hidden = hidden,
            onClose = { searching = false; reloadKey++ },
            onEdit = { editing = it },
        )

        adding || editing != null -> EventEditorScreen(
            existing = editing,
            hidden = hidden,
            onCancel = { adding = false; editing = null },
            onSaved = { adding = false; editing = null; reloadKey++; widgetScope.launch { TodayWidget.refresh(context) } },
        )

        else -> CalendarScreen(
            hidden = hidden,
            reloadKey = reloadKey,
            onToggle = toggle,
            onAdd = { adding = true },
            onEdit = { editing = it },
            themeMode = themeMode,
            onThemeChange = onThemeChange,
            onSearch = { searching = true },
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
                Text("Wholeday Calendar", fontSize = 14.sp, fontWeight = FontWeight.Normal, color = Blue)
                Text("All your calendars.\nOne tap.", fontSize = 36.sp, fontWeight = FontWeight.Normal, lineHeight = 40.sp)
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
                        color = Red,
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
fun FoundScreen(
    hidden: Set<String>,
    onToggle: (Long) -> Unit,
    onSetHidden: (Set<String>) -> Unit,
    onDone: () -> Unit,
) {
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
                fontSize = 28.sp, fontWeight = FontWeight.Normal, lineHeight = 32.sp,
            )
            Text("Untick any you'd rather hide. You can change this later.")

            // "Select all": ticks or unticks every calendar at once. Shows a dash when only some are ticked.
            if (!list.isNullOrEmpty()) {
                val ids = list.map { it.id.toString() }
                val shownCount = ids.count { it !in hidden }
                val state = when (shownCount) {
                    ids.size -> androidx.compose.ui.state.ToggleableState.On
                    0 -> androidx.compose.ui.state.ToggleableState.Off
                    else -> androidx.compose.ui.state.ToggleableState.Indeterminate
                }
                val selectAll = {
                    // All ticked → untick all. Otherwise → tick all.
                    onSetHidden(if (shownCount == ids.size) hidden + ids else hidden - ids.toSet())
                }
                Row(
                    Modifier.fillMaxWidth().clickable(onClick = selectAll).padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (shownCount == ids.size) "Untick all" else "Tick all",
                        modifier = Modifier.weight(1f),
                    )
                    Text("$shownCount of ${ids.size} shown", color = Grey, fontSize = 13.sp)
                    androidx.compose.material3.TriStateCheckbox(state = state, onClick = selectAll)
                }
                androidx.compose.material3.HorizontalDivider()
            }

            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(list ?: emptyList(), key = { it.id }) { cal ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onToggle(cal.id) }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ColorDot(cal.color, 14)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(cal.name, fontWeight = FontWeight.Normal)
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

/** The time spans the dropdown offers. */
enum class ViewRange(val menuLabel: String) {
    WEEK_1("1 week"), WEEK_2("2 weeks"), WEEK_3("3 weeks"), MONTH_1("1 month"),
    NEXT_MONTH("Next month"), LAST_MONTH("Last month");

    /** First day shown, and the day after the last one shown. */
    fun span(today: LocalDate): Pair<LocalDate, LocalDate> = when (this) {
        WEEK_1 -> today to today.plusWeeks(1)
        WEEK_2 -> today to today.plusWeeks(2)
        WEEK_3 -> today to today.plusWeeks(3)
        MONTH_1 -> today to today.plusMonths(1)
        NEXT_MONTH -> today.withDayOfMonth(1).plusMonths(1).let { it to it.plusMonths(1) }
        LAST_MONTH -> today.withDayOfMonth(1).minusMonths(1).let { it to it.plusMonths(1) }
    }

    fun title(today: LocalDate): String = when (this) {
        WEEK_1 -> "Next 7 days"
        WEEK_2 -> "Next 2 weeks"
        WEEK_3 -> "Next 3 weeks"
        MONTH_1 -> "Coming month"
        NEXT_MONTH, LAST_MONTH -> span(today).first.format(DateTimeFormatter.ofPattern("MMMM yyyy"))
    }

    val weeks: Int? get() = when (this) { WEEK_1 -> 1; WEEK_2 -> 2; WEEK_3 -> 3; else -> null }

    /**
     * Calendar View: week options start from today (7, 14 or 21 days); month options show the
     * whole month. Moved by [offset] steps with Prev / Next.
     */
    fun calendarSpan(today: LocalDate, offset: Int): Pair<LocalDate, LocalDate> {
        val n = weeks
        if (n != null) {
            val start = today.plusWeeks((offset * n).toLong())
            return start to start.plusWeeks(n.toLong())
        }
        val shift = when (this) { NEXT_MONTH -> 1; LAST_MONTH -> -1; else -> 0 } + offset
        val first = YearMonth.from(today).plusMonths(shift.toLong()).atDay(1)
        return first to first.plusMonths(1)
    }

    /** Wholeday view: the span starting today, moved by [offset] steps with Prev / Next. */
    fun listSpan(today: LocalDate, offset: Int): Pair<LocalDate, LocalDate> {
        val n = weeks
        if (n != null) {
            val start = today.plusWeeks((offset * n).toLong())
            return start to start.plusWeeks(n.toLong())
        }
        if (this == MONTH_1) {
            val start = today.plusMonths(offset.toLong())
            return start to start.plusMonths(1)
        }
        val shift = (if (this == NEXT_MONTH) 1 else -1) + offset
        val first = YearMonth.from(today).plusMonths(shift.toLong()).atDay(1)
        return first to first.plusMonths(1)
    }

    fun listTitle(today: LocalDate, offset: Int): String {
        if (offset == 0) return title(today)
        val (first, after) = listSpan(today, offset)
        if (this == NEXT_MONTH || this == LAST_MONTH) return first.format(DateTimeFormatter.ofPattern("MMMM yyyy"))
        val f = DateTimeFormatter.ofPattern("MMM d")
        return first.format(f) + " – " + after.minusDays(1).format(f)
    }

    /** Button words for moving back and forward, e.g. "Prev week" / "Next week". */
    val stepLabels: Pair<String, String>
        get() = when (weeks) {
            1 -> "Prev week" to "Next week"
            2 -> "Prev 2 weeks" to "Next 2 weeks"
            3 -> "Prev 3 weeks" to "Next 3 weeks"
            else -> "Prev month" to "Next month"
        }

    fun calendarTitle(today: LocalDate, offset: Int): String {
        val (first, after) = calendarSpan(today, offset)
        if (weeks == null) return first.format(DateTimeFormatter.ofPattern("MMMM yyyy"))
        val last = after.minusDays(1)
        val f = DateTimeFormatter.ofPattern("MMM d")
        return first.format(f) + " – " + last.format(f)
    }
}

/** The two ways to look at your events. */
enum class ViewMode(val label: String) { LIST("Scroll View"), CALENDAR("Calendar View")
}

@Composable
fun CalendarScreen(
    hidden: Set<String>,
    reloadKey: Int,
    onToggle: (Long) -> Unit,
    onAdd: () -> Unit,
    onEdit: (CalendarEvent) -> Unit,
    themeMode: ThemeMode,
    onThemeChange: (ThemeMode) -> Unit,
    onSearch: () -> Unit,
    onManageCalendars: () -> Unit,
    onChanged: () -> Unit,
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    fun savedRange(key: String, default: ViewRange) =
        runCatching { ViewRange.valueOf(prefs.getString(key, null) ?: "") }.getOrDefault(default)
    var viewMode by remember {
        mutableStateOf(runCatching { ViewMode.valueOf(prefs.getString("view", null) ?: "") }.getOrDefault(ViewMode.LIST))
    }
    // Each view keeps its own time span.
    var listRange by remember { mutableStateOf(savedRange("range", ViewRange.WEEK_2)) }
    var calendarRange by remember { mutableStateOf(savedRange("calendarRange", ViewRange.MONTH_1)) }
    val range = if (viewMode == ViewMode.LIST) listRange else calendarRange
    var rangeMenu by remember { mutableStateOf(false) }
    var settingsMenu by remember { mutableStateOf(false) }
    var clashesOnly by remember { mutableStateOf(false) }
    var stepOffset by remember { mutableIntStateOf(0) }
    var selectedDay by remember { mutableStateOf(LocalDate.now()) }
    var calendars by remember { mutableStateOf<List<PhoneCalendar>>(emptyList()) }
    var events by remember { mutableStateOf<List<CalendarEvent>?>(null) }
    var selected by remember { mutableStateOf<CalendarEvent?>(null) }

    val today = LocalDate.now()
    val isGrid = viewMode == ViewMode.CALENDAR && !clashesOnly
    val (firstDay, dayAfterLast) =
        if (viewMode == ViewMode.CALENDAR) range.calendarSpan(today, stepOffset) else range.listSpan(today, stepOffset)
    val title = if (viewMode == ViewMode.CALENDAR) range.calendarTitle(today, stepOffset) else range.listTitle(today, stepOffset)
    val (prevLabel, nextLabel) = range.stepLabels

    /** After moving the calendar: keep today selected if it's showing, else the first day. */
    fun resetSelection(offset: Int) {
        val (first, after) = range.calendarSpan(today, offset)
        selectedDay = if (!today.isBefore(first) && today.isBefore(after)) today else first
    }

    LaunchedEffect(reloadKey, range, stepOffset, viewMode) {
        val zone = ZoneId.systemDefault()
        val start = firstDay.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = dayAfterLast.atStartOfDay(zone).toInstant().toEpochMilli()
        val (foundCalendars, foundEvents) = withContext(Dispatchers.IO) {
            PhoneCalendarReader.calendars(context) to PhoneCalendarReader.events(context, start, end)
        }
        calendars = foundCalendars
        events = foundEvents
    }

    BackHandler(enabled = clashesOnly) { clashesOnly = false }

    val calendarsById = calendars.associateBy { it.id }
    val shown = events.orEmpty().filter { it.calendarId.toString() !in hidden }
    val conflicts = findConflicts(shown)
    // Re-read after the details pop-up closes, in case an alarm was added or removed there.
    val savedAlarms = remember(selected, reloadKey) { EventAlarms.all(context) }
    val listed = if (clashesOnly) shown.filter { it in conflicts } else shown
    val byDay = listed
        .flatMap { ev -> ev.dates().map { it to ev } }
        .filter { (day, _) -> !day.isBefore(firstDay) && day.isBefore(dayAfterLast) }
        .groupBy({ it.first }, { it.second })
        .toSortedMap()
    val clashCount = conflicts.size / 2 + conflicts.size % 2

    Scaffold(
        floatingActionButton = {
            if (!clashesOnly) {
                ExtendedFloatingActionButton(onClick = onAdd, containerColor = Blue, contentColor = MaterialTheme.colorScheme.onPrimary) {
                    Text("+  Add event", fontWeight = FontWeight.Normal)
                }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (clashesOnly) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Clashes", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Red, modifier = Modifier.weight(1f))
                        TextButton(onClick = { clashesOnly = false }) { Text("Back to all events") }
                    }
                    Text(
                        "$title: every event that overlaps another. Tap one to edit or delete it.",
                        fontSize = 14.sp, color = Grey,
                    )
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            Text(
                                title + "  ▾",
                                fontSize = 26.sp, fontWeight = FontWeight.Normal,
                                modifier = Modifier.clickable { rangeMenu = true },
                            )
                            DropdownMenu(expanded = rangeMenu, onDismissRequest = { rangeMenu = false }) {
                                ViewRange.entries.forEach { r ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(r.menuLabel, fontWeight = if (r == range) FontWeight.Bold else FontWeight.Normal)
                                        },
                                        onClick = {
                                            if (viewMode == ViewMode.LIST) {
                                                listRange = r
                                                prefs.edit().putString("range", r.name).apply()
                                            } else {
                                                calendarRange = r
                                                prefs.edit().putString("calendarRange", r.name).apply()
                                            }
                                            stepOffset = 0
                                            selectedDay = r.calendarSpan(today, 0).let { (f, a) ->
                                                if (!today.isBefore(f) && today.isBefore(a)) today else f
                                            }
                                            rangeMenu = false
                                        },
                                    )
                                }
                            }
                        }
                        Box {
                            TextButton(onClick = { settingsMenu = true }) { Text("Settings  ▾") }
                            DropdownMenu(expanded = settingsMenu, onDismissRequest = { settingsMenu = false }) {
                                DropdownMenuItem(
                                    text = { Text("Choose calendars") },
                                    onClick = { settingsMenu = false; onManageCalendars() },
                                )
                                Text(
                                    "Appearance", fontSize = 12.sp, fontWeight = FontWeight.Normal, color = Grey,
                                    modifier = Modifier.padding(start = 12.dp, top = 8.dp, bottom = 4.dp),
                                )
                                ThemeMode.entries.forEach { mode ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                (if (mode == themeMode) "✓  " else "     ") + mode.label,
                                                fontWeight = if (mode == themeMode) FontWeight.Bold else FontWeight.Normal,
                                            )
                                        },
                                        onClick = { settingsMenu = false; onThemeChange(mode) },
                                    )
                                }
                            }
                        }
                    }
                    // Wholeday view (day-by-day list) or Calendar view (grid).
                    Row(
                        Modifier.fillMaxWidth().background(SoftBackground, RoundedCornerShape(24.dp)).padding(4.dp),
                    ) {
                        ViewMode.entries.forEach { mode ->
                            val on = mode == viewMode
                            Text(
                                mode.label,
                                color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .background(if (on) Blue else Color.Transparent, RoundedCornerShape(20.dp))
                                    .clickable {
                                        viewMode = mode
                                        prefs.edit().putString("view", mode.name).apply()
                                        stepOffset = 0
                                        val r = if (mode == ViewMode.LIST) listRange else calendarRange
                                        selectedDay = r.calendarSpan(today, 0).let { (f, a) ->
                                            if (!today.isBefore(f) && today.isBefore(a)) today else f
                                        }
                                    }
                                    .padding(vertical = 10.dp),
                            )
                        }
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
                    Text(
                        "Search events",
                        color = Grey,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(SoftBackground, RoundedCornerShape(24.dp))
                            .clickable(onClick = onSearch)
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                    if (clashCount > 0) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .background(ClashBackground, RoundedCornerShape(10.dp))
                                .clickable { clashesOnly = true }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                if (clashCount == 1) "1 clash coming up." else "$clashCount clashes coming up.",
                                color = Red, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                                modifier = Modifier.weight(1f),
                            )
                            Text("See them  ›", color = Red, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        }
                    }
                }
            }
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (isGrid) {
                    item(key = "grid") {
                        CalendarGrid(
                            startOnFirstDay = range.weeks != null,
                            firstDay = firstDay,
                            dayAfterLast = dayAfterLast,
                            today = today,
                            selected = selectedDay,
                            dotsByDay = byDay.mapValues { (_, evs) -> evs.map { it.color } },
                            clashDays = byDay.filterValues { evs -> evs.any { it in conflicts } }.keys,
                            prevLabel = prevLabel,
                            nextLabel = nextLabel,
                            onPrev = { stepOffset--; resetSelection(stepOffset) },
                            onNext = { stepOffset++; resetSelection(stepOffset) },
                            onToday = { stepOffset = 0; resetSelection(0) }.takeIf { stepOffset != 0 },
                            onSelect = { selectedDay = it },
                        )
                    }
                    item(key = "grid-day") {
                        Text(
                            (if (selectedDay == today) "TODAY" else selectedDay.format(dayHeader).uppercase()),
                            fontSize = 12.sp, color = Grey, modifier = Modifier.padding(top = 12.dp),
                        )
                    }
                    val dayEvents = byDay[selectedDay].orEmpty()
                    if (dayEvents.isEmpty()) item(key = "grid-empty") { Text("Nothing on this day.", color = Grey) }
                    items(dayEvents) { ev ->
                        EventCard(
                            ev = ev,
                            day = selectedDay,
                            calendarName = calendarsById[ev.calendarId]?.name ?: "",
                            clashesWith = conflicts[ev].orEmpty(),
                            alarmTimes = savedAlarms.filter { it.eventId == ev.eventId && it.eventBegin == ev.begin }.map { it.ringAt },
                            onClick = { selected = ev },
                        )
                    }
                }
                if (!isGrid && !clashesOnly) {
                    item(key = "steps") {
                        StepRow(
                            prevLabel = prevLabel,
                            nextLabel = nextLabel,
                            onPrev = { stepOffset-- },
                            onNext = { stepOffset++ },
                            onToday = { stepOffset = 0 }.takeIf { stepOffset != 0 },
                        )
                    }
                }
                if (clashesOnly && events != null && byDay.isEmpty()) {
                    item { Text("No clashes. Nice.", color = Grey) }
                }
                // Wholeday view shows every day in the span, even empty ones, so no day seems to go missing.
                // The clash view only lists days that have clashes.
                val daysToShow: List<java.time.LocalDate> = when {
                    isGrid -> emptyList()
                    clashesOnly -> byDay.keys.toList()
                    events == null -> emptyList()
                    else -> generateSequence(firstDay) { it.plusDays(1) }.takeWhile { it.isBefore(dayAfterLast) }.toList()
                }
                daysToShow.forEach { day ->
                    val dayEvents = byDay[day].orEmpty()
                    item(key = "header-$day") {
                        Text(
                            if (day == today) "TODAY" else day.format(dayHeader).uppercase(),
                            fontSize = 12.sp, fontWeight = FontWeight.Normal, color = Grey,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    if (dayEvents.isEmpty()) {
                        item(key = "free-$day") { Text("Nothing planned", color = Grey, fontSize = 14.sp) }
                    }
                    items(dayEvents) { ev ->
                        EventCard(
                            ev = ev,
                            day = day,
                            calendarName = calendarsById[ev.calendarId]?.name ?: "",
                            clashesWith = conflicts[ev].orEmpty(),
                            alarmTimes = savedAlarms.filter { it.eventId == ev.eventId && it.eventBegin == ev.begin }.map { it.ringAt },
                            onClick = { selected = ev },
                        )
                    }
                    item(key = "end-$day") { EndOfDay() }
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
            onEdit = { selected = null; onEdit(ev) },
            onDeleted = { selected = null; onChanged() },
        )
    }
}

/** The thick divider between days, labelled "End of Day". */
@Composable
fun EndOfDay() {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp)) {
        Text("End of Day", fontSize = 11.sp, fontWeight = FontWeight.Normal, color = Grey)
        Spacer(Modifier.height(4.dp))
        Box(Modifier.fillMaxWidth().height(4.dp).background(MaterialTheme.colorScheme.onSurface, RoundedCornerShape(2.dp)))
    }
}

@Composable
fun EventCard(
    ev: CalendarEvent,
    day: LocalDate,
    calendarName: String,
    clashesWith: List<CalendarEvent>,
    alarmTimes: List<Long>,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val clash = clashesWith.isNotEmpty()
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(
            Modifier
                .background(if (clash) ClashBackground else Color.Transparent)
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                when {
                    ev.allDay -> "All day"
                    day != ev.startDate() -> "Ongoing"
                    else -> formatTime(ev.begin)
                },
                modifier = Modifier.width(76.dp), fontWeight = FontWeight.Normal, fontSize = 14.sp,
                color = if (clash) Red else Color.Unspecified,
            )
            ColorDot(ev.color, 10)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(ev.title, fontWeight = FontWeight.Normal)
                Text(calendarName, fontSize = 12.sp, color = Grey)
                if (clash) {
                    Text("Clashes with ${clashesWith.first().title}", fontSize = 12.sp, color = Red, fontWeight = FontWeight.Bold)
                }
                if (alarmTimes.isNotEmpty()) {
                    Text(
                        "Alarm " + alarmTimes.joinToString(", ") { EventAlarms.timeText(it) },
                        fontSize = 12.sp, color = Blue, fontWeight = FontWeight.Normal,
                    )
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
    onEdit: () -> Unit,
    onDeleted: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirming by remember { mutableStateOf(false) }
    var alarmMenu by remember { mutableStateOf(false) }
    var alarms by remember { mutableStateOf(EventAlarms.forEvent(context, ev)) }
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (!allowed) Toast.makeText(context, "Without notifications, alarms can't ring. You can allow them in Settings.", Toast.LENGTH_LONG).show()
    }

    fun afterAdding(added: EventAlarms.Alarm?) {
        if (added == null) {
            Toast.makeText(context, "That time has already passed.", Toast.LENGTH_SHORT).show()
            return
        }
        alarms = EventAlarms.forEvent(context, ev)
        Toast.makeText(context, "Alarm set for ${EventAlarms.dayTimeText(added.ringAt)}", Toast.LENGTH_SHORT).show()
        // The alarm rings through a notification, so make sure those are allowed.
        if (Build.VERSION.SDK_INT >= 33 && !context.has(Manifest.permission.POST_NOTIFICATIONS)) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    fun delete(justThisOne: Boolean) {
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                if (justThisOne) PhoneCalendarWriter.deleteOneOccurrence(context, ev.eventId, ev.begin)
                else PhoneCalendarWriter.deleteEvent(context, ev.eventId)
            }
            if (ok) withContext(Dispatchers.IO) { EventAlarms.reconcile(context) } // Its alarms go too.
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
                        color = Red, fontWeight = FontWeight.Bold,
                    )
                }
                alarms.forEach { alarm ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Alarm: ${EventAlarms.dayTimeText(alarm.ringAt)}", fontWeight = FontWeight.Normal, modifier = Modifier.weight(1f))
                        TextButton(onClick = {
                            EventAlarms.remove(context, alarm.id)
                            alarms = EventAlarms.forEvent(context, ev)
                        }) { Text("Remove", color = Red) }
                    }
                }
                Box {
                    TextButton(onClick = { alarmMenu = true }, contentPadding = PaddingValues(0.dp)) {
                        Text(if (alarms.isEmpty()) "Set an alarm  ▾" else "Add another alarm  ▾")
                    }
                    DropdownMenu(expanded = alarmMenu, onDismissRequest = { alarmMenu = false }) {
                        if (ev.allDay) {
                            EventAlarms.allDayChoices.forEach { (dayOffset, minuteOfDay, label) ->
                                DropdownMenuItem(
                                    text = { Text(label) },
                                    onClick = { alarmMenu = false; afterAdding(EventAlarms.addAllDay(context, ev, dayOffset, minuteOfDay)) },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("On the day at a custom time…") },
                                onClick = {
                                    alarmMenu = false
                                    TimePickerDialog(context, { _, h, min ->
                                        afterAdding(EventAlarms.addAllDay(context, ev, 0, h * 60 + min))
                                    }, 8, 0, DateFormat.is24HourFormat(context)).show()
                                },
                            )
                        } else {
                            EventAlarms.choices.forEach { (minutes, label) ->
                                DropdownMenuItem(
                                    text = { Text(label) },
                                    onClick = { alarmMenu = false; afterAdding(EventAlarms.add(context, ev, minutes)) },
                                )
                            }
                        }
                    }
                }
                if (calendar?.canWrite == true) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        TextButton(onClick = onEdit, contentPadding = PaddingValues(0.dp)) {
                            Text("Edit event")
                        }
                        TextButton(onClick = { confirming = true }, contentPadding = PaddingValues(0.dp)) {
                            Text("Delete event", color = Red)
                        }
                    }
                } else {
                    Text("This calendar is read-only, so the event can't be changed here.", fontSize = 12.sp, color = Grey)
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

// ---------- Screen 4: Add or edit an event ----------

private val dateButtonFormat = DateTimeFormatter.ofPattern("EEE, MMM d")
private val timeButtonFormat = DateTimeFormatter.ofPattern("h:mm a")

@Composable
fun EventEditorScreen(existing: CalendarEvent?, hidden: Set<String>, onCancel: () -> Unit, onSaved: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val zone = ZoneId.systemDefault()
    BackHandler(onBack = onCancel)

    // Starting values: the event being edited, or "next hour, for one hour" for a new one.
    val initialStart: LocalDateTime
    val initialEnd: LocalDateTime
    if (existing == null) {
        initialStart = LocalDateTime.now().withMinute(0).withSecond(0).withNano(0).plusHours(1)
        initialEnd = initialStart.plusHours(1)
    } else if (existing.allDay) {
        initialStart = existing.startDate().atTime(9, 0)
        initialEnd = existing.dates().last().atTime(10, 0)
    } else {
        initialStart = LocalDateTime.ofInstant(Instant.ofEpochMilli(existing.begin), zone)
        initialEnd = LocalDateTime.ofInstant(Instant.ofEpochMilli(existing.end), zone)
    }

    var writable by remember { mutableStateOf<List<PhoneCalendar>>(emptyList()) }
    var calendarId by remember { mutableStateOf(existing?.calendarId) }
    var title by remember { mutableStateOf(existing?.title?.takeIf { it != "(No title)" } ?: "") }
    var allDay by remember { mutableStateOf(existing?.allDay ?: false) }
    var start by remember { mutableStateOf(initialStart) }
    var end by remember { mutableStateOf(initialEnd) }
    var location by remember { mutableStateOf(existing?.location ?: "") }
    var repeatPreset by remember { mutableStateOf(RepeatPreset.NONE) }
    var customRepeat by remember { mutableStateOf<RepeatRule?>(null) }
    val canSetRepeat = existing == null || !existing.isRepeating
    var makingLink by remember { mutableStateOf(false) }
    val createMeetLink = rememberMeetLinkCreator(onBusy = { makingLink = it }) { link ->
        // Keep any place already typed, and add the Meet link after it.
        location = if (location.isBlank() || findMeetingLink(location) != null) link else "${location.trim()} · $link"
        Toast.makeText(context, "Google Meet link added", Toast.LENGTH_SHORT).show()
    }
    var error by remember { mutableStateOf<String?>(null) }
    var clashWarning by remember { mutableStateOf<List<CalendarEvent>?>(null) }
    var saving by remember { mutableStateOf(false) }
    var quickText by remember { mutableStateOf("") }
    var findingFreeTime by remember { mutableStateOf(false) }
    // Alarm chosen on this screen: minutes before (timed events), or (days from, minute of day) for all-day events.
    var alarmMinutes by remember { mutableStateOf<Int?>(null) }
    var allDayAlarm by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var alarmMenu by remember { mutableStateOf(false) }
    val canSetAlarm = existing == null || !existing.isRepeating

    /** Quick add: fill the form from a sentence like "Lunch with Sam Friday 1pm". */
    fun applyQuickAdd(text: String) {
        val r = parseQuickAdd(text)
        title = r.title
        if (r.allDay) allDay = true
        val length = when {
            r.minutes != null -> java.time.Duration.ofMinutes(r.minutes.toLong())
            r.start != null && r.end != null ->
                java.time.Duration.between(r.start, r.end).let { if (it.isNegative || it.isZero) it.plusDays(1) else it }
            else -> java.time.Duration.between(start, end).let { if (it.isNegative || it.isZero) java.time.Duration.ofHours(1) else it }
        }
        val newStart = (r.date ?: start.toLocalDate()).atTime(r.start ?: start.toLocalTime())
        start = newStart
        end = newStart.plus(length)
    }

    LaunchedEffect(Unit) {
        val all = withContext(Dispatchers.IO) { PhoneCalendarReader.calendars(context) }.filter { it.canWrite }
        writable = all.sortedBy { it.id.toString() in hidden }
        if (calendarId == null) calendarId = writable.firstOrNull()?.id
    }

    /** Moving the start keeps the event the same length, so the end moves with it. */
    fun moveStart(newStart: LocalDateTime) {
        val length = java.time.Duration.between(start, end).let { if (it.isNegative || it.isZero) java.time.Duration.ofHours(1) else it }
        start = newStart
        end = newStart.plus(length)
    }

    fun millisRange(): Pair<Long, Long> =
        if (allDay) {
            // All-day events are stored as whole days in UTC; the end is the morning after the last day.
            start.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() to
                end.toLocalDate().plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        } else {
            start.atZone(zone).toInstant().toEpochMilli() to end.atZone(zone).toInstant().toEpochMilli()
        }

    fun save() {
        val (startMillis, endMillis) = millisRange()
        val rule = if (repeatPreset == RepeatPreset.CUSTOM) customRepeat else presetRule(repeatPreset, start.toLocalDate())
        val rrule = if (canSetRepeat) rule?.toRRule(start, allDay) else null
        saving = true
        scope.launch {
            // The saved event's id, so an alarm chosen here can be attached to it.
            val savedId: Long? = withContext(Dispatchers.IO) {
                when {
                    existing == null -> PhoneCalendarWriter.addEvent(
                        context, calendarId!!, title, startMillis, endMillis, allDay, location, rrule)
                    existing.isRepeating -> existing.eventId.takeIf {
                        PhoneCalendarWriter.updateOneOccurrence(
                            context, existing.eventId, existing.begin, title, startMillis, endMillis, allDay, location)
                    }
                    else -> existing.eventId.takeIf {
                        PhoneCalendarWriter.updateEvent(
                            context, existing.eventId, title, startMillis, endMillis, allDay, location, rrule)
                    }
                }
            }
            val ok = savedId != null
            if (ok && canSetAlarm && (alarmMinutes != null || allDayAlarm != null)) {
                val saved = CalendarEvent(
                    eventId = savedId!!, title = title.trim(), begin = startMillis, end = endMillis, allDay = allDay,
                    calendarId = calendarId ?: 0, color = 0, location = location, description = "", isRepeating = rrule != null,
                )
                val added = withContext(Dispatchers.IO) {
                    if (allDay) allDayAlarm?.let { EventAlarms.addAllDay(context, saved, it.first, it.second) }
                    else alarmMinutes?.let { EventAlarms.add(context, saved, it) }
                }
                if (added == null) Toast.makeText(context, "The alarm time has already passed, so no alarm was set.", Toast.LENGTH_LONG).show()
            }
            if (ok && existing != null) withContext(Dispatchers.IO) { EventAlarms.reconcile(context) } // Alarms follow the edit.
            saving = false
            if (ok) {
                Toast.makeText(context, if (existing == null) "Event added" else "Changes saved", Toast.LENGTH_SHORT).show()
                onSaved()
            } else {
                error = "Couldn't save. Please try again."
            }
        }
    }

    fun checkThenSave() {
        error = when {
            title.isBlank() -> "Give the event a name."
            calendarId == null -> "There's no calendar on this phone that can take new events."
            allDay && end.toLocalDate().isBefore(start.toLocalDate()) -> "The last day can't be before the first day."
            !allDay && !end.isAfter(start) -> "The end needs to be after the start."
            else -> null
        }
        if (error != null) return
        if (allDay) { save(); return }
        val (startMillis, endMillis) = millisRange()
        scope.launch {
            val clashes = withContext(Dispatchers.IO) {
                PhoneCalendarReader.events(context, startMillis, endMillis).filter {
                    !it.allDay && it.calendarId.toString() !in hidden &&
                        it.begin < endMillis && it.end > startMillis &&
                        !(existing != null && it.eventId == existing.eventId && it.begin == existing.begin)
                }
            }
            if (clashes.isEmpty()) save() else clashWarning = clashes
        }
    }

    if (findingFreeTime) {
        val length = java.time.Duration.between(start, end).let { if (it.isNegative || it.isZero) java.time.Duration.ofHours(1) else it }
        FreeTimeDialog(length = length, hidden = hidden, onDismiss = { findingFreeTime = false }) { slot ->
            findingFreeTime = false
            start = slot
            end = slot.plus(length)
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
                    Text("Save it anyway?")
                }
            },
            confirmButton = { TextButton(onClick = { clashWarning = null; save() }) { Text("Save anyway") } },
            dismissButton = { TextButton(onClick = { clashWarning = null }) { Text("Change time") } },
        )
    }

    fun pickDate(current: LocalDate, onPicked: (LocalDate) -> Unit) {
        DatePickerDialog(context, { _, y, m, d -> onPicked(LocalDate.of(y, m + 1, d)) },
            current.year, current.monthValue - 1, current.dayOfMonth).show()
    }

    fun pickTime(current: LocalTime, onPicked: (LocalTime) -> Unit) {
        TimePickerDialog(context, { _, h, min -> onPicked(LocalTime.of(h, min)) },
            current.hour, current.minute, DateFormat.is24HourFormat(context)).show()
    }

    Scaffold { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (existing == null) "New event" else "Edit event",
                    fontSize = 28.sp, fontWeight = FontWeight.Normal, modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onCancel) { Text("Cancel") }
            }

            if (existing?.isRepeating == true) {
                Text(
                    "This event repeats. Your changes apply to this one only.",
                    fontSize = 14.sp, color = Grey,
                    modifier = Modifier.fillMaxWidth().background(SoftBackground, RoundedCornerShape(10.dp)).padding(12.dp),
                )
            }

            if (existing == null) {
                OutlinedTextField(
                    value = quickText,
                    onValueChange = { quickText = it; applyQuickAdd(it) },
                    label = { Text("What's happening?") },
                    supportingText = { Text("Type it the way you'd say it, like \"Dentist Friday 2pm\". The fields below fill in as you type.") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            OutlinedTextField(
                value = title, onValueChange = { title = it },
                label = { Text("Title") }, singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            if (existing == null) {
                Text("Add to", fontWeight = FontWeight.Normal)
                if (writable.isEmpty()) Text("None of your calendars accept new events.", color = Grey)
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
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("All day", fontWeight = FontWeight.Normal, modifier = Modifier.weight(1f))
                Switch(checked = allDay, onCheckedChange = { allDay = it })
            }

            // Starts
            Text(if (allDay) "First day" else "Starts", fontWeight = FontWeight.Normal)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(
                    onClick = { pickDate(start.toLocalDate()) { moveStart(it.atTime(start.toLocalTime())) } },
                    modifier = Modifier.weight(1f).height(52.dp),
                ) { Text(start.format(dateButtonFormat)) }
                if (!allDay) {
                    OutlinedButton(
                        onClick = { pickTime(start.toLocalTime()) { moveStart(start.toLocalDate().atTime(it)) } },
                        modifier = Modifier.weight(1f).height(52.dp),
                    ) { Text(start.format(timeButtonFormat)) }
                }
            }

            // Ends (can be a later day, so events can run past midnight)
            Text(if (allDay) "Last day" else "Ends", fontWeight = FontWeight.Normal)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(
                    onClick = { pickDate(end.toLocalDate()) { end = it.atTime(end.toLocalTime()) } },
                    modifier = Modifier.weight(1f).height(52.dp),
                ) { Text(end.format(dateButtonFormat)) }
                if (!allDay) {
                    OutlinedButton(
                        onClick = {
                            pickTime(end.toLocalTime()) { picked ->
                                var newEnd = end.toLocalDate().atTime(picked)
                                // Picking an earlier time on the same day means "after midnight".
                                if (!newEnd.isAfter(start) && end.toLocalDate() == start.toLocalDate()) newEnd = newEnd.plusDays(1)
                                end = newEnd
                            }
                        },
                        modifier = Modifier.weight(1f).height(52.dp),
                    ) { Text(end.format(timeButtonFormat)) }
                }
            }
            if (!allDay && end.toLocalDate().isAfter(start.toLocalDate())) {
                Text("Ends the next day or later.", fontSize = 13.sp, color = Grey)
            }

            if (!allDay) {
                OutlinedButton(onClick = { findingFreeTime = true }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                    Text("Find a free time")
                }
            }

            if (canSetRepeat) {
                Text("Repeat", fontWeight = FontWeight.Normal)
                RepeatPicker(start.toLocalDate(), repeatPreset, customRepeat) { p, r ->
                    repeatPreset = p
                    customRepeat = r
                }
            }

            if (canSetAlarm) {
                Text("Alarm")
                val alarmLabel = if (allDay) {
                    allDayAlarm?.let { (d, m) ->
                        EventAlarms.allDayChoices.firstOrNull { it.first == d && it.second == m }?.third
                            ?: "On the day at " + LocalTime.of(m / 60, m % 60).format(timeButtonFormat)
                    } ?: "No alarm"
                } else {
                    alarmMinutes?.let { m -> EventAlarms.choices.firstOrNull { it.first == m }?.second } ?: "No alarm"
                }
                Box {
                    OutlinedButton(onClick = { alarmMenu = true }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                        Text("$alarmLabel  ▾")
                    }
                    DropdownMenu(expanded = alarmMenu, onDismissRequest = { alarmMenu = false }) {
                        DropdownMenuItem(text = { Text("No alarm") }, onClick = {
                            alarmMenu = false; alarmMinutes = null; allDayAlarm = null
                        })
                        if (allDay) {
                            EventAlarms.allDayChoices.forEach { (d, m, label) ->
                                DropdownMenuItem(text = { Text(label) }, onClick = { alarmMenu = false; allDayAlarm = d to m })
                            }
                            DropdownMenuItem(text = { Text("On the day at a custom time…") }, onClick = {
                                alarmMenu = false
                                TimePickerDialog(context, { _, h, min -> allDayAlarm = 0 to (h * 60 + min) },
                                    8, 0, DateFormat.is24HourFormat(context)).show()
                            })
                        } else {
                            EventAlarms.choices.forEach { (m, label) ->
                                DropdownMenuItem(text = { Text(label) }, onClick = { alarmMenu = false; alarmMinutes = m })
                            }
                        }
                    }
                }
            }

            OutlinedTextField(
                value = location, onValueChange = { location = it },
                label = { Text("Place or Zoom/Meet link (optional)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedButton(
                onClick = createMeetLink,
                enabled = !makingLink,
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) {
                Text(if (makingLink) "Creating Meet link…" else "Create Google Meet link")
            }

            error?.let { Text(it, color = Red) }

            Button(
                onClick = { checkThenSave() },
                enabled = !saving,
                colors = ButtonDefaults.buttonColors(containerColor = Blue),
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) {
                Text(
                    when {
                        saving -> "Saving…"
                        existing == null -> "Add event"
                        else -> "Save changes"
                    },
                    fontSize = 17.sp,
                )
            }
        }
    }
}

@Composable
fun ColorDot(color: Int, sizeDp: Int) {
    Box(Modifier.size(sizeDp.dp).background(Color(color), CircleShape))
}
