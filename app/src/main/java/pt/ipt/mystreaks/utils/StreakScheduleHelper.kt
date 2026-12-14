package pt.ipt.mystreaks.utils

import pt.ipt.mystreaks.data.model.Streak
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

object StreakScheduleHelper {

    fun isStreakCompletedOnDate(streak: Streak, date: LocalDate): Boolean {
        return streak.completedDates.any { DateHelper.toLocalDate(it) == date }
    }

    fun isStreakCompletedInWeek(streak: Streak, day: LocalDate): Boolean {
        val mon = day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val sun = mon.plusDays(6)
        return streak.completedDates.any { ms ->
            val d = DateHelper.toLocalDate(ms)
            !d.isBefore(mon) && !d.isAfter(sun)
        }
    }

    fun isStreakCompletedInMonth(streak: Streak, day: LocalDate): Boolean {
        return streak.completedDates.any { ms ->
            val d = DateHelper.toLocalDate(ms)
            d.year == day.year && d.monthValue == day.monthValue
        }
    }

    /**
     * Returns true when the streak is still pending ("por fazer") on [day].
     * Past days (`day < today`) return false; already-completed periods return false.
     */
    fun isStreakPendingOnDay(
        streak: Streak,
        day: LocalDate,
        today: LocalDate = LocalDate.now()
    ): Boolean {
        if (streak.isArchived || streak.deletedAt != null) return false
        if (day.isBefore(today)) return false

        return when (streak.type) {
            "D" -> !isStreakCompletedOnDate(streak, day)
            "S" -> {
                if (isStreakCompletedInWeek(streak, day)) {
                    false
                } else if (streak.notifyDays.isNotEmpty()) {
                    streak.notifyDays.contains(day.dayOfWeek.value)
                } else {
                    day == today
                }
            }
            "M" -> {
                if (isStreakCompletedInMonth(streak, day)) {
                    false
                } else if (streak.notifyDays.isNotEmpty()) {
                    streak.notifyDays.contains(day.dayOfMonth)
                } else {
                    day == today
                }
            }
            else -> false
        }
    }
}
