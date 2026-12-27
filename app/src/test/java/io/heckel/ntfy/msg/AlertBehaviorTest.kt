package io.heckel.ntfy.msg

import io.heckel.ntfy.db.ALERT_MODE_ALWAYS_WAKE
import io.heckel.ntfy.db.ALERT_MODE_FULL_SCREEN_ONLY
import io.heckel.ntfy.db.ALERT_MODE_SILENT
import io.heckel.ntfy.db.ALERT_MODE_USE_GLOBAL
import org.junit.Assert.assertEquals
import org.junit.Test

class AlertBehaviorTest {

    // --- resolve(): global settings (no channel override) ---

    @Test
    fun globalSilentWhenNothingEnabled() {
        assertEquals(AlertMode.SILENT, AlertBehavior.resolve(ALERT_MODE_USE_GLOBAL, wakeScreen = false, fullScreen = false))
    }

    @Test
    fun globalWakeWhenOnlyWakeScreenEnabled() {
        assertEquals(AlertMode.WAKE, AlertBehavior.resolve(ALERT_MODE_USE_GLOBAL, wakeScreen = true, fullScreen = false))
    }

    @Test
    fun globalFullScreenWhenOnlyFullScreenEnabled() {
        assertEquals(AlertMode.FULL_SCREEN, AlertBehavior.resolve(ALERT_MODE_USE_GLOBAL, wakeScreen = false, fullScreen = true))
    }

    @Test
    fun globalFullScreenWinsOverWakeScreen() {
        assertEquals(AlertMode.FULL_SCREEN, AlertBehavior.resolve(ALERT_MODE_USE_GLOBAL, wakeScreen = true, fullScreen = true))
    }

    // --- resolve(): per-channel overrides ---

    @Test
    fun silentOverrideWinsOverEverything() {
        assertEquals(AlertMode.SILENT, AlertBehavior.resolve(ALERT_MODE_SILENT, wakeScreen = false, fullScreen = false))
        assertEquals(AlertMode.SILENT, AlertBehavior.resolve(ALERT_MODE_SILENT, wakeScreen = true, fullScreen = false))
        assertEquals(AlertMode.SILENT, AlertBehavior.resolve(ALERT_MODE_SILENT, wakeScreen = false, fullScreen = true))
        assertEquals(AlertMode.SILENT, AlertBehavior.resolve(ALERT_MODE_SILENT, wakeScreen = true, fullScreen = true))
    }

    @Test
    fun fullScreenOnlyOverrideWinsOverEverything() {
        assertEquals(AlertMode.FULL_SCREEN, AlertBehavior.resolve(ALERT_MODE_FULL_SCREEN_ONLY, wakeScreen = false, fullScreen = false))
        assertEquals(AlertMode.FULL_SCREEN, AlertBehavior.resolve(ALERT_MODE_FULL_SCREEN_ONLY, wakeScreen = true, fullScreen = false))
        assertEquals(AlertMode.FULL_SCREEN, AlertBehavior.resolve(ALERT_MODE_FULL_SCREEN_ONLY, wakeScreen = false, fullScreen = true))
        assertEquals(AlertMode.FULL_SCREEN, AlertBehavior.resolve(ALERT_MODE_FULL_SCREEN_ONLY, wakeScreen = true, fullScreen = true))
    }

    @Test
    fun alwaysWakeOverrideWakesEvenWhenGlobalWakeIsOff() {
        assertEquals(AlertMode.WAKE, AlertBehavior.resolve(ALERT_MODE_ALWAYS_WAKE, wakeScreen = false, fullScreen = false))
    }

    @Test
    fun alwaysWakeOverrideWithGlobalWakeStillWakes() {
        assertEquals(AlertMode.WAKE, AlertBehavior.resolve(ALERT_MODE_ALWAYS_WAKE, wakeScreen = true, fullScreen = false))
    }

    @Test
    fun alwaysWakeCombinedWithFullScreenEscalatesToFullScreen() {
        assertEquals(AlertMode.FULL_SCREEN, AlertBehavior.resolve(ALERT_MODE_ALWAYS_WAKE, wakeScreen = false, fullScreen = true))
        assertEquals(AlertMode.FULL_SCREEN, AlertBehavior.resolve(ALERT_MODE_ALWAYS_WAKE, wakeScreen = true, fullScreen = true))
    }

    @Test
    fun unknownOverrideFallsBackToGlobalSettings() {
        assertEquals(AlertMode.SILENT, AlertBehavior.resolve(99, wakeScreen = false, fullScreen = false))
        assertEquals(AlertMode.WAKE, AlertBehavior.resolve(99, wakeScreen = true, fullScreen = false))
        assertEquals(AlertMode.FULL_SCREEN, AlertBehavior.resolve(99, wakeScreen = false, fullScreen = true))
        assertEquals(AlertMode.FULL_SCREEN, AlertBehavior.resolve(99, wakeScreen = true, fullScreen = true))
    }

    // --- normalizePriority() ---

    @Test
    fun normalizePriorityKeepsValidPriorities() {
        assertEquals(1, AlertBehavior.normalizePriority(1))
        assertEquals(2, AlertBehavior.normalizePriority(2))
        assertEquals(3, AlertBehavior.normalizePriority(3))
        assertEquals(4, AlertBehavior.normalizePriority(4))
        assertEquals(5, AlertBehavior.normalizePriority(5))
    }

    @Test
    fun normalizePriorityClampsTooLow() {
        assertEquals(1, AlertBehavior.normalizePriority(0))
        assertEquals(1, AlertBehavior.normalizePriority(-1))
        assertEquals(1, AlertBehavior.normalizePriority(-100))
        assertEquals(1, AlertBehavior.normalizePriority(Int.MIN_VALUE))
    }

    @Test
    fun normalizePriorityClampsTooHigh() {
        assertEquals(5, AlertBehavior.normalizePriority(6))
        assertEquals(5, AlertBehavior.normalizePriority(100))
        assertEquals(5, AlertBehavior.normalizePriority(Int.MAX_VALUE))
    }
}
