package pt.ipt.mystreaks.data.repository

import kotlinx.coroutines.flow.Flow
import pt.ipt.mystreaks.data.dao.DiaryDao
import pt.ipt.mystreaks.data.model.DiaryEntry
import pt.ipt.mystreaks.sync.CryptoManager
import pt.ipt.mystreaks.sync.SyncManager
import pt.ipt.mystreaks.utils.DateHelper

class DiaryRepository(private val diaryDao: DiaryDao) {
    val allEntries: Flow<List<DiaryEntry>> = diaryDao.getAllEntriesFlow()
    val entryDateIsosWithContent: Flow<List<String>> = diaryDao.getEntryDateIsosWithContentFlow()

    fun getEntryByDateIsoFlow(dateIso: String): Flow<DiaryEntry?> = diaryDao.getEntryByDateIsoFlow(dateIso)

    suspend fun getEntryByDateIso(dateIso: String): DiaryEntry? = diaryDao.getEntryByDateIso(dateIso)

    suspend fun upsert(entry: DiaryEntry) {
        val now = System.currentTimeMillis()
        val dateIso = entry.dateIso.ifBlank { DateHelper.toLocalDate(entry.dateMillis).toString() }
        val existing = diaryDao.getEntryByDateIsoIncludingDeleted(dateIso)
        val syncId = entry.syncId.ifBlank {
            existing?.syncId?.ifBlank { null } ?: CryptoManager.deterministicSyncId("diary", dateIso)
        }
        val prepared = entry.copy(
            dateIso = dateIso,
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
        val dateIso = entry.dateIso.ifBlank { DateHelper.toLocalDate(entry.dateMillis).toString() }
        diaryDao.softDeleteByDateIso(dateIso, System.currentTimeMillis())
        SyncManager.notifyLocalMutation()
    }

    suspend fun restore(dateIso: String) {
        diaryDao.restoreDeleted(dateIso, System.currentTimeMillis())
        SyncManager.notifyLocalMutation()
    }
}
