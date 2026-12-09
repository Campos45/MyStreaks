package pt.ipt.mystreaks.data.repository

import kotlinx.coroutines.flow.Flow
import pt.ipt.mystreaks.data.dao.DiaryDao
import pt.ipt.mystreaks.data.model.DiaryEntry
import pt.ipt.mystreaks.sync.CryptoManager
import pt.ipt.mystreaks.sync.SyncManager
import pt.ipt.mystreaks.utils.DateHelper

class DiaryRepository(private val diaryDao: DiaryDao) {
    val allEntries: Flow<List<DiaryEntry>> = diaryDao.getAllEntriesFlow()

    fun getEntryByDateFlow(dayMillis: Long): Flow<DiaryEntry?> = diaryDao.getEntryByDateFlow(dayMillis)

    suspend fun getEntryByDate(dayMillis: Long): DiaryEntry? = diaryDao.getEntryByDate(dayMillis)

    suspend fun upsert(entry: DiaryEntry) {
        val now = System.currentTimeMillis()
        val existing = diaryDao.getEntryByDateIncludingDeleted(entry.dateMillis)
        val dateIso = DateHelper.toLocalDate(entry.dateMillis).toString()
        val syncId = entry.syncId.ifBlank {
            existing?.syncId?.ifBlank { null } ?: CryptoManager.deterministicSyncId("diary", dateIso)
        }
        val prepared = entry.copy(
            syncId = syncId,
            updatedAt = now,
            deletedAt = null,
            baseRevision = existing?.baseRevision ?: entry.baseRevision,
            isDirty = true
        )
        diaryDao.upsert(prepared)
        SyncManager.notifyLocalMutation()
    }

    suspend fun delete(entry: DiaryEntry) {
        diaryDao.softDelete(entry.dateMillis, System.currentTimeMillis())
        SyncManager.notifyLocalMutation()
    }
}
