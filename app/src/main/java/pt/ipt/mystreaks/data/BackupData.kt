package pt.ipt.mystreaks.data

import com.google.gson.Gson
import pt.ipt.mystreaks.data.model.DiaryEntry
import pt.ipt.mystreaks.data.model.MyList
import pt.ipt.mystreaks.data.model.Streak
import pt.ipt.mystreaks.data.model.StreakRecord
import pt.ipt.mystreaks.data.model.SubTask
import pt.ipt.mystreaks.data.model.Tag
import pt.ipt.mystreaks.data.model.Task
import pt.ipt.mystreaks.sync.CryptoManager
import pt.ipt.mystreaks.utils.DateHelper

data class MyFullBackup(
    val streaks: List<Streak>? = null,
    val tasks: List<Task>? = null,
    val lists: List<MyList>? = null,
    val tags: List<Tag>? = null,
    val diaryEntries: List<DiaryEntry>? = null
)

/**
 * Nullable Gson DTOs prevent UnsafeAllocator from injecting null into non-nullable
 * Kotlin Entity properties when importing backups exported before Sync v1 fields existed.
 */
internal data class ImportedTagDto(
    val id: Int? = null,
    val name: String? = null,
    val color: String? = null,
    val type: String? = null,
    val syncId: String? = null
)

internal data class ImportedSubTaskDto(
    val name: String? = null,
    val isCompleted: Boolean? = null,
    val syncId: String? = null
)

internal data class ImportedTaskDto(
    val id: Int? = null,
    val name: String? = null,
    val isCompleted: Boolean? = null,
    val completionDate: Long? = null,
    val subTasks: List<ImportedSubTaskDto?>? = null,
    val priority: Int? = null,
    val tag: String? = null,
    val orderIndex: Int? = null,
    val notes: String? = null,
    val dueDate: Long? = null,
    val endDate: Long? = null,
    val reminderMinutesBefore: Int? = null,
    val isArchived: Boolean? = null,
    val completionNote: String? = null,
    val isAllDay: Boolean? = null,
    val recurrenceId: String? = null,
    val syncId: String? = null
)

internal data class ImportedStreakRecordDto(
    val count: Int? = null,
    val startDate: Long? = null,
    val endDate: Long? = null
)

internal data class ImportedStreakDto(
    val id: Int? = null,
    val name: String? = null,
    val type: String? = null,
    val count: Int? = null,
    val isCompleted: Boolean? = null,
    val lastResetDate: Long? = null,
    val isArchived: Boolean? = null,
    val currentStartDate: Long? = null,
    val history: List<ImportedStreakRecordDto?>? = null,
    val orderIndex: Int? = null,
    val remindHour: Int? = null,
    val remindMinute: Int? = null,
    val remindExtra: Int? = null,
    val tag: String? = null,
    val lastIncrementDate: Long? = null,
    val completedDates: List<Long?>? = null,
    val notifyDays: List<Int?>? = null,
    val syncId: String? = null
)

internal data class ImportedMyListDto(
    val id: Int? = null,
    val name: String? = null,
    val content: String? = null,
    val tag: String? = null,
    val backgroundColor: String? = null,
    val isPinned: Boolean? = null,
    val orderIndex: Int? = null,
    val isArchived: Boolean? = null,
    val checklistJson: String? = null,
    val syncId: String? = null
)

internal data class ImportedDiaryEntryDto(
    val dateMillis: Long? = null,
    val content: String? = null,
    val updatedAt: Long? = null,
    val mood: String? = null,
    val syncId: String? = null
)

internal data class ImportedFullBackupDto(
    val streaks: List<ImportedStreakDto?>? = null,
    val tasks: List<ImportedTaskDto?>? = null,
    val lists: List<ImportedMyListDto?>? = null,
    val tags: List<ImportedTagDto?>? = null,
    val diaryEntries: List<ImportedDiaryEntryDto?>? = null
)

object BackupJsonParser {

    fun parse(json: String, gson: Gson = Gson()): MyFullBackup {
        val raw = gson.fromJson(json, ImportedFullBackupDto::class.java)
            ?: throw IllegalArgumentException("Ficheiro JSON vazio ou inválido.")

        val now = System.currentTimeMillis()

        val tags = raw.tags?.mapNotNull { t ->
            val name = t?.name?.trim().orEmpty()
            if (name.isEmpty()) return@mapNotNull null
            val type = t?.type?.trim().orEmpty()
            val sid = t?.syncId?.trim()?.takeIf { it.isNotEmpty() }
                ?: CryptoManager.deterministicSyncId("tag", "${type.ifEmpty { "S" }}:$name")
            Tag(
                id = 0,
                name = name,
                color = t?.color?.trim()?.ifEmpty { "#757575" } ?: "#757575",
                type = type,
                syncId = sid,
                updatedAt = now,
                deletedAt = null,
                baseRevision = 0L,
                isDirty = true
            )
        }

        val tasks = raw.tasks?.mapNotNull { tk ->
            val name = tk?.name?.trim().orEmpty()
            if (name.isEmpty()) return@mapNotNull null
            val rawPriority = tk?.priority ?: 3
            val priority = if (rawPriority <= 0) 3 else rawPriority.coerceIn(1, 5)
            val orderIdx = tk?.orderIndex ?: 0
            val due = tk?.dueDate
            val sid = tk?.syncId?.trim()?.takeIf { it.isNotEmpty() }
                ?: CryptoManager.deterministicSyncId("task", "$name:${due ?: 0}:$orderIdx")
            val subs = tk?.subTasks?.mapNotNull { s ->
                val sName = s?.name?.trim().orEmpty()
                if (sName.isEmpty()) return@mapNotNull null
                SubTask(
                    name = sName,
                    isCompleted = s?.isCompleted ?: false,
                    syncId = s?.syncId?.trim()?.takeIf { it.isNotEmpty() }
                )
            } ?: emptyList()

            Task(
                id = 0,
                name = name,
                isCompleted = tk?.isCompleted ?: false,
                completionDate = tk?.completionDate,
                subTasks = subs,
                priority = priority,
                tag = tk?.tag?.trim()?.takeIf { it.isNotEmpty() },
                orderIndex = orderIdx,
                notes = tk?.notes,
                dueDate = due,
                endDate = tk?.endDate,
                reminderMinutesBefore = tk?.reminderMinutesBefore,
                isArchived = tk?.isArchived ?: false,
                completionNote = tk?.completionNote,
                isAllDay = tk?.isAllDay ?: false,
                recurrenceId = tk?.recurrenceId?.trim()?.takeIf { it.isNotEmpty() },
                syncId = sid,
                updatedAt = now,
                deletedAt = null,
                baseRevision = 0L,
                isDirty = true
            )
        }

        val streaks = raw.streaks?.mapNotNull { st ->
            val name = st?.name?.trim().orEmpty()
            if (name.isEmpty()) return@mapNotNull null
            val stype = st?.type?.trim()?.ifEmpty { "D" } ?: "D"
            val sid = st?.syncId?.trim()?.takeIf { it.isNotEmpty() }
                ?: CryptoManager.deterministicSyncId("streak", "$stype:$name")
            val hist = st?.history?.mapNotNull { r ->
                if (r == null) return@mapNotNull null
                StreakRecord(
                    count = r.count ?: 0,
                    startDate = r.startDate ?: 0L,
                    endDate = r.endDate ?: 0L
                )
            } ?: emptyList()
            val completed = st?.completedDates?.filterNotNull() ?: emptyList()
            val notify = st?.notifyDays?.filterNotNull() ?: emptyList()

            Streak(
                id = 0,
                name = name,
                type = stype,
                count = st?.count ?: 0,
                isCompleted = st?.isCompleted ?: false,
                lastResetDate = st?.lastResetDate ?: now,
                isArchived = st?.isArchived ?: false,
                currentStartDate = st?.currentStartDate,
                history = hist,
                orderIndex = st?.orderIndex ?: 0,
                remindHour = st?.remindHour,
                remindMinute = st?.remindMinute,
                remindExtra = st?.remindExtra,
                tag = st?.tag?.trim()?.takeIf { it.isNotEmpty() },
                lastIncrementDate = st?.lastIncrementDate ?: 0L,
                completedDates = completed,
                notifyDays = notify,
                syncId = sid,
                updatedAt = now,
                deletedAt = null,
                baseRevision = 0L,
                isDirty = true
            ).toDynamicStreak()
        }

        val lists = raw.lists?.mapNotNull { l ->
            if (l == null) return@mapNotNull null
            val title = l.name?.trim()?.ifEmpty { "Sem título" } ?: "Sem título"
            val orderIdx = l.orderIndex ?: 0
            val sid = l.syncId?.trim()?.takeIf { it.isNotEmpty() }
                ?: CryptoManager.deterministicSyncId("list", "$title:$orderIdx")
            MyList(
                id = 0,
                name = title,
                content = l.content ?: "",
                tag = l.tag?.trim()?.takeIf { it.isNotEmpty() },
                backgroundColor = l.backgroundColor,
                isPinned = l.isPinned ?: false,
                orderIndex = orderIdx,
                isArchived = l.isArchived ?: false,
                checklistJson = l.checklistJson?.takeIf { it.isNotBlank() } ?: "[]",
                syncId = sid,
                updatedAt = now,
                deletedAt = null,
                baseRevision = 0L,
                isDirty = true
            )
        }

        val diaryEntries = raw.diaryEntries?.mapNotNull { d ->
            val rawMillis = d?.dateMillis ?: return@mapNotNull null
            val dayMillis = DateHelper.startOfDayMillis(rawMillis)
            val dateIso = DateHelper.toLocalDate(dayMillis).toString()
            val sid = d.syncId?.trim()?.takeIf { it.isNotEmpty() }
                ?: CryptoManager.deterministicSyncId("diary", dateIso)
            DiaryEntry(
                dateMillis = dayMillis,
                content = d.content ?: "",
                updatedAt = d.updatedAt ?: now,
                mood = d.mood?.trim()?.takeIf { it.isNotEmpty() },
                syncId = sid,
                deletedAt = null,
                baseRevision = 0L,
                isDirty = true
            )
        }

        return MyFullBackup(
            streaks = streaks,
            tasks = tasks,
            lists = lists,
            tags = tags,
            diaryEntries = diaryEntries
        )
    }
}
