package pt.ipt.mystreaks.data.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import pt.ipt.mystreaks.data.model.DiaryEntry

@Dao
interface DiaryDao {
    @Query("SELECT * FROM diary_entries WHERE dateMillis = :dayMillis AND deletedAt IS NULL LIMIT 1")
    suspend fun getEntryByDate(dayMillis: Long): DiaryEntry?

    @Query("SELECT * FROM diary_entries WHERE dateMillis = :dayMillis LIMIT 1")
    suspend fun getEntryByDateIncludingDeleted(dayMillis: Long): DiaryEntry?

    @Query("SELECT * FROM diary_entries WHERE dateMillis = :dayMillis AND deletedAt IS NULL LIMIT 1")
    fun getEntryByDateFlow(dayMillis: Long): Flow<DiaryEntry?>

    @Query("SELECT * FROM diary_entries WHERE deletedAt IS NULL")
    fun getAllEntriesFlow(): Flow<List<DiaryEntry>>

    @Query("SELECT * FROM diary_entries WHERE deletedAt IS NULL")
    suspend fun getAllEntriesSync(): List<DiaryEntry>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: DiaryEntry)

    @Delete
    suspend fun delete(entry: DiaryEntry)

    @Query("UPDATE diary_entries SET deletedAt = :now, updatedAt = :now, isDirty = 1 WHERE dateMillis = :dayMillis")
    suspend fun softDelete(dayMillis: Long, now: Long)

    // Sync queries
    @Query("SELECT * FROM diary_entries WHERE isDirty = 1")
    suspend fun getDirtyEntries(): List<DiaryEntry>

    @Query("SELECT * FROM diary_entries WHERE syncId = :syncId LIMIT 1")
    suspend fun getEntryBySyncId(syncId: String): DiaryEntry?

    @Query("UPDATE diary_entries SET baseRevision = :rev, isDirty = 0 WHERE syncId = :syncId AND updatedAt = :expectedUpdatedAt")
    suspend fun markSynced(syncId: String, rev: Long, expectedUpdatedAt: Long)

    @Query("UPDATE diary_entries SET baseRevision = :rev, isDirty = 1 WHERE syncId = :syncId")
    suspend fun updateBaseRevisionAndDirty(syncId: String, rev: Long)
}
