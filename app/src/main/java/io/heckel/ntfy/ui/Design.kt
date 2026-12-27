package io.heckel.ntfy.ui

import android.content.Context
import android.graphics.Color
import android.text.format.DateUtils
import android.util.TypedValue
import androidx.annotation.ColorInt
import androidx.core.content.ContextCompat
import io.heckel.ntfy.R
import io.heckel.ntfy.db.Repository
import io.heckel.ntfy.util.DayGroup
import io.heckel.ntfy.util.PRIORITY_DEFAULT
import io.heckel.ntfy.util.PRIORITY_HIGH
import io.heckel.ntfy.util.PRIORITY_MAX
import io.heckel.ntfy.util.TimeFormat

/**
 * Single source of truth for the executive dark design tokens (colors, channel accents,
 * timestamp formatting). Colors resolve to res/values/colors_design.xml.
 */
object Design {
    data class Accent(val key: String, val label: String, @ColorInt val color: Int)

    @ColorInt fun background(context: Context): Int = color(context, R.color.exec_background)
    @ColorInt fun surface(context: Context): Int = color(context, R.color.exec_surface)
    @ColorInt fun surfaceLow(context: Context): Int = color(context, R.color.exec_surface_low)
    @ColorInt fun surfaceNested(context: Context): Int = color(context, R.color.exec_surface_nested)
    @ColorInt fun surfaceHigh(context: Context): Int = color(context, R.color.exec_surface_high)
    @ColorInt fun surfaceHighest(context: Context): Int = color(context, R.color.exec_surface_highest)
    @ColorInt fun border(context: Context): Int = color(context, R.color.exec_border)
    @ColorInt fun textPrimary(context: Context): Int = color(context, R.color.exec_text_primary)
    @ColorInt fun textSecondary(context: Context): Int = color(context, R.color.exec_text_secondary)
    @ColorInt fun textMetadata(context: Context): Int = color(context, R.color.exec_text_metadata)
    @ColorInt fun textOnAccent(context: Context): Int = color(context, R.color.exec_text_on_accent)
    @ColorInt fun borderStrong(context: Context): Int = color(context, R.color.exec_border_strong)
    @ColorInt fun divider(context: Context): Int = color(context, R.color.exec_divider)

    // Accent (green) and semantic state colors
    @ColorInt fun accent(context: Context): Int = color(context, R.color.exec_accent)
    @ColorInt fun accentBright(context: Context): Int = color(context, R.color.exec_accent_bright)
    @ColorInt fun accentContainer(context: Context): Int = color(context, R.color.exec_accent_container)
    @ColorInt fun accentOnContainer(context: Context): Int = color(context, R.color.exec_accent_on_container)
    @ColorInt fun accentDim(context: Context): Int = color(context, R.color.exec_accent_dim)
    @ColorInt fun danger(context: Context): Int = color(context, R.color.exec_danger)
    @ColorInt fun warning(context: Context): Int = color(context, R.color.exec_warning)

    @ColorInt
    fun priorityColor(context: Context, priority: Int): Int = when (priority) {
        PRIORITY_MAX -> color(context, R.color.exec_priority_urgent)
        PRIORITY_HIGH -> color(context, R.color.exec_priority_high)
        PRIORITY_DEFAULT -> color(context, R.color.exec_priority_default)
        2 -> color(context, R.color.exec_priority_low)
        else -> color(context, R.color.exec_priority_min)
    }

    @ColorInt fun priorityUrgentContainer(context: Context): Int = color(context, R.color.exec_priority_urgent_container)
    @ColorInt fun priorityUrgentOn(context: Context): Int = color(context, R.color.exec_priority_urgent_on)
    @ColorInt fun priorityUrgentBorder(context: Context): Int = color(context, R.color.exec_priority_urgent_border)
    @ColorInt fun priorityHighContainer(context: Context): Int = color(context, R.color.exec_priority_high_container)

    fun priorityLabel(context: Context, priority: Int): String = context.getString(
        when (priority) {
            PRIORITY_MAX -> R.string.exec_priority_urgent
            PRIORITY_HIGH -> R.string.exec_priority_high
            PRIORITY_DEFAULT -> R.string.exec_priority_default
            2 -> R.string.exec_priority_low
            else -> R.string.exec_priority_min
        }
    )

    // Curated, muted channel accents. No blue/purple/neon tones on purpose.
    fun channelAccents(context: Context): List<Accent> = listOf(
        Accent("slate", context.getString(R.string.exec_accent_slate), color(context, R.color.exec_accent_slate)),
        Accent("sage", context.getString(R.string.exec_accent_sage), color(context, R.color.exec_accent_sage)),
        Accent("sand", context.getString(R.string.exec_accent_sand), color(context, R.color.exec_accent_sand)),
        Accent("clay", context.getString(R.string.exec_accent_clay), color(context, R.color.exec_accent_clay)),
        Accent("terracotta", context.getString(R.string.exec_accent_terracotta), color(context, R.color.exec_accent_terracotta)),
        Accent("rose", context.getString(R.string.exec_accent_rose), color(context, R.color.exec_accent_rose)),
        Accent("olive", context.getString(R.string.exec_accent_olive), color(context, R.color.exec_accent_olive)),
        Accent("sea", context.getString(R.string.exec_accent_sea), color(context, R.color.exec_accent_sea))
    )

    // Channel accent as stored in the database ("#RRGGBB"); falls back to the neutral slate tone
    @ColorInt
    fun channelAccent(context: Context, hex: String?): Int {
        if (hex.isNullOrBlank()) {
            return color(context, R.color.exec_accent_slate)
        }
        return try {
            Color.parseColor(hex)
        } catch (_: IllegalArgumentException) {
            color(context, R.color.exec_accent_slate)
        }
    }

    // Timestamp for cards, honoring the user's date/time format preference
    fun formatTimestamp(context: Context, timestampSeconds: Long): String {
        val now = System.currentTimeMillis() / 1000
        val format = Repository.getInstance(context).getTimeFormat()
        return if (format == Repository.TIME_FORMAT_RELATIVE) {
            relative(context, timestampSeconds, now)
        } else {
            formatExact(context, timestampSeconds, now)
        }
    }

    // "Today • 04:32 AM" / "Yesterday • 11:05 PM" / "Dec 15 • 09:14"
    fun formatExact(context: Context, timestampSeconds: Long, nowSeconds: Long = System.currentTimeMillis() / 1000): String {
        val time = formatClock(context, timestampSeconds, exact = true)
        return "${dayLabel(context, timestampSeconds, nowSeconds)} • $time"
    }

    // Time only ("04:32 AM"), used inside a day group whose header already names the day
    fun formatClock(context: Context, timestampSeconds: Long, exact: Boolean = false): String {
        if (!exact && Repository.getInstance(context).getTimeFormat() == Repository.TIME_FORMAT_RELATIVE) {
            return relative(context, timestampSeconds, System.currentTimeMillis() / 1000)
        }
        val use24h = when (Repository.getInstance(context).getTimeFormat()) {
            Repository.TIME_FORMAT_EXACT_12H -> false
            Repository.TIME_FORMAT_EXACT_24H -> true
            else -> TimeFormat.is24Hour(context)
        }
        return TimeFormat.exactTime(timestampSeconds, use24h)
    }

    // Section header for date separators: "Today", "Yesterday", "Dec 17, 2026"
    fun dayLabel(context: Context, timestampSeconds: Long, nowSeconds: Long = System.currentTimeMillis() / 1000): String {
        return when (TimeFormat.dayGroup(timestampSeconds, nowSeconds)) {
            DayGroup.TODAY -> context.getString(R.string.exec_time_today)
            DayGroup.YESTERDAY -> context.getString(R.string.exec_time_yesterday)
            DayGroup.OLDER -> TimeFormat.fullDate(timestampSeconds)
        }
    }

    fun relative(context: Context, timestampSeconds: Long, nowSeconds: Long = System.currentTimeMillis() / 1000): String {
        return DateUtils.getRelativeTimeSpanString(
            timestampSeconds * 1000,
            nowSeconds * 1000,
            DateUtils.MINUTE_IN_MILLIS,
            DateUtils.FORMAT_ABBREV_RELATIVE
        ).toString()
    }

    fun dp(context: Context, value: Int): Int {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), context.resources.displayMetrics).toInt()
    }

    @ColorInt
    private fun color(context: Context, resId: Int): Int = ContextCompat.getColor(context, resId)
}
