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
    @Query("SELECT * FROM diary_entries WHERE dateIso = :dateIso AND deletedAt IS NULL LIMIT 1")
    suspend fun getEntryByDateIso(dateIso: String): DiaryEntry?

    @Query("SELECT * FROM diary_entries WHERE dateIso = :dateIso LIMIT 1")
    suspend fun getEntryByDateIsoIncludingDeleted(dateIso: String): DiaryEntry?

    @Query("SELECT * FROM diary_entries WHERE dateIso = :dateIso AND deletedAt IS NULL LIMIT 1")
    fun getEntryByDateIsoFlow(dateIso: String): Flow<DiaryEntry?>

    @Query("SELECT * FROM diary_entries WHERE deletedAt IS NULL")
    fun getAllEntriesFlow(): Flow<List<DiaryEntry>>

    @Query("SELECT dateIso FROM diary_entries WHERE deletedAt IS NULL AND (length(trim(content)) > 0 OR (mood IS NOT NULL AND length(trim(mood)) > 0))")
    fun getEntryDateIsosWithContentFlow(): Flow<List<String>>

    @Query("SELECT * FROM diary_entries WHERE deletedAt IS NULL")
    suspend fun getAllEntriesSync(): List<DiaryEntry>

    @Query("SELECT * FROM diary_entries")
    suspend fun getAllEntriesIncludingDeletedSync(): List<DiaryEntry>

    @Query("SELECT * FROM diary_entries WHERE deletedAt IS NOT NULL ORDER BY deletedAt DESC")
    suspend fun getDeletedEntriesSync(): List<DiaryEntry>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: DiaryEntry)

    @Delete
    suspend fun delete(entry: DiaryEntry)

    @Query("UPDATE diary_entries SET deletedAt = :now, updatedAt = :now, isDirty = 1 WHERE dateIso = :dateIso")
    suspend fun softDeleteByDateIso(dateIso: String, now: Long)

    @Query("UPDATE diary_entries SET deletedAt = NULL, updatedAt = :now, isDirty = 1 WHERE dateIso = :dateIso")
    suspend fun restoreDeleted(dateIso: String, now: Long)

    @Query("DELETE FROM diary_entries WHERE dateIso = :dateIso")
    suspend fun purgeByDateIso(dateIso: String)

    // Sync queries
    @Query("SELECT * FROM diary_entries WHERE isDirty = 1")
    suspend fun getDirtyEntries(): List<DiaryEntry>

    @Query("SELECT * FROM diary_entries WHERE syncId = :syncId LIMIT 1")
    suspend fun getEntryBySyncId(syncId: String): DiaryEntry?

    @Query("UPDATE diary_entries SET baseRevision = :rev, isDirty = CASE WHEN updatedAt = :expectedUpdatedAt THEN 0 ELSE isDirty END WHERE syncId = :syncId")
    suspend fun markSynced(syncId: String, rev: Long, expectedUpdatedAt: Long)

    @Query("UPDATE diary_entries SET baseRevision = :rev, isDirty = 1 WHERE syncId = :syncId")
    suspend fun updateBaseRevisionAndDirty(syncId: String, rev: Long)
}
