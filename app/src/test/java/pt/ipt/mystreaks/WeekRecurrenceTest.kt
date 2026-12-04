package pt.ipt.mystreaks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import pt.ipt.mystreaks.utils.WeekRecurrenceHelper
import java.time.DayOfWeek
import java.time.LocalDate

class WeekRecurrenceTest {

    @Test
    fun generateWeeklyDates_finiteWeeks_returnsExactMatchingDays() {
        // Monday 2026-12-07
        val start = LocalDate.of(2026, 12, 7)
        val days = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY)
        val dates = WeekRecurrenceHelper.generateWeeklyDates(start, days, weeksCount = 2, isInfinite = false)

        // 2 weeks * 3 days = 6 occurrences
        assertEquals(6, dates.size)
        assertEquals(LocalDate.of(2026, 12, 7), dates.first())
        assertEquals(LocalDate.of(2026, 12, 18), dates.last())
    }

    @Test
    fun generateWeeklyDates_infinite_uses52WeeksHorizon() {
        val start = LocalDate.of(2026, 12, 7)
        val days = setOf(DayOfWeek.MONDAY)
        val dates = WeekRecurrenceHelper.generateWeeklyDates(start, days, weeksCount = 1, isInfinite = true)

        assertEquals(WeekRecurrenceHelper.INFINITE_WEEKS_HORIZON, dates.size)
        assertTrue(dates.all { it.dayOfWeek == DayOfWeek.MONDAY })
    }

    @Test
    fun generateIntervalDates_every2DaysFor10Days_returns5Occurrences() {
        val start = LocalDate.of(2026, 12, 1)
        val dates = WeekRecurrenceHelper.generateIntervalDates(start, intervalDays = 2, durationDays = 10, isInfinite = false)

        // Days: 1, 3, 5, 7, 9
        assertEquals(5, dates.size)
        assertEquals(LocalDate.of(2026, 12, 1), dates[0])
        assertEquals(LocalDate.of(2026, 12, 3), dates[1])
        assertEquals(LocalDate.of(2026, 12, 9), dates[4])
    }

    @Test
    fun generateIntervalDates_infinite_uses365DaysHorizon() {
        val start = LocalDate.of(2026, 12, 1)
        val dates = WeekRecurrenceHelper.generateIntervalDates(start, intervalDays = 3, durationDays = 10, isInfinite = true)

        // 0, 3, 6, ..., 363 -> 122 occurrences
        assertEquals(122, dates.size)
    }
}
