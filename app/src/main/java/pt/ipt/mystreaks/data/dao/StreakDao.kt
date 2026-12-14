package pt.ipt.mystreaks.data.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow
import pt.ipt.mystreaks.data.model.Streak

@Dao
interface StreakDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(streak: Streak): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(streak: Streak): Long

    @Update
    suspend fun update(streak: Streak)

    @Delete
    suspend fun delete(streak: Streak)

    @Query("UPDATE streaks_table SET deletedAt = :now, updatedAt = :now, isDirty = 1 WHERE id = :id")
    suspend fun softDelete(id: Int, now: Long)

    @Query("UPDATE streaks_table SET deletedAt = NULL, updatedAt = :now, isDirty = 1 WHERE id = :id")
    suspend fun restoreDeleted(id: Int, now: Long)

    @Query("SELECT * FROM streaks_table WHERE deletedAt IS NOT NULL ORDER BY deletedAt DESC")
    suspend fun getDeletedStreaksSync(): List<Streak>

    @Query("DELETE FROM streaks_table WHERE id = :id")
    suspend fun purgeById(id: Int)

    @Query("SELECT * FROM streaks_table WHERE isArchived = 0 AND deletedAt IS NULL ORDER BY orderIndex ASC, id ASC")
    fun getActiveStreaks(): Flow<List<Streak>>

    @Query("SELECT * FROM streaks_table WHERE isArchived = 1 AND deletedAt IS NULL ORDER BY id ASC")
    fun getArchivedStreaks(): Flow<List<Streak>>

    @Query("SELECT * FROM streaks_table WHERE isArchived = 0 AND deletedAt IS NULL ORDER BY orderIndex ASC, id ASC")
    suspend fun getActiveStreaksList(): List<Streak>

    @Update
    suspend fun updateAll(streaks: List<Streak>)

    @Query("SELECT * FROM streaks_table WHERE id = :id AND deletedAt IS NULL")
    suspend fun getStreakById(id: Int): Streak?

    @Query("SELECT * FROM streaks_table WHERE deletedAt IS NULL")
    suspend fun getAllStreaksSync(): List<Streak>

    @Query("SELECT * FROM streaks_table")
    suspend fun getAllStreaksIncludingDeletedSync(): List<Streak>

    @Query("UPDATE streaks_table SET tag = :newName, updatedAt = :now, isDirty = 1 WHERE LOWER(TRIM(tag)) = LOWER(TRIM(:oldName)) AND deletedAt IS NULL")
    suspend fun renameTag(oldName: String, newName: String, now: Long)

    @Query("SELECT DISTINCT tag FROM streaks_table WHERE tag IS NOT NULL AND tag != '' AND deletedAt IS NULL")
    suspend fun getAllTagsSync(): List<String>

    // Sync queries
    @Query("SELECT * FROM streaks_table WHERE isDirty = 1")
    suspend fun getDirtyStreaks(): List<Streak>

    @Query("SELECT * FROM streaks_table WHERE syncId = :syncId LIMIT 1")
    suspend fun getStreakBySyncId(syncId: String): Streak?

    @Query("UPDATE streaks_table SET baseRevision = :rev, isDirty = CASE WHEN updatedAt = :expectedUpdatedAt THEN 0 ELSE isDirty END WHERE syncId = :syncId")
    suspend fun markSynced(syncId: String, rev: Long, expectedUpdatedAt: Long)

    @Query("UPDATE streaks_table SET baseRevision = :rev, isDirty = 1 WHERE syncId = :syncId")
    suspend fun updateBaseRevisionAndDirty(syncId: String, rev: Long)
}
