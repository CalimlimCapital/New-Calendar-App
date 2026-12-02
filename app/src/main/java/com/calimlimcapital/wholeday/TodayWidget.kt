package com.calimlimcapital.wholeday

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** One line in the widget. */
private data class WidgetEvent(val time: String, val title: String, val color: Int, val clash: Boolean)

/** Home screen widget: the rest of today's events, across every shown calendar. */
class TodayWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val hasAccess = context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
        val events = if (hasAccess) loadToday(context) else emptyList()
        val heading = LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE, MMM d"))
        provideContent {
            GlanceTheme { Content(heading, events, hasAccess) }
        }
    }

    private fun loadToday(context: Context): List<WidgetEvent> {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val start = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val now = System.currentTimeMillis()
        val hidden = hiddenCalendars(context)
        val all = runCatching { PhoneCalendarReader.events(context, start, end) }.getOrDefault(emptyList())
            .filter { it.calendarId.toString() !in hidden }
        val clashes = findConflicts(all)
        val timeFormat = DateTimeFormatter.ofPattern("h:mm a")
        return all
            .filter { it.allDay || it.end > now } // Hide what's already finished.
            .sortedWith(compareBy({ !it.allDay }, { it.begin }))
            .map {
                WidgetEvent(
                    time = if (it.allDay) "All day" else Instant.ofEpochMilli(it.begin).atZone(zone).format(timeFormat),
                    title = it.title,
                    color = it.color,
                    clash = it in clashes,
                )
            }
    }

    @Composable
    private fun Content(heading: String, events: List<WidgetEvent>, hasAccess: Boolean) {
        val onSurface = GlanceTheme.colors.onSurface
        val muted = GlanceTheme.colors.onSurfaceVariant
        Column(
            GlanceModifier
                .fillMaxSize()
                .background(GlanceTheme.colors.widgetBackground)
                .cornerRadius(20.dp)
                .padding(14.dp)
                .clickable(actionStartActivity<MainActivity>()),
        ) {
            Text("Today", style = TextStyle(color = onSurface, fontSize = 16.sp, fontWeight = FontWeight.Normal))
            Text(heading, style = TextStyle(color = muted, fontSize = 12.sp))
            Spacer(GlanceModifier.height(8.dp))
            when {
                !hasAccess -> Text("Open Wholeday to connect your calendars.", style = TextStyle(color = muted, fontSize = 13.sp))
                events.isEmpty() -> Text("Nothing else today.", style = TextStyle(color = muted, fontSize = 13.sp))
                else -> LazyColumn {
                    items(events) { ev ->
                        Row(
                            GlanceModifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                ev.time,
                                style = TextStyle(
                                    color = if (ev.clash) ColorProvider(Color(0xFFDC2626)) else muted,
                                    fontSize = 12.sp,
                                    fontWeight = if (ev.clash) FontWeight.Bold else FontWeight.Normal,
                                ),
                                modifier = GlanceModifier.width(64.dp),
                            )
                            Box(GlanceModifier.size(8.dp).cornerRadius(4.dp).background(Color(ev.color))) {}
                            Spacer(GlanceModifier.width(8.dp))
                            Text(ev.title, style = TextStyle(color = onSurface, fontSize = 13.sp), maxLines = 1)
                        }
                    }
                }
            }
        }
    }

    companion object {
        /** Refresh every Wholeday widget on the home screen. */
        suspend fun refresh(context: Context) {
            runCatching { TodayWidget().updateAll(context) }
        }
    }
}

class TodayWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TodayWidget()
}
