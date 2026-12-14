package pt.ipt.mystreaks.data.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import pt.ipt.mystreaks.data.model.Tag

@Dao
interface TagDao {
    @Query("SELECT * FROM tags WHERE deletedAt IS NULL")
    fun getAllTagsSyncList(): List<Tag>

    @Query("SELECT * FROM tags")
    suspend fun getAllTagsIncludingDeletedSync(): List<Tag>

    @Query("SELECT * FROM tags WHERE deletedAt IS NULL ORDER BY name ASC")
    fun getAllTags(): Flow<List<Tag>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(tag: Tag)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(tag: Tag)

    @Delete
    suspend fun delete(tag: Tag)

    @Query("UPDATE tags SET deletedAt = :now, updatedAt = :now, isDirty = 1 WHERE id = :id")
    suspend fun softDelete(id: Int, now: Long)

    @Query("UPDATE tags SET deletedAt = NULL, updatedAt = :now, isDirty = 1 WHERE id = :id")
    suspend fun restoreDeleted(id: Int, now: Long)

    @Query("SELECT * FROM tags WHERE deletedAt IS NOT NULL ORDER BY deletedAt DESC")
    suspend fun getDeletedTagsSync(): List<Tag>

    @Query("DELETE FROM tags WHERE id = :id")
    suspend fun purgeById(id: Int)

    @Query("SELECT * FROM tags WHERE LOWER(TRIM(name)) = LOWER(TRIM(:name)) AND type = :type AND deletedAt IS NULL LIMIT 1")
    suspend fun findByNameAndTypeIgnoreCase(name: String, type: String): Tag?

    // Sync queries
    @Query("SELECT * FROM tags WHERE isDirty = 1")
    suspend fun getDirtyTags(): List<Tag>

    @Query("SELECT * FROM tags WHERE syncId = :syncId LIMIT 1")
    suspend fun getTagBySyncId(syncId: String): Tag?

    @Query("UPDATE tags SET baseRevision = :rev, isDirty = CASE WHEN updatedAt = :expectedUpdatedAt THEN 0 ELSE isDirty END WHERE syncId = :syncId")
    suspend fun markSynced(syncId: String, rev: Long, expectedUpdatedAt: Long)

    @Query("UPDATE tags SET baseRevision = :rev, isDirty = 1 WHERE syncId = :syncId")
    suspend fun updateBaseRevisionAndDirty(syncId: String, rev: Long)
}
