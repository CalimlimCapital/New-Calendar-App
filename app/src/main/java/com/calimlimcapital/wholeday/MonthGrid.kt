package com.calimlimcapital.wholeday

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * A calm calendar grid: just the day numbers, with up to three small dots for days that have
 * events. Shows whole weeks (Sunday to Saturday) from [firstDay] up to [dayAfterLast]; days
 * outside that span are left blank. Tap a day to see its events listed underneath.
 */
@Composable
fun CalendarGrid(
    startOnFirstDay: Boolean,
    firstDay: LocalDate,
    dayAfterLast: LocalDate,
    today: LocalDate,
    selected: LocalDate,
    dotsByDay: Map<LocalDate, List<Int>>,
    clashDays: Set<LocalDate>,
    prevLabel: String,
    nextLabel: String,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onToday: (() -> Unit)?,
    onSelect: (LocalDate) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        StepRow(prevLabel, nextLabel, onPrev, onNext, onToday)
        // Weeks starting today begin each row on today's weekday; months begin on Sunday.
        val leading = if (startOnFirstDay) 0 else firstDay.dayOfWeek.value % 7 // Sunday = 0
        val gridStart = firstDay.minusDays(leading.toLong())
        Row(Modifier.fillMaxWidth()) {
            for (i in 0 until 7) {
                Text(
                    gridStart.plusDays(i.toLong()).dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault()), // "Wed", not "W": clearer when weeks start mid-week
                    color = Grey, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.weight(1f),
                )
            }
        }
        val spansMonths = firstDay.month != dayAfterLast.minusDays(1).month
        val days = java.time.temporal.ChronoUnit.DAYS.between(gridStart, dayAfterLast).toInt()
        val rows = (days + 6) / 7
        for (r in 0 until rows) {
            Row(Modifier.fillMaxWidth()) {
                for (c in 0 until 7) {
                    val date = gridStart.plusDays((r * 7 + c).toLong())
                    Box(Modifier.weight(1f).height(48.dp), contentAlignment = Alignment.Center) {
                        if (!date.isBefore(firstDay) && date.isBefore(dayAfterLast)) {
                            DayCell(date, date == today, date == selected, dotsByDay[date].orEmpty(), date in clashDays, spansMonths) { onSelect(date) }
                        }
                    }
                }
            }
        }
    }
}

private val cellLabel = DateTimeFormatter.ofPattern("EEEE, MMMM d")

@Composable
private fun DayCell(
    date: LocalDate, isToday: Boolean, isSelected: Boolean, dots: List<Int>, hasClash: Boolean,
    showMonthOnFirst: Boolean, onClick: () -> Unit,
) {
    val label = if (showMonthOnFirst && date.dayOfMonth == 1) date.format(DateTimeFormatter.ofPattern("MMM d")) else date.dayOfMonth.toString()
    val primary = MaterialTheme.colorScheme.primary
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clickable(onClick = onClick)
            .semantics {
                contentDescription = date.format(cellLabel) +
                    (if (dots.isEmpty()) ", no events" else ", ${dots.size} or more events") +
                    (if (hasClash) ", has a clash" else "")
            }
            .padding(4.dp),
    ) {
        Box(
            Modifier
                .size(32.dp)
                .then(if (isToday) Modifier.background(primary, CircleShape) else Modifier)
                .then(if (isSelected && !isToday) Modifier.border(2.dp, primary, CircleShape) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                // The 1st of a month gets its month name when the grid spans two months.
                label,
                fontSize = if (label.length > 2) 11.sp else 14.sp,
                maxLines = 1,
                color = if (isToday) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.height(8.dp).padding(top = 3.dp)) {
            dots.take(3).forEach { color ->
                Box(Modifier.size(5.dp).background(if (hasClash) Red else Color(color), CircleShape))
            }
        }
    }
}

/** "‹ Prev week   Today   Next week ›" – Today only shows once you've moved away. */
@Composable
fun StepRow(prevLabel: String, nextLabel: String, onPrev: () -> Unit, onNext: () -> Unit, onToday: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onPrev) { Text("‹  $prevLabel") }
        Spacer(Modifier.weight(1f))
        if (onToday != null) TextButton(onClick = onToday) { Text("Today") }
        Spacer(Modifier.weight(1f))
        TextButton(onClick = onNext) { Text("$nextLabel  ›") }
    }
}
