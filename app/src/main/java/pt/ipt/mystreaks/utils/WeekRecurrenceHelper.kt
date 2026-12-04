package pt.ipt.mystreaks.utils

import java.time.DayOfWeek
import java.time.LocalDate

object WeekRecurrenceHelper {

    const val INFINITE_WEEKS_HORIZON = 52
    const val INFINITE_DAYS_HORIZON = 365

    /**
     * Generates dates for specific days of the week over [weeksCount] weeks (or [INFINITE_WEEKS_HORIZON] if [isInfinite] is true),
     * starting from [anchorDate] (inclusive, only dates >= anchorDate).
     */
    fun generateWeeklyDates(
        anchorDate: LocalDate,
        selectedDays: Set<DayOfWeek>,
        weeksCount: Int,
        isInfinite: Boolean
    ): List<LocalDate> {
        if (selectedDays.isEmpty()) return listOf(anchorDate)
        val totalWeeks = if (isInfinite) INFINITE_WEEKS_HORIZON else weeksCount.coerceAtLeast(1)
        val endDate = anchorDate.plusWeeks(totalWeeks.toLong()).minusDays(1)
        val result = mutableListOf<LocalDate>()
        var current = anchorDate
        while (!current.isAfter(endDate)) {
            if (selectedDays.contains(current.dayOfWeek)) {
                result.add(current)
            }
            current = current.plusDays(1)
        }
        return result
    }

    /**
     * Generates dates every [intervalDays] days, for [durationDays] days (or [INFINITE_DAYS_HORIZON] if [isInfinite] is true),
     * starting from [anchorDate].
     */
    fun generateIntervalDates(
        anchorDate: LocalDate,
        intervalDays: Int,
        durationDays: Int,
        isInfinite: Boolean
    ): List<LocalDate> {
        val step = intervalDays.coerceAtLeast(1).toLong()
        val totalDays = if (isInfinite) INFINITE_DAYS_HORIZON else durationDays.coerceAtLeast(1)
        val endDate = anchorDate.plusDays(totalDays.toLong() - 1)
        val result = mutableListOf<LocalDate>()
        var current = anchorDate
        while (!current.isAfter(endDate)) {
            result.add(current)
            current = current.plusDays(step)
        }
        return result
    }
}
