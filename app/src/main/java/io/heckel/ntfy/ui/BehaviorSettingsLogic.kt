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
     * Index of the selected segment in the [relative, exact12h, exact24h] control.
     *
     * The stored default "exact, follow the system clock format" ([system]) deliberately maps to
     * [NO_SEGMENT]: neither 12h nor 24h is highlighted until the user picks one.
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
        system -> NO_SEGMENT
        else -> NO_SEGMENT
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

    /** The duration row is only meaningful while "Wake screen on arrival" is on. */
    fun isWakeDurationRowEnabled(wakeScreen: Boolean): Boolean = wakeScreen
}
