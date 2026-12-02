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
import java.time.YearMonth
import java.time.format.DateTimeFormatter

/**
 * A calm month grid: just the day numbers, with up to three small dots for days that have
 * events. Tap a day to see its events listed underneath.
 */
@Composable
fun MonthGrid(
    month: YearMonth,
    today: LocalDate,
    selected: LocalDate,
    dotsByDay: Map<LocalDate, List<Int>>,
    clashDays: Set<LocalDate>,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSelect: (LocalDate) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onPrev) { Text("‹  Prev") }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onNext) { Text("Next  ›") }
        }
        // Weekday initials, Sunday first.
        Row(Modifier.fillMaxWidth()) {
            listOf("S", "M", "T", "W", "T", "F", "S").forEach {
                Text(it, color = Grey, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            }
        }
        val first = month.atDay(1)
        val leading = first.dayOfWeek.value % 7 // Sunday = 0
        val cells = leading + month.lengthOfMonth()
        val rows = (cells + 6) / 7
        for (r in 0 until rows) {
            Row(Modifier.fillMaxWidth()) {
                for (c in 0 until 7) {
                    val index = r * 7 + c - leading
                    Box(Modifier.weight(1f).height(48.dp), contentAlignment = Alignment.Center) {
                        if (index in 0 until month.lengthOfMonth()) {
                            val date = month.atDay(index + 1)
                            DayCell(date, date == today, date == selected, dotsByDay[date].orEmpty(), date in clashDays) { onSelect(date) }
                        }
                    }
                }
            }
        }
    }
}

private val cellLabel = DateTimeFormatter.ofPattern("EEEE, MMMM d")

@Composable
private fun DayCell(date: LocalDate, isToday: Boolean, isSelected: Boolean, dots: List<Int>, hasClash: Boolean, onClick: () -> Unit) {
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
                date.dayOfMonth.toString(),
                fontSize = 14.sp,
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

/** Which month the grid shows for a given offset from this month. */
fun monthFor(today: LocalDate, offset: Int): YearMonth = YearMonth.from(today).plusMonths(offset.toLong())
