package pt.ipt.mystreaks.data.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow
import pt.ipt.mystreaks.data.model.MyList

@Dao
interface MyListDao {

    @Query("SELECT * FROM lists_table WHERE deletedAt IS NULL")
    fun getAllListsSync(): List<MyList>

    @Query("SELECT * FROM lists_table")
    suspend fun getAllListsIncludingDeletedSync(): List<MyList>

    @Query("SELECT * FROM lists_table WHERE id = :id AND deletedAt IS NULL LIMIT 1")
    suspend fun getListById(id: Int): MyList?

    @Query("UPDATE lists_table SET tag = :newName, updatedAt = :now, isDirty = 1 WHERE LOWER(TRIM(tag)) = LOWER(TRIM(:oldName)) AND deletedAt IS NULL")
    suspend fun renameTag(oldName: String, newName: String, now: Long)

    @Query("SELECT * FROM lists_table WHERE isArchived = 0 AND deletedAt IS NULL ORDER BY isPinned DESC, orderIndex ASC")
    fun getActiveLists(): Flow<List<MyList>>

    @Query("SELECT * FROM lists_table WHERE isArchived = 1 AND deletedAt IS NULL ORDER BY orderIndex ASC")
    fun getArchivedLists(): Flow<List<MyList>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(myList: MyList)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(myList: MyList)

    @Update
    suspend fun update(myList: MyList)

    @Delete
    suspend fun delete(myList: MyList)

    @Query("UPDATE lists_table SET deletedAt = :now, updatedAt = :now, isDirty = 1 WHERE id = :id")
    suspend fun softDelete(id: Int, now: Long)

    @Query("UPDATE lists_table SET deletedAt = NULL, updatedAt = :now, isDirty = 1 WHERE id = :id")
    suspend fun restoreDeleted(id: Int, now: Long)

    @Query("SELECT * FROM lists_table WHERE deletedAt IS NOT NULL ORDER BY deletedAt DESC")
    suspend fun getDeletedListsSync(): List<MyList>

    @Query("DELETE FROM lists_table WHERE id = :id")
    suspend fun purgeById(id: Int)

    // Sync queries
    @Query("SELECT * FROM lists_table WHERE isDirty = 1")
    suspend fun getDirtyLists(): List<MyList>

    @Query("SELECT * FROM lists_table WHERE syncId = :syncId LIMIT 1")
    suspend fun getListBySyncId(syncId: String): MyList?

    @Query("UPDATE lists_table SET baseRevision = :rev, isDirty = CASE WHEN updatedAt = :expectedUpdatedAt THEN 0 ELSE isDirty END WHERE syncId = :syncId")
    suspend fun markSynced(syncId: String, rev: Long, expectedUpdatedAt: Long)

    @Query("UPDATE lists_table SET baseRevision = :rev, isDirty = 1 WHERE syncId = :syncId")
    suspend fun updateBaseRevisionAndDirty(syncId: String, rev: Long)
}
