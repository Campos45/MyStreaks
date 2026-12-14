package pt.ipt.mystreaks.data.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow
import pt.ipt.mystreaks.data.model.Task

@Dao
interface TaskDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(task: Task): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(tasks: List<Task>): List<Long>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(task: Task): Long

    @Update
    suspend fun update(task: Task)

    @Delete
    suspend fun delete(task: Task)

    @Query("UPDATE tasks_table SET deletedAt = :now, updatedAt = :now, isDirty = 1 WHERE id = :id")
    suspend fun softDelete(id: Int, now: Long)

    @Query("UPDATE tasks_table SET deletedAt = :now, updatedAt = :now, isDirty = 1 WHERE recurrenceId = :recurrenceId AND deletedAt IS NULL")
    suspend fun softDeleteByRecurrenceId(recurrenceId: String, now: Long)

    @Query("SELECT * FROM tasks_table WHERE recurrenceId = :recurrenceId AND deletedAt IS NULL")
    suspend fun getTasksByRecurrenceIdSync(recurrenceId: String): List<Task>

    @Query("SELECT * FROM tasks_table WHERE id = :id LIMIT 1")
    suspend fun getTaskById(id: Int): Task?

    @Query("UPDATE tasks_table SET deletedAt = NULL, updatedAt = :now, isDirty = 1 WHERE id = :id")
    suspend fun restoreDeleted(id: Int, now: Long)

    @Query("SELECT * FROM tasks_table WHERE deletedAt IS NOT NULL ORDER BY deletedAt DESC")
    suspend fun getDeletedTasksSync(): List<Task>

    @Query("DELETE FROM tasks_table WHERE id = :id")
    suspend fun purgeById(id: Int)

    @Query("SELECT * FROM tasks_table WHERE isCompleted = 0 AND deletedAt IS NULL ORDER BY id DESC")
    fun getPendingTasks(): Flow<List<Task>>

    @Query("SELECT * FROM tasks_table WHERE isCompleted = 1 AND deletedAt IS NULL ORDER BY completionDate DESC")
    fun getCompletedTasks(): Flow<List<Task>>

    @Query("SELECT * FROM tasks_table WHERE deletedAt IS NULL")
    suspend fun getAllTasksSync(): List<Task>

    @Query("SELECT * FROM tasks_table")
    suspend fun getAllTasksIncludingDeletedSync(): List<Task>

    @Query("SELECT * FROM tasks_table WHERE isCompleted = 0 AND isArchived = 0 AND deletedAt IS NULL AND dueDate IS NOT NULL")
    suspend fun getPendingDueTasksSync(): List<Task>

    @Query("SELECT * FROM tasks_table WHERE dueDate IS NOT NULL AND COALESCE(endDate, dueDate) >= :startOfDay AND COALESCE(endDate, dueDate) <= :endOfDay AND isArchived = 0 AND deletedAt IS NULL ORDER BY isCompleted ASC, isAllDay DESC, dueDate ASC, priority DESC, id ASC")
    fun getTasksByDateRange(startOfDay: Long, endOfDay: Long): Flow<List<Task>>

    @Query("SELECT * FROM tasks_table WHERE dueDate >= :startOfDay AND dueDate <= :endOfDay AND isArchived = 0 AND isCompleted = 0 AND deletedAt IS NULL")
    suspend fun getPendingTasksByDateRangeSync(startOfDay: Long, endOfDay: Long): List<Task>

    @Query("SELECT * FROM tasks_table WHERE dueDate IS NOT NULL AND isArchived = 0 AND deletedAt IS NULL")
    fun getAllTasksWithDueDate(): Flow<List<Task>>

    @Query("SELECT COALESCE(endDate, dueDate) FROM tasks_table WHERE dueDate IS NOT NULL AND isArchived = 0 AND deletedAt IS NULL")
    fun getTaskDueDatesFlow(): Flow<List<Long>>

    @Query("UPDATE tasks_table SET tag = :newName, updatedAt = :now, isDirty = 1 WHERE LOWER(TRIM(tag)) = LOWER(TRIM(:oldName)) AND deletedAt IS NULL")
    suspend fun renameTag(oldName: String, newName: String, now: Long)

    // Sync queries
    @Query("SELECT * FROM tasks_table WHERE isDirty = 1")
    suspend fun getDirtyTasks(): List<Task>

    @Query("SELECT * FROM tasks_table WHERE syncId = :syncId LIMIT 1")
    suspend fun getTaskBySyncId(syncId: String): Task?

    @Query("UPDATE tasks_table SET baseRevision = :rev, isDirty = CASE WHEN updatedAt = :expectedUpdatedAt THEN 0 ELSE isDirty END WHERE syncId = :syncId")
    suspend fun markSynced(syncId: String, rev: Long, expectedUpdatedAt: Long)

    @Query("UPDATE tasks_table SET baseRevision = :rev, isDirty = 1 WHERE syncId = :syncId")
    suspend fun updateBaseRevisionAndDirty(syncId: String, rev: Long)
}
