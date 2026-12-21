package io.heckel.ntfy.ui

import io.heckel.ntfy.util.PRIORITY_DEFAULT
import io.heckel.ntfy.util.PRIORITY_HIGH
import io.heckel.ntfy.util.PRIORITY_LOW
import io.heckel.ntfy.util.PRIORITY_MAX
import io.heckel.ntfy.util.PRIORITY_MIN
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BehaviorSettingsLogicTest {

    // Mirrors of the Repository constants the activity passes in
    private val relative = 0
    private val exactSystem = 1
    private val exact12h = 2
    private val exact24h = 3
    private val comfortable = 0
    private val compact = 1

    // --- priorityOrder() ---

    @Test
    fun priorityOrderIsHighestFirst() {
        assertEquals(
            listOf(PRIORITY_MAX, PRIORITY_HIGH, PRIORITY_DEFAULT, PRIORITY_LOW, PRIORITY_MIN),
            BehaviorSettingsLogic.priorityOrder()
        )
    }

    @Test
    fun priorityOrderCoversEveryLevelExactlyOnce() {
        val order = BehaviorSettingsLogic.priorityOrder()
        assertEquals(5, order.size)
        assertEquals(5, order.toSet().size)
        assertEquals(setOf(1, 2, 3, 4, 5), order.toSet())
    }

    // --- timeFormatSegmentIndex() ---

    @Test
    fun relativeMapsToFirstSegment() {
        assertEquals(
            0,
            BehaviorSettingsLogic.timeFormatSegmentIndex(relative, relative, exact12h, exact24h, exactSystem)
        )
    }

    @Test
    fun exact12hMapsToSecondSegment() {
        assertEquals(
            1,
            BehaviorSettingsLogic.timeFormatSegmentIndex(exact12h, relative, exact12h, exact24h, exactSystem)
        )
    }

    @Test
    fun exact24hMapsToThirdSegment() {
        assertEquals(
            2,
            BehaviorSettingsLogic.timeFormatSegmentIndex(exact24h, relative, exact12h, exact24h, exactSystem)
        )
    }

    @Test
    fun systemFormatSelectsFourthSegment() {
        assertEquals(
            3,
            BehaviorSettingsLogic.timeFormatSegmentIndex(exactSystem, relative, exact12h, exact24h, exactSystem)
        )
    }

    @Test
    fun unknownFormatFallsBackToSystemSegment() {
        assertEquals(
            3,
            BehaviorSettingsLogic.timeFormatSegmentIndex(42, relative, exact12h, exact24h, exactSystem)
        )
    }

    // --- cardDensitySegmentIndex() ---

    @Test
    fun comfortableDensityMapsToFirstSegment() {
        assertEquals(0, BehaviorSettingsLogic.cardDensitySegmentIndex(comfortable, comfortable, compact))
    }

    @Test
    fun compactDensityMapsToSecondSegment() {
        assertEquals(1, BehaviorSettingsLogic.cardDensitySegmentIndex(compact, comfortable, compact))
    }

    @Test
    fun unknownDensityFallsBackToComfortable() {
        assertEquals(0, BehaviorSettingsLogic.cardDensitySegmentIndex(99, comfortable, compact))
    }

    // --- normalizeWakeDuration() ---

    @Test
    fun supportedDurationsAreKept() {
        assertEquals(5, BehaviorSettingsLogic.normalizeWakeDuration(5))
        assertEquals(10, BehaviorSettingsLogic.normalizeWakeDuration(10))
        assertEquals(15, BehaviorSettingsLogic.normalizeWakeDuration(15))
    }

    @Test
    fun unsupportedDurationsSnapToClosestOption() {
        assertEquals(5, BehaviorSettingsLogic.normalizeWakeDuration(1))
        assertEquals(5, BehaviorSettingsLogic.normalizeWakeDuration(6))
        assertEquals(10, BehaviorSettingsLogic.normalizeWakeDuration(9))
        assertEquals(10, BehaviorSettingsLogic.normalizeWakeDuration(11))
        assertEquals(15, BehaviorSettingsLogic.normalizeWakeDuration(14))
        assertEquals(15, BehaviorSettingsLogic.normalizeWakeDuration(60))
        assertEquals(5, BehaviorSettingsLogic.normalizeWakeDuration(0))
        assertEquals(5, BehaviorSettingsLogic.normalizeWakeDuration(-30))
    }

    @Test
    fun normalizeWakeDurationHonorsCustomOptions() {
        val options = listOf(20, 40)
        assertEquals(20, BehaviorSettingsLogic.normalizeWakeDuration(21, options))
        assertEquals(40, BehaviorSettingsLogic.normalizeWakeDuration(39, options))
    }

    @Test
    fun normalizeWakeDurationWithoutOptionsReturnsInput() {
        assertEquals(7, BehaviorSettingsLogic.normalizeWakeDuration(7, emptyList()))
    }

    @Test
    fun defaultOptionsMatchTheThreeSegmentControl() {
        assertEquals(listOf(5, 10, 15), BehaviorSettingsLogic.WAKE_DURATION_OPTIONS_SECONDS)
    }

    // --- isWakeDurationRowEnabled() ---

    @Test
    fun durationRowFollowsWakeScreenToggle() {
        assertTrue(BehaviorSettingsLogic.isWakeDurationRowEnabled(true))
        assertFalse(BehaviorSettingsLogic.isWakeDurationRowEnabled(false))
    }

    // --- wakeDurationSegmentIndex() ---

    @Test
    fun supportedDurationsMapToTheirSegment() {
        assertEquals(0, BehaviorSettingsLogic.wakeDurationSegmentIndex(5))
        assertEquals(1, BehaviorSettingsLogic.wakeDurationSegmentIndex(10))
        assertEquals(2, BehaviorSettingsLogic.wakeDurationSegmentIndex(15))
    }

    @Test
    fun unsupportedDurationsMapToTheClosestSegment() {
        assertEquals(0, BehaviorSettingsLogic.wakeDurationSegmentIndex(7))
        assertEquals(2, BehaviorSettingsLogic.wakeDurationSegmentIndex(60))
    }

    @Test
    fun withoutOptionsNoSegmentIsSelected() {
        assertEquals(
            BehaviorSettingsLogic.NO_SEGMENT,
            BehaviorSettingsLogic.wakeDurationSegmentIndex(10, emptyList())
        )
    }

    // --- readyPermissionCount() ---

    @Test
    fun readyPermissionCountCountsGrantedPermissions() {
        assertEquals(3, BehaviorSettingsLogic.readyPermissionCount(true, true, true))
        assertEquals(2, BehaviorSettingsLogic.readyPermissionCount(true, false, true))
        assertEquals(1, BehaviorSettingsLogic.readyPermissionCount(false, false, true))
        assertEquals(0, BehaviorSettingsLogic.readyPermissionCount(false, false, false))
    }

    // --- isPermissionSetComplete() ---

    @Test
    fun permissionSetIsOnlyCompleteAtThree() {
        assertEquals(3, BehaviorSettingsLogic.PERMISSION_TOTAL)
        assertFalse(BehaviorSettingsLogic.isPermissionSetComplete(0))
        assertFalse(BehaviorSettingsLogic.isPermissionSetComplete(1))
        assertFalse(BehaviorSettingsLogic.isPermissionSetComplete(2))
        assertTrue(BehaviorSettingsLogic.isPermissionSetComplete(3))
    }
}
