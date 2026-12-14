package pt.ipt.mystreaks.data.repository

import kotlinx.coroutines.flow.Flow
import pt.ipt.mystreaks.data.dao.TaskDao
import pt.ipt.mystreaks.data.model.Task
import pt.ipt.mystreaks.sync.SyncManager
import java.util.UUID

class TaskRepository(private val taskDao: TaskDao) {
    val pendingTasks: Flow<List<Task>> = taskDao.getPendingTasks()
    val completedTasks: Flow<List<Task>> = taskDao.getCompletedTasks()
    val allTasksWithDueDate: Flow<List<Task>> = taskDao.getAllTasksWithDueDate()
    val taskDueDates: Flow<List<Long>> = taskDao.getTaskDueDatesFlow()

    fun getTasksByDateRange(startOfDay: Long, endOfDay: Long): Flow<List<Task>> {
        return taskDao.getTasksByDateRange(startOfDay, endOfDay)
    }

    suspend fun insert(task: Task): Long {
        val now = System.currentTimeMillis()
        val prepared = task.copy(
            syncId = task.syncId.ifBlank { UUID.randomUUID().toString() },
            updatedAt = now,
            deletedAt = null,
            isDirty = true
        )
        return taskDao.insert(prepared).also { SyncManager.notifyLocalMutation() }
    }

    suspend fun insertAll(tasks: List<Task>): List<Long> {
        val now = System.currentTimeMillis()
        val prepared = tasks.map { task ->
            task.copy(
                syncId = task.syncId.ifBlank { UUID.randomUUID().toString() },
                updatedAt = now,
                deletedAt = null,
                isDirty = true
            )
        }
        return taskDao.insertAll(prepared).also { SyncManager.notifyLocalMutation() }
    }

    suspend fun update(task: Task) {
        val now = System.currentTimeMillis()
        val resolvedSyncId = task.syncId.ifBlank { UUID.randomUUID().toString() }
        val latestRev = taskDao.getTaskBySyncId(resolvedSyncId)?.baseRevision
            ?: taskDao.getTaskById(task.id)?.baseRevision
            ?: 0L
        val prepared = task.copy(
            syncId = resolvedSyncId,
            updatedAt = now,
            baseRevision = maxOf(task.baseRevision, latestRev),
            isDirty = true
        )
        taskDao.update(prepared)
        SyncManager.notifyLocalMutation()
    }

    suspend fun delete(task: Task) {
        taskDao.softDelete(task.id, System.currentTimeMillis())
        SyncManager.notifyLocalMutation()
    }

    suspend fun deleteByRecurrenceId(recurrenceId: String): List<Task> {
        val tasks = taskDao.getTasksByRecurrenceIdSync(recurrenceId)
        taskDao.softDeleteByRecurrenceId(recurrenceId, System.currentTimeMillis())
        SyncManager.notifyLocalMutation()
        return tasks
    }

    suspend fun restore(task: Task) {
        taskDao.restoreDeleted(task.id, System.currentTimeMillis())
        SyncManager.notifyLocalMutation()
    }
}
