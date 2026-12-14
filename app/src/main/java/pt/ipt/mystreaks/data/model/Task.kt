package pt.ipt.mystreaks.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

// Estrutura de um sub-passo
data class SubTask(
    val name: String,
    var isCompleted: Boolean = false,
    val syncId: String? = null
)

// Estrutura da Tarefa Principal
@Entity(
    tableName = "tasks_table",
    indices = [
        Index(value = ["syncId"], unique = true),
        Index(value = ["deletedAt", "isCompleted"]),
        Index(value = ["dueDate"]),
        Index(value = ["isDirty"])
    ]
)
data class Task(
    @PrimaryKey(autoGenerate = true)
    val id: Int = 0,
    val name: String,
    var isCompleted: Boolean = false,
    var completionDate: Long? = null, // Regista o dia em que foi concluída
    var subTasks: List<SubTask> = emptyList(), // A lista de sub-passos


    var priority: Int = 3,

    var tag: String? = null,
    var orderIndex: Int = 0,

    var notes: String? = null,
    var dueDate: Long? = null,
    var endDate: Long? = null,
    var reminderMinutesBefore: Int? = 15,

    var isArchived: Boolean = false,
    var completionNote: String? = null,
    var isAllDay: Boolean = false,

    var recurrenceId: String? = null,
    var syncId: String = UUID.randomUUID().toString(),
    var updatedAt: Long = System.currentTimeMillis(),
    var deletedAt: Long? = null,
    var baseRevision: Long = 0L,
    var isDirty: Boolean = true
)