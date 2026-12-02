package com.calimlimcapital.wholeday

import android.app.DatePickerDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

// ---------- The repeat rule, Google Calendar style ----------

enum class Freq(val rrule: String, val unit: String) {
    DAILY("DAILY", "day"), WEEKLY("WEEKLY", "week"), MONTHLY("MONTHLY", "month"), YEARLY("YEARLY", "year")
}

data class RepeatRule(
    val freq: Freq,
    val interval: Int = 1,
    val weekDays: Set<DayOfWeek> = emptySet(),   // weekly only; empty = the start day
    val monthlyByWeekday: Boolean = false,       // monthly: "on the third Tuesday" instead of "on day 15"
    val endDate: LocalDate? = null,              // ends on this date…
    val count: Int? = null,                      // …or after this many times (neither = never ends)
)

/** The quick choices Google offers, worked out from the event's start date. */
enum class RepeatPreset { NONE, DAILY, WEEKLY, MONTHLY, YEARLY, WEEKDAYS, CUSTOM }

private val ordinals = listOf("first", "second", "third", "fourth", "fifth")

private fun DayOfWeek.full() = getDisplayName(TextStyle.FULL, Locale.getDefault())
private fun DayOfWeek.short() = getDisplayName(TextStyle.SHORT, Locale.getDefault())
private fun DayOfWeek.code() = name.take(2) // MO, TU, …

private fun weekOfMonth(date: LocalDate) = (date.dayOfMonth - 1) / 7 + 1
private fun isLastWeekday(date: LocalDate) = date.dayOfMonth + 7 > date.lengthOfMonth()

private fun weekdayOfMonthText(date: LocalDate): String {
    val n = weekOfMonth(date)
    val which = if (n >= 5 || (n == 4 && isLastWeekday(date))) "last" else ordinals[n - 1]
    return "the $which ${date.dayOfWeek.full()}"
}

fun presetRule(preset: RepeatPreset, start: LocalDate): RepeatRule? = when (preset) {
    RepeatPreset.NONE, RepeatPreset.CUSTOM -> null
    RepeatPreset.DAILY -> RepeatRule(Freq.DAILY)
    RepeatPreset.WEEKLY -> RepeatRule(Freq.WEEKLY, weekDays = setOf(start.dayOfWeek))
    RepeatPreset.MONTHLY -> RepeatRule(Freq.MONTHLY, monthlyByWeekday = true)
    RepeatPreset.YEARLY -> RepeatRule(Freq.YEARLY)
    RepeatPreset.WEEKDAYS -> RepeatRule(
        Freq.WEEKLY,
        weekDays = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY),
    )
}

fun presetLabel(preset: RepeatPreset, start: LocalDate): String = when (preset) {
    RepeatPreset.NONE -> "Does not repeat"
    RepeatPreset.DAILY -> "Daily"
    RepeatPreset.WEEKLY -> "Weekly on ${start.dayOfWeek.full()}"
    RepeatPreset.MONTHLY -> "Monthly on ${weekdayOfMonthText(start)}"
    RepeatPreset.YEARLY -> "Annually on ${start.format(DateTimeFormatter.ofPattern("MMMM d"))}"
    RepeatPreset.WEEKDAYS -> "Every weekday (Monday to Friday)"
    RepeatPreset.CUSTOM -> "Custom…"
}

/** Plain-English summary, e.g. "Every 2 weeks on Mon, Wed, until Jan 31, 2027". */
fun RepeatRule.describe(start: LocalDate): String {
    val every = if (interval == 1) {
        when (freq) { Freq.DAILY -> "Daily"; Freq.WEEKLY -> "Weekly"; Freq.MONTHLY -> "Monthly"; Freq.YEARLY -> "Annually" }
    } else "Every $interval ${freq.unit}s"
    val on = when (freq) {
        Freq.WEEKLY -> " on " + days(start).sortedBy { it.value }.joinToString(", ") { it.short() }
        Freq.MONTHLY -> if (monthlyByWeekday) " on ${weekdayOfMonthText(start)}" else " on day ${start.dayOfMonth}"
        Freq.YEARLY -> " on " + start.format(DateTimeFormatter.ofPattern("MMMM d"))
        Freq.DAILY -> ""
    }
    val ends = when {
        endDate != null -> ", until " + endDate.format(DateTimeFormatter.ofPattern("MMM d, yyyy"))
        count != null -> ", $count times"
        else -> ""
    }
    return every + on + ends
}

private fun RepeatRule.days(start: LocalDate) = weekDays.ifEmpty { setOf(start.dayOfWeek) }

/** The RRULE text Android, Google and Outlook all understand. */
fun RepeatRule.toRRule(start: LocalDateTime, allDay: Boolean): String {
    val parts = mutableListOf("FREQ=${freq.rrule}")
    if (interval > 1) parts += "INTERVAL=$interval"
    val date = start.toLocalDate()
    when (freq) {
        Freq.WEEKLY -> parts += "BYDAY=" + days(date).sortedBy { it.value }.joinToString(",") { it.code() }
        Freq.MONTHLY -> parts += if (monthlyByWeekday) {
            val n = if (weekOfMonth(date) >= 5 || (weekOfMonth(date) == 4 && isLastWeekday(date))) -1 else weekOfMonth(date)
            "BYDAY=$n${date.dayOfWeek.code()}"
        } else "BYMONTHDAY=${date.dayOfMonth}"
        else -> {}
    }
    when {
        endDate != null -> parts += if (allDay) {
            "UNTIL=" + endDate.format(DateTimeFormatter.BASIC_ISO_DATE)
        } else {
            // Last moment of the end day, in UTC.
            val until = endDate.plusDays(1).atStartOfDay(ZoneId.systemDefault()).minusSeconds(1)
                .withZoneSameInstant(ZoneOffset.UTC)
            "UNTIL=" + until.format(DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'"))
        }
        count != null -> parts += "COUNT=$count"
    }
    return parts.joinToString(";")
}

// ---------- The "Repeat" control on the event form ----------

@Composable
fun RepeatPicker(
    start: LocalDate,
    preset: RepeatPreset,
    custom: RepeatRule?,
    onChange: (RepeatPreset, RepeatRule?) -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    var customOpen by remember { mutableStateOf(false) }

    val label = if (preset == RepeatPreset.CUSTOM && custom != null) custom.describe(start) else presetLabel(preset, start)

    Box {
        OutlinedButton(onClick = { menuOpen = true }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
            Text("$label  ▾")
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            RepeatPreset.entries.forEach { p ->
                DropdownMenuItem(
                    text = { Text(presetLabel(p, start)) },
                    onClick = {
                        menuOpen = false
                        if (p == RepeatPreset.CUSTOM) customOpen = true else onChange(p, null)
                    },
                )
            }
        }
    }

    if (customOpen) {
        CustomRepeatDialog(
            start = start,
            initial = custom ?: presetRule(preset, start) ?: RepeatRule(Freq.WEEKLY, weekDays = setOf(start.dayOfWeek)),
            onDismiss = { customOpen = false },
            onDone = { rule -> customOpen = false; onChange(RepeatPreset.CUSTOM, rule) },
        )
    }
}

@Composable
fun CustomRepeatDialog(start: LocalDate, initial: RepeatRule, onDismiss: () -> Unit, onDone: (RepeatRule) -> Unit) {
    val context = LocalContext.current
    var intervalText by remember { mutableStateOf(initial.interval.toString()) }
    var freq by remember { mutableStateOf(initial.freq) }
    var weekDays by remember { mutableStateOf(initial.weekDays.ifEmpty { setOf(start.dayOfWeek) }) }
    var byWeekday by remember { mutableStateOf(initial.monthlyByWeekday) }
    // 0 = never, 1 = on a date, 2 = after a number of times
    var endsMode by remember { mutableStateOf(if (initial.endDate != null) 1 else if (initial.count != null) 2 else 0) }
    var endDate by remember { mutableStateOf(initial.endDate ?: start.plusMonths(3)) }
    var countText by remember { mutableStateOf((initial.count ?: 13).toString()) }
    var unitMenu by remember { mutableStateOf(false) }

    val interval = intervalText.toIntOrNull()?.coerceIn(1, 99)
    val count = countText.toIntOrNull()?.coerceIn(1, 999)
    val valid = interval != null && (endsMode != 2 || count != null) && (freq != Freq.WEEKLY || weekDays.isNotEmpty())

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Custom repeat") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("Repeat every", fontWeight = FontWeight.SemiBold)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = intervalText, onValueChange = { intervalText = it.filter(Char::isDigit).take(2) },
                        singleLine = true, modifier = Modifier.width(72.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                    Box {
                        OutlinedButton(onClick = { unitMenu = true }) {
                            Text(freq.unit + (if ((interval ?: 1) > 1) "s" else "") + "  ▾")
                        }
                        DropdownMenu(expanded = unitMenu, onDismissRequest = { unitMenu = false }) {
                            Freq.entries.forEach { f ->
                                DropdownMenuItem(text = { Text(f.unit) }, onClick = { freq = f; unitMenu = false })
                            }
                        }
                    }
                }

                if (freq == Freq.WEEKLY) {
                    Text("Repeat on", fontWeight = FontWeight.SemiBold)
                    val order = listOf(DayOfWeek.SUNDAY) + DayOfWeek.values().filter { it != DayOfWeek.SUNDAY }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        order.forEach { d ->
                            val on = d in weekDays
                            Box(
                                Modifier
                                    .size(34.dp)
                                    .background(if (on) Blue else SoftBackground, CircleShape)
                                    .clickable { weekDays = if (on) weekDays - d else weekDays + d },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    d.getDisplayName(TextStyle.NARROW, Locale.getDefault()),
                                    color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }

                if (freq == Freq.MONTHLY) {
                    RadioRow("Monthly on day ${start.dayOfMonth}", !byWeekday) { byWeekday = false }
                    RadioRow("Monthly on ${weekdayOfMonthText(start)}", byWeekday) { byWeekday = true }
                }

                Text("Ends", fontWeight = FontWeight.SemiBold)
                RadioRow("Never", endsMode == 0) { endsMode = 0 }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioRow("On", endsMode == 1) { endsMode = 1 }
                    TextButton(onClick = {
                        endsMode = 1
                        DatePickerDialog(context, { _, y, m, d -> endDate = LocalDate.of(y, m + 1, d) },
                            endDate.year, endDate.monthValue - 1, endDate.dayOfMonth).show()
                    }) { Text(endDate.format(DateTimeFormatter.ofPattern("MMM d, yyyy"))) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioRow("After", endsMode == 2) { endsMode = 2 }
                    OutlinedTextField(
                        value = countText, onValueChange = { countText = it.filter(Char::isDigit).take(3); endsMode = 2 },
                        singleLine = true, modifier = Modifier.width(80.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                    Text("  times")
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                onDone(
                    RepeatRule(
                        freq = freq,
                        interval = interval ?: 1,
                        weekDays = if (freq == Freq.WEEKLY) weekDays else emptySet(),
                        monthlyByWeekday = freq == Freq.MONTHLY && byWeekday,
                        endDate = if (endsMode == 1) endDate else null,
                        count = if (endsMode == 2) count else null,
                    )
                )
            }) { Text("Done") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun RadioRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = onClick)
        Text(label)
    }
}
