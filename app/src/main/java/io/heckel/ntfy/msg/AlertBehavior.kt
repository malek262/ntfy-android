package io.heckel.ntfy.msg

import io.heckel.ntfy.db.ALERT_MODE_ALWAYS_WAKE
import io.heckel.ntfy.db.ALERT_MODE_FULL_SCREEN_ONLY
import io.heckel.ntfy.db.ALERT_MODE_SILENT

enum class AlertMode {
    SILENT,      // Regular notification, screen is not woken
    WAKE,        // Regular notification, screen is lit up briefly
    FULL_SCREEN  // Full-screen alert takeover
}

/**
 * Resolves how an incoming notification should alert the user. Pure logic, unit tested.
 *
 * @param channelOverride per-channel override (ALERT_MODE_*), ALERT_MODE_USE_GLOBAL if unset
 * @param wakeScreen global "wake screen on arrival" toggle for the notification priority
 * @param fullScreen global "full-screen alert takeover" toggle for the notification priority
 */
object AlertBehavior {
    fun resolve(channelOverride: Int, wakeScreen: Boolean, fullScreen: Boolean): AlertMode {
        return when (channelOverride) {
            ALERT_MODE_SILENT -> AlertMode.SILENT
            ALERT_MODE_FULL_SCREEN_ONLY -> AlertMode.FULL_SCREEN
            ALERT_MODE_ALWAYS_WAKE -> if (fullScreen) AlertMode.FULL_SCREEN else AlertMode.WAKE
            else -> when {
                fullScreen -> AlertMode.FULL_SCREEN
                wakeScreen -> AlertMode.WAKE
                else -> AlertMode.SILENT
            }
        }
    }

    fun normalizePriority(priority: Int): Int = priority.coerceIn(1, 5)
}
