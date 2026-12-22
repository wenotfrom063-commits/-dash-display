package dev.skywalker.dash

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

data class CalEvent(
    val title: String,
    val begin: Long,
    val end: Long,
    val allDay: Boolean,
    val color: Int,
)

object CalendarRepo {
    fun hasPermission(ctx: Context) =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    fun upcoming(ctx: Context, days: Int = 7, max: Int = 6): List<CalEvent> {
        if (!hasPermission(ctx)) return emptyList()
        val now = System.currentTimeMillis()
        val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(builder, now - 24L * 3600_000L)
        ContentUris.appendId(builder, now + days * 24L * 3600_000L)
        val projection = arrayOf(
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.DISPLAY_COLOR,
        )
        val out = mutableListOf<CalEvent>()
        try {
            ctx.contentResolver.query(
                builder.build(), projection, null, null,
                "${CalendarContract.Instances.BEGIN} ASC",
            )?.use { c ->
                val seen = HashSet<String>()
                while (c.moveToNext() && out.size < max) {
                    val end = c.getLong(2)
                    if (end < now) continue
                    // Same event from several calendars (e.g. holiday calendars) -> show once
                    val dedupeKey = (c.getString(0) ?: "").trim().lowercase() + "|" + c.getLong(1)
                    if (!seen.add(dedupeKey)) continue
                    out += CalEvent(
                        title = c.getString(0)?.takeIf { it.isNotBlank() } ?: "(No title)",
                        begin = c.getLong(1),
                        end = end,
                        allDay = c.getInt(3) == 1,
                        color = c.getInt(4),
                    )
                }
            }
        } catch (_: Exception) {
        }
        return out
    }

    fun whenLabel(e: CalEvent): String {
        val zone = if (e.allDay) ZoneOffset.UTC else ZoneId.systemDefault()
        val start = Instant.ofEpochMilli(e.begin).atZone(zone)
        val today = LocalDate.now()
        val d = start.toLocalDate()
        val day = when {
            d.isBefore(today) -> "Now"
            d == today -> "Today"
            d == today.plusDays(1) -> "Tomorrow"
            else -> d.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH))
        }
        if (e.allDay) return "$day · All day"
        val time = start.format(DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH))
        return if (System.currentTimeMillis() in e.begin..e.end) "Now · until " +
            Instant.ofEpochMilli(e.end).atZone(zone).format(DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH))
        else "$day · $time"
    }

    fun isToday(e: CalEvent): Boolean {
        val zone = if (e.allDay) ZoneOffset.UTC else ZoneId.systemDefault()
        return !Instant.ofEpochMilli(e.begin).atZone(zone).toLocalDate().isAfter(LocalDate.now())
    }
}
