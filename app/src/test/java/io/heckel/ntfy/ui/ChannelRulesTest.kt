package io.heckel.ntfy.ui

import io.heckel.ntfy.db.ALERT_MODE_ALWAYS_WAKE
import io.heckel.ntfy.db.ALERT_MODE_FULL_SCREEN_ONLY
import io.heckel.ntfy.db.ALERT_MODE_SILENT
import io.heckel.ntfy.db.ALERT_MODE_USE_GLOBAL
import io.heckel.ntfy.msg.AlertMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelRulesTest {
    private fun rules(mode: Int, granted: Boolean) = channelRules(mode, granted,
        wake = { it >= 4 }, fullScreen = { it == 5 }, duration = { if (it == 1) 5 else 10 })

    @Test fun inheritsAllFivePriorities() {
        val summary = rules(ALERT_MODE_USE_GLOBAL, true)
        assertEquals(listOf(AlertMode.FULL_SCREEN, AlertMode.WAKE, AlertMode.SILENT), summary.groups.keys.toList())
        assertEquals(listOf(5, 4, 3, 2, 1), summary.groups.values.flatten())
        assertFalse(summary.needsPermission)
    }

    @Test fun deniedPermissionUsesWakeAndKeepsDifferentDurations() {
        val summary = rules(ALERT_MODE_FULL_SCREEN_ONLY, false)
        assertTrue(summary.needsPermission)
        assertEquals(mapOf(10 to listOf(5, 4, 3, 2), 5 to listOf(1)), summary.wakeDurations)
    }

    @Test fun noWakeOverrideDoesNotAskForFullScreenAccess() {
        val summary = rules(ALERT_MODE_SILENT, false)
        assertFalse(summary.needsPermission)
        assertEquals(listOf(5, 4, 3, 2, 1), summary.groups[AlertMode.SILENT])
    }

    @Test fun alwaysWakeStillUsesFullScreenWhereEnabled() {
        assertEquals(listOf(5), rules(ALERT_MODE_ALWAYS_WAKE, true).groups[AlertMode.FULL_SCREEN])
    }
}
