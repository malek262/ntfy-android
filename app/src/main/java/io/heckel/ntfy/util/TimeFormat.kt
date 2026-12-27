package io.heckel.ntfy.util

import android.content.Context
import android.text.format.DateFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class DayGroup { TODAY, YESTERDAY, OLDER }

/**
 * Date/time presentation for the inbox. Pure functions (no Android framework types other than
 * [is24Hour]) so that the grouping and formatting rules can be unit tested.
 */
object TimeFormat {
    private val TIME_12H: DateTimeFormatter = DateTimeFormatter.ofPattern("hh:mm a", Locale.US)
    private val TIME_24H: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
    private val DATE_SHORT: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d", Locale.US)
    private val DATE_LONG: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)
    private val DATE_WEEKDAY: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.US)

    fun dayGroup(timestampSeconds: Long, nowSeconds: Long, zone: ZoneId = ZoneId.systemDefault()): DayGroup {
        val date = Instant.ofEpochSecond(timestampSeconds).atZone(zone).toLocalDate()
        val today = Instant.ofEpochSecond(nowSeconds).atZone(zone).toLocalDate()
        return when (date) {
            today -> DayGroup.TODAY
            today.minusDays(1) -> DayGroup.YESTERDAY
            else -> DayGroup.OLDER
        }
    }

    fun exactTime(timestampSeconds: Long, use24h: Boolean, zone: ZoneId = ZoneId.systemDefault()): String {
        val time = Instant.ofEpochSecond(timestampSeconds).atZone(zone).toLocalTime()
        return time.format(if (use24h) TIME_24H else TIME_12H)
    }

    // "Dec 17" for the current year, "Dec 17, 2025" for older ones
    fun exactDate(timestampSeconds: Long, nowSeconds: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val dateTime = Instant.ofEpochSecond(timestampSeconds).atZone(zone)
        val sameYear = dateTime.year == Instant.ofEpochSecond(nowSeconds).atZone(zone).year
        return dateTime.format(if (sameYear) DATE_SHORT else DATE_LONG)
    }

    fun fullDate(timestampSeconds: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        return Instant.ofEpochSecond(timestampSeconds).atZone(zone).format(DATE_WEEKDAY)
    }

    fun is24Hour(context: Context): Boolean = DateFormat.is24HourFormat(context)
}
