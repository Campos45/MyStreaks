package pt.ipt.mystreaks

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pt.ipt.mystreaks.data.model.Streak
import pt.ipt.mystreaks.utils.DateHelper
import pt.ipt.mystreaks.utils.StreakScheduleHelper
import java.time.LocalDate

class StreakScheduleHelperTest {

    @Test
    fun dailyStreak_completedAndPendingBehaviour() {
        val today = LocalDate.of(2026, 12, 14)
        val yesterday = today.minusDays(1)
        val tomorrow = today.plusDays(1)

        val streak = Streak(
            name = "Ler 20 min",
            type = "D",
            completedDates = listOf(DateHelper.startOfDayMillis(today)),
            syncId = "s-d-1"
        )

        assertTrue(StreakScheduleHelper.isStreakCompletedOnDate(streak, today))
        assertFalse(StreakScheduleHelper.isStreakCompletedOnDate(streak, tomorrow))

        // Past days are never pending; today already completed so not pending; tomorrow is pending
        assertFalse(StreakScheduleHelper.isStreakPendingOnDay(streak, yesterday, today))
        assertFalse(StreakScheduleHelper.isStreakPendingOnDay(streak, today, today))
        assertTrue(StreakScheduleHelper.isStreakPendingOnDay(streak, tomorrow, today))
    }

    @Test
    fun weeklyAndMonthlyStreaks_respectCompletionPeriodAndNotifyDays() {
        val monday = LocalDate.of(2026, 12, 14) // Monday
        val wednesday = monday.plusDays(2)

        val weekly = Streak(
            name = "Ginásio",
            type = "S",
            notifyDays = listOf(1, 3, 5),
            completedDates = emptyList(),
            syncId = "s-w-1"
        )
        assertTrue(StreakScheduleHelper.isStreakPendingOnDay(weekly, monday, monday))
        assertFalse(StreakScheduleHelper.isStreakPendingOnDay(weekly, monday.plusDays(1), monday))
        assertTrue(StreakScheduleHelper.isStreakPendingOnDay(weekly, wednesday, monday))

        val completedWeekly = weekly.copy(completedDates = listOf(DateHelper.startOfDayMillis(monday)))
        assertTrue(StreakScheduleHelper.isStreakCompletedInWeek(completedWeekly, wednesday))
        assertFalse(StreakScheduleHelper.isStreakPendingOnDay(completedWeekly, wednesday, monday))

        val monthly = Streak(
            name = "Finanças",
            type = "M",
            notifyDays = emptyList(),
            completedDates = emptyList(),
            syncId = "s-m-1"
        )
        assertTrue(StreakScheduleHelper.isStreakPendingOnDay(monthly, monday, monday))
        assertFalse(StreakScheduleHelper.isStreakPendingOnDay(monthly, monday.plusDays(1), monday))
        val completedMonthly = monthly.copy(completedDates = listOf(DateHelper.startOfDayMillis(monday)))
        assertTrue(StreakScheduleHelper.isStreakCompletedInMonth(completedMonthly, monday.plusDays(10)))
        assertFalse(StreakScheduleHelper.isStreakPendingOnDay(completedMonthly, monday, monday))
    }
}
