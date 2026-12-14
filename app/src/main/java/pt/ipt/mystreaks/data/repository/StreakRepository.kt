package pt.ipt.mystreaks.data.repository

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import pt.ipt.mystreaks.data.dao.StreakDao
import pt.ipt.mystreaks.data.model.Streak
import pt.ipt.mystreaks.sync.SyncManager
import java.util.UUID

class StreakRepository(private val streakDao: StreakDao) {

    val activeStreaks: Flow<List<Streak>> = streakDao.getActiveStreaks()
        .map { list -> list.map { it.toDynamicStreak() } }
        .flowOn(Dispatchers.Default)
    val archivedStreaks: Flow<List<Streak>> = streakDao.getArchivedStreaks()
        .map { list -> list.map { it.toDynamicStreak() } }
        .flowOn(Dispatchers.Default)

    suspend fun insert(streak: Streak): Long {
        val now = System.currentTimeMillis()
        val prepared = streak.withSyncedDynamicState(now).copy(
            syncId = streak.syncId.ifBlank { UUID.randomUUID().toString() },
            updatedAt = now,
            deletedAt = null,
            isDirty = true
        )
        return streakDao.insert(prepared).also { SyncManager.notifyLocalMutation() }
    }

    suspend fun update(streak: Streak) {
        val now = System.currentTimeMillis()
        val resolvedSyncId = streak.syncId.ifBlank { UUID.randomUUID().toString() }
        val latestRev = streakDao.getStreakBySyncId(resolvedSyncId)?.baseRevision
            ?: streakDao.getStreakById(streak.id)?.baseRevision
            ?: 0L
        val prepared = streak.withSyncedDynamicState(now).copy(
            syncId = resolvedSyncId,
            updatedAt = now,
            baseRevision = maxOf(streak.baseRevision, latestRev),
            isDirty = true
        )
        streakDao.update(prepared)
        SyncManager.notifyLocalMutation()
    }

    suspend fun delete(streak: Streak) {
        streakDao.softDelete(streak.id, System.currentTimeMillis())
        SyncManager.notifyLocalMutation()
    }

    suspend fun restore(streak: Streak) {
        streakDao.restoreDeleted(streak.id, System.currentTimeMillis())
        SyncManager.notifyLocalMutation()
    }
}
