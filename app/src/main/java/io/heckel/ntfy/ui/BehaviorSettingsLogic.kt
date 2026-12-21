package io.heckel.ntfy.ui

import io.heckel.ntfy.util.PRIORITY_DEFAULT
import io.heckel.ntfy.util.PRIORITY_HIGH
import io.heckel.ntfy.util.PRIORITY_LOW
import io.heckel.ntfy.util.PRIORITY_MAX
import io.heckel.ntfy.util.PRIORITY_MIN
import kotlin.math.abs

/**
 * Pure helper logic of [BehaviorSettingsActivity]: no Android types, no framework dependencies,
 * so it can be unit tested on the JVM. Repository constants are passed in as parameters by the
 * caller, which keeps this file independent of the Android-backed repository class.
 */
object BehaviorSettingsLogic {

    /** Returned when no segment of a control should be shown as selected. */
    const val NO_SEGMENT = -1

    /** Default options of the "Wake duration" control, mirroring Repository.WAKE_DURATION_OPTIONS_SECONDS. */
    val WAKE_DURATION_OPTIONS_SECONDS = listOf(5, 10, 15)

    /** Priorities shown on the screen, most important first. */
    fun priorityOrder(): List<Int> =
        listOf(PRIORITY_MAX, PRIORITY_HIGH, PRIORITY_DEFAULT, PRIORITY_LOW, PRIORITY_MIN)

    /**
     * Index of the selected segment in the [relative, exact12h, exact24h, system] control:
     * 0 = relative, 1 = exact 12h, 2 = exact 24h, 3 = exact, following the system clock format.
     */
    fun timeFormatSegmentIndex(
        stored: Int,
        relative: Int,
        exact12h: Int,
        exact24h: Int,
        system: Int
    ): Int = when (stored) {
        relative -> 0
        exact12h -> 1
        exact24h -> 2
        system -> 3
        else -> 3
    }

    /** Index of the selected segment in the [comfortable, compact] control. */
    fun cardDensitySegmentIndex(stored: Int, comfortable: Int, compact: Int): Int = when (stored) {
        compact -> 1
        comfortable -> 0
        else -> 0
    }

    /** Snaps a stored duration to the closest selectable option. */
    fun normalizeWakeDuration(seconds: Int, options: List<Int> = WAKE_DURATION_OPTIONS_SECONDS): Int {
        if (options.isEmpty()) return seconds
        return options.minByOrNull { abs(it - seconds) } ?: seconds
    }

    /** Index of the segment matching a stored duration, or [NO_SEGMENT] when nothing matches. */
    fun wakeDurationSegmentIndex(seconds: Int, options: List<Int> = WAKE_DURATION_OPTIONS_SECONDS): Int {
        val index = options.indexOf(normalizeWakeDuration(seconds, options))
        return if (index >= 0) index else NO_SEGMENT
    }

    /** Number of Android permissions shown on the screen. */
    const val PERMISSION_TOTAL = 3

    /** Number of Android permissions that are granted, out of the three chips on the screen. */
    fun readyPermissionCount(overlay: Boolean, dnd: Boolean, unrestricted: Boolean): Int =
        listOf(overlay, dnd, unrestricted).count { it }

    /** True once every permission is granted; the counter only turns emerald at that point (H9). */
    fun isPermissionSetComplete(granted: Int): Boolean = granted >= PERMISSION_TOTAL

    /** The duration row is only meaningful while "Wake screen on arrival" is on. */
    fun isWakeDurationRowEnabled(wakeScreen: Boolean): Boolean = wakeScreen
}
