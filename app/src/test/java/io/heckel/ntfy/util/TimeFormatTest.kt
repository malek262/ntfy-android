package io.heckel.ntfy.util

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class TimeFormatTest {
    private val utc: ZoneId = ZoneId.of("UTC")

    private fun ts(year: Int, month: Int, day: Int, hour: Int = 0, minute: Int = 0): Long =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, utc).toEpochSecond()

    // --- dayGroup ---

    @Test
    fun sameDayIsToday() {
        assertEquals(DayGroup.TODAY, TimeFormat.dayGroup(ts(2026, 3, 10, 1, 0), ts(2026, 3, 10, 23, 59), utc))
    }

    @Test
    fun sameInstantIsToday() {
        val now = ts(2026, 3, 10, 12, 0)
        assertEquals(DayGroup.TODAY, TimeFormat.dayGroup(now, now, utc))
    }

    @Test
    fun justAfterMidnightStillToday() {
        assertEquals(DayGroup.TODAY, TimeFormat.dayGroup(ts(2026, 3, 10, 0, 1), ts(2026, 3, 10, 0, 2), utc))
    }

    @Test
    fun justBeforeMidnightStillToday() {
        assertEquals(DayGroup.TODAY, TimeFormat.dayGroup(ts(2026, 3, 10, 23, 59), ts(2026, 3, 10, 23, 59), utc))
    }

    @Test
    fun previousDayIsYesterday() {
        assertEquals(DayGroup.YESTERDAY, TimeFormat.dayGroup(ts(2026, 3, 9, 23, 0), ts(2026, 3, 10, 1, 0), utc))
    }

    @Test
    fun twoDaysAgoIsOlder() {
        assertEquals(DayGroup.OLDER, TimeFormat.dayGroup(ts(2026, 3, 8, 23, 0), ts(2026, 3, 10, 1, 0), utc))
    }

    @Test
    fun acrossMidnightIsYesterday() {
        // One minute apart, but on two different calendar days
        assertEquals(DayGroup.YESTERDAY, TimeFormat.dayGroup(ts(2026, 3, 9, 23, 59), ts(2026, 3, 10, 0, 1), utc))
    }

    @Test
    fun acrossMonthBoundaryIsYesterday() {
        assertEquals(DayGroup.YESTERDAY, TimeFormat.dayGroup(ts(2026, 2, 28, 23, 0), ts(2026, 3, 1, 0, 30), utc))
    }

    @Test
    fun acrossYearBoundaryIsYesterday() {
        assertEquals(DayGroup.YESTERDAY, TimeFormat.dayGroup(ts(2025, 12, 31, 23, 0), ts(2026, 1, 1, 0, 10), utc))
    }

    @Test
    fun acrossLeapDayBoundaryIsYesterday() {
        // 2024 is a leap year: Feb 29 is the day before Mar 1, Feb 28 is two days before
        assertEquals(DayGroup.YESTERDAY, TimeFormat.dayGroup(ts(2024, 2, 29, 23, 0), ts(2024, 3, 1, 0, 10), utc))
        assertEquals(DayGroup.OLDER, TimeFormat.dayGroup(ts(2024, 2, 28, 23, 0), ts(2024, 3, 1, 0, 10), utc))
    }

    @Test
    fun nextDayIsOlder() {
        assertEquals(DayGroup.OLDER, TimeFormat.dayGroup(ts(2026, 3, 11, 0, 1), ts(2026, 3, 10, 23, 59), utc))
    }

    @Test
    fun groupingDependsOnZone() {
        val message = ts(2026, 3, 10, 0, 30)
        val now = ts(2026, 3, 10, 12, 0)
        assertEquals(DayGroup.TODAY, TimeFormat.dayGroup(message, now, utc))
        // In UTC-10 the same instants fall on March 9 and March 10
        assertEquals(DayGroup.YESTERDAY, TimeFormat.dayGroup(message, now, ZoneId.of("Etc/GMT+10")))
    }

    // --- exactTime ---

    @Test
    fun exactTime12hMorning() {
        assertEquals("04:32 AM", TimeFormat.exactTime(ts(2026, 3, 10, 4, 32), false, utc))
    }

    @Test
    fun exactTime12hAfternoon() {
        assertEquals("02:05 PM", TimeFormat.exactTime(ts(2026, 3, 10, 14, 5), false, utc))
    }

    @Test
    fun exactTime12hMidnight() {
        assertEquals("12:00 AM", TimeFormat.exactTime(ts(2026, 3, 10, 0, 0), false, utc))
    }

    @Test
    fun exactTime12hNoon() {
        assertEquals("12:00 PM", TimeFormat.exactTime(ts(2026, 3, 10, 12, 0), false, utc))
    }

    @Test
    fun exactTime24h() {
        assertEquals("04:32", TimeFormat.exactTime(ts(2026, 3, 10, 4, 32), true, utc))
    }

    @Test
    fun exactTime24hAfternoon() {
        assertEquals("23:05", TimeFormat.exactTime(ts(2026, 3, 10, 23, 5), true, utc))
    }

    @Test
    fun exactTime24hMidnight() {
        assertEquals("00:00", TimeFormat.exactTime(ts(2026, 3, 10, 0, 0), true, utc))
    }

    // --- exactDate ---

    @Test
    fun exactDateCurrentYear() {
        assertEquals("Dec 17", TimeFormat.exactDate(ts(2026, 12, 17, 10, 0), ts(2026, 12, 18, 10, 0), utc))
    }

    @Test
    fun exactDateOlderYear() {
        assertEquals("Dec 17, 2025", TimeFormat.exactDate(ts(2025, 12, 17, 10, 0), ts(2026, 1, 2, 10, 0), utc))
    }

    @Test
    fun exactDateUsesNowYearNotMessageDay() {
        // Same calendar day number, different years
        assertEquals("Jan 1, 2024", TimeFormat.exactDate(ts(2024, 1, 1, 0, 0), ts(2026, 6, 6, 0, 0), utc))
        assertEquals("Jan 1", TimeFormat.exactDate(ts(2026, 1, 1, 0, 0), ts(2026, 6, 6, 0, 0), utc))
    }

    // --- fullDate ---

    @Test
    fun fullDateIncludesWeekday() {
        assertEquals("Tue, Mar 10, 2026", TimeFormat.fullDate(ts(2026, 3, 10, 8, 0), utc))
    }
}
