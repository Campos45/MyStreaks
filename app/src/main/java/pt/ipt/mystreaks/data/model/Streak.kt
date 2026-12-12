package pt.ipt.mystreaks.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.time.LocalDate
import java.time.ZoneId
import java.time.Instant
import java.time.DayOfWeek
import java.time.temporal.ChronoUnit
import java.util.UUID

data class StreakRecord(val count: Int, val startDate: Long, val endDate: Long)

@Entity(
    tableName = "streaks_table",
    indices = [
        Index(value = ["syncId"], unique = true),
        Index(value = ["deletedAt", "isArchived"]),
        Index(value = ["isDirty"])
    ]
)
data class Streak(
    @PrimaryKey(autoGenerate = true)
    val id: Int = 0,
    val name: String,
    val type: String,
    var count: Int = 0,
    var isCompleted: Boolean = false,
    var lastResetDate: Long = System.currentTimeMillis(),
    var isArchived: Boolean = false,
    var currentStartDate: Long? = null,
    var history: List<StreakRecord> = emptyList(),
    var orderIndex: Int = 0,
    var remindHour: Int? = null,
    var remindMinute: Int? = null,
    var remindExtra: Int? = null,
    var tag: String? = null,

    var lastIncrementDate: Long = 0L,

    // NOVO: Guarda a lista de dias em que a tarefa foi feita
    var completedDates: List<Long> = emptyList(),

    var notifyDays: List<Int> = emptyList(), // Guarda os dias da semana ou mês (ex: [1, 15, 30])

    var syncId: String = UUID.randomUUID().toString(),
    var updatedAt: Long = System.currentTimeMillis(),
    var deletedAt: Long? = null,
    var baseRevision: Long = 0L,
    var isDirty: Boolean = true
) {
    fun calculateCurrentStreak(): Int {
        if (completedDates.isEmpty()) return 0

        val todayLd = LocalDate.now()
        val distinctPeriods = completedDates.map {
            val date = Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate()
            when (type) {
                "S" -> date.with(DayOfWeek.MONDAY)
                "M" -> date.withDayOfMonth(1)
                else -> date
            }
        }.distinct().sortedDescending() // Mais recente primeiro

        if (distinctPeriods.isEmpty()) return 0
        val latestCompletion = distinctPeriods.first()

        val expectedStart = when (type) {
            "D" -> {
                if (ChronoUnit.DAYS.between(latestCompletion, todayLd) > 1) {
                    return 0 // quebrou!
                }
                if (latestCompletion == todayLd) todayLd else todayLd.minusDays(1)
            }
            "S" -> {
                val todayMon = todayLd.with(DayOfWeek.MONDAY)
                if (ChronoUnit.WEEKS.between(latestCompletion, todayMon) > 1) {
                    return 0 // quebrou!
                }
                if (latestCompletion == todayMon) todayMon else todayMon.minusWeeks(1)
            }
            "M" -> {
                val todayMonthStart = todayLd.withDayOfMonth(1)
                if (ChronoUnit.MONTHS.between(latestCompletion, todayMonthStart) > 1) {
                    return 0 // quebrou!
                }
                if (latestCompletion == todayMonthStart) todayMonthStart else todayMonthStart.minusMonths(1)
            }
            else -> todayLd
        }

        var countCalc = 0
        var currentDate = expectedStart

        for (periodDate in distinctPeriods) {
            if (periodDate == currentDate) {
                countCalc++
                currentDate = when (type) {
                    "D" -> currentDate.minusDays(1)
                    "S" -> currentDate.minusWeeks(1)
                    "M" -> currentDate.minusMonths(1)
                    else -> currentDate
                }
            } else {
                break // Quebra da sequência consecutiva!
            }
        }
        return countCalc
    }

    fun isCompletedToday(): Boolean {
        if (completedDates.isEmpty()) return false
        val todayLd = LocalDate.now()
        val latestCompletion = completedDates.map {
            Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate()
        }.maxOrNull() ?: return false

        return when (type) {
            "D" -> latestCompletion == todayLd
            "S" -> ChronoUnit.WEEKS.between(latestCompletion.with(DayOfWeek.MONDAY), todayLd.with(DayOfWeek.MONDAY)) == 0L
            "M" -> ChronoUnit.MONTHS.between(latestCompletion.withDayOfMonth(1), todayLd.withDayOfMonth(1)) == 0L
            else -> false
        }
    }

    fun toDynamicStreak(): Streak {
        return this.copy(
            count = calculateCurrentStreak(),
            isCompleted = isCompletedToday()
        )
    }

    fun calculateCurrentStartDate(zone: ZoneId = ZoneId.systemDefault()): Long? {
        val currentCount = calculateCurrentStreak()
        if (currentCount <= 0 || completedDates.isEmpty()) return null
        val todayLd = LocalDate.now(zone)
        val distinctPeriods = completedDates.map {
            val date = Instant.ofEpochMilli(it).atZone(zone).toLocalDate()
            when (type) {
                "S" -> date.with(DayOfWeek.MONDAY)
                "M" -> date.withDayOfMonth(1)
                else -> date
            }
        }.distinct().sortedDescending()
        if (distinctPeriods.isEmpty()) return null
        val latest = distinctPeriods.first()
        val expectedStart = when (type) {
            "S" -> {
                val todayMon = todayLd.with(DayOfWeek.MONDAY)
                if (latest == todayMon) todayMon else todayMon.minusWeeks(1)
            }
            "M" -> {
                val todayMonth = todayLd.withDayOfMonth(1)
                if (latest == todayMonth) todayMonth else todayMonth.minusMonths(1)
            }
            else -> if (latest == todayLd) todayLd else todayLd.minusDays(1)
        }
        val runStartPeriod = when (type) {
            "S" -> expectedStart.minusWeeks((currentCount - 1).toLong())
            "M" -> expectedStart.minusMonths((currentCount - 1).toLong())
            else -> expectedStart.minusDays((currentCount - 1).toLong())
        }
        return runStartPeriod.atStartOfDay(zone).toInstant().toEpochMilli()
    }

    /**
     * Recomputes all consecutive runs from [completedDates] as [StreakRecord] entries.
     */
    fun computeHistoryFromCompletedDates(zone: ZoneId = ZoneId.systemDefault()): List<StreakRecord> {
        if (completedDates.isEmpty()) return emptyList()
        val distinctPeriods = completedDates.map {
            val date = Instant.ofEpochMilli(it).atZone(zone).toLocalDate()
            when (type) {
                "S" -> date.with(DayOfWeek.MONDAY)
                "M" -> date.withDayOfMonth(1)
                else -> date
            }
        }.distinct().sorted()
        if (distinctPeriods.isEmpty()) return emptyList()

        val runs = mutableListOf<StreakRecord>()
        var runStart = distinctPeriods.first()
        var runEnd = runStart
        var runCount = 1

        for (i in 1 until distinctPeriods.size) {
            val cur = distinctPeriods[i]
            val diff = when (type) {
                "S" -> ChronoUnit.WEEKS.between(runEnd, cur)
                "M" -> ChronoUnit.MONTHS.between(runEnd, cur)
                else -> ChronoUnit.DAYS.between(runEnd, cur)
            }
            if (diff == 1L) {
                runCount++
                runEnd = cur
            } else {
                runs.add(
                    StreakRecord(
                        count = runCount,
                        startDate = runStart.atStartOfDay(zone).toInstant().toEpochMilli(),
                        endDate = runEnd.atStartOfDay(zone).toInstant().toEpochMilli()
                    )
                )
                runStart = cur
                runEnd = cur
                runCount = 1
            }
        }
        runs.add(
            StreakRecord(
                count = runCount,
                startDate = runStart.atStartOfDay(zone).toInstant().toEpochMilli(),
                endDate = runEnd.atStartOfDay(zone).toInstant().toEpochMilli()
            )
        )
        return runs
    }

    fun calculateBestRun(zone: ZoneId = ZoneId.systemDefault()): Int {
        val fromDates = computeHistoryFromCompletedDates(zone).maxOfOrNull { it.count } ?: 0
        val fromHistory = history.maxOfOrNull { it.count } ?: 0
        return maxOf(count, calculateCurrentStreak(), fromDates, fromHistory)
    }

    fun withSyncedDynamicState(now: Long = System.currentTimeMillis()): Streak {
        val newCount = calculateCurrentStreak()
        val completedNow = isCompletedToday()
        val newStartDate = if (newCount > 0) {
            currentStartDate ?: calculateCurrentStartDate()
        } else {
            null
        }
        return copy(
            count = newCount,
            isCompleted = completedNow,
            currentStartDate = newStartDate,
            lastIncrementDate = if (completedNow) now else lastIncrementDate
        )
    }

    /**
     * Evaluates the persisted [count] against [calculateCurrentStreak] and returns an updated
     * reset [Streak] (recording the ended run in [history]) only if the streak just broke.
     */
    fun withBrokenResetIfNeeded(now: Long = System.currentTimeMillis()): Streak? {
        if (count <= 0) return null
        val dynamic = toDynamicStreak()
        if (dynamic.count != 0) return null
        val start = currentStartDate ?: completedDates.minOrNull() ?: now
        val updatedHistory = history + StreakRecord(count, start, now)
        return copy(
            count = 0,
            isCompleted = false,
            history = updatedHistory,
            currentStartDate = null,
            updatedAt = now,
            isDirty = true
        )
    }
}