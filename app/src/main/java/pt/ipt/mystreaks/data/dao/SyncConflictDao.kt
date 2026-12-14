package pt.ipt.mystreaks.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import pt.ipt.mystreaks.data.model.SyncConflict

@Dao
interface SyncConflictDao {
    @Query("SELECT * FROM sync_conflicts WHERE resolved = 0 ORDER BY id ASC")
    fun getUnresolvedConflictsFlow(): Flow<List<SyncConflict>>

    @Query("SELECT * FROM sync_conflicts WHERE resolved = 0 ORDER BY id ASC")
    suspend fun getUnresolvedConflictsSync(): List<SyncConflict>

    @Query("SELECT COUNT(*) FROM sync_conflicts WHERE resolved = 0")
    fun getUnresolvedCountFlow(): Flow<Int>

    @Query("SELECT * FROM sync_conflicts WHERE id = :id LIMIT 1")
    suspend fun getById(id: Int): SyncConflict?

    @Query("SELECT * FROM sync_conflicts WHERE entityType = :entityType AND entitySyncId = :entitySyncId AND resolved = 0 LIMIT 1")
    suspend fun getUnresolvedConflict(entityType: String, entitySyncId: String): SyncConflict?

    @Query("UPDATE sync_conflicts SET fieldName = :fieldName, description = :description, localValue = :localValue, remoteValue = :remoteValue, createdAt = :createdAt WHERE id = :id")
    suspend fun updateConflict(
        id: Int,
        fieldName: String,
        description: String,
        localValue: String?,
        remoteValue: String?,
        createdAt: Long
    )

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(conflict: SyncConflict): Long

    @Query("UPDATE sync_conflicts SET resolved = 1 WHERE id = :id")
    suspend fun markResolved(id: Int)

    @Query("UPDATE sync_conflicts SET resolved = 1 WHERE entityType = :entityType AND entitySyncId = :entitySyncId AND resolved = 0")
    suspend fun markResolvedForEntity(entityType: String, entitySyncId: String)

    @Query("DELETE FROM sync_conflicts WHERE resolved = 1")
    suspend fun clearResolved()
}
