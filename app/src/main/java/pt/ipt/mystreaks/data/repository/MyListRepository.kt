package pt.ipt.mystreaks.data.repository

import kotlinx.coroutines.flow.Flow
import pt.ipt.mystreaks.data.dao.MyListDao
import pt.ipt.mystreaks.data.model.MyList
import pt.ipt.mystreaks.sync.SyncManager
import java.util.UUID

class MyListRepository(private val myListDao: MyListDao) {
    val activeLists: Flow<List<MyList>> = myListDao.getActiveLists()
    val archivedLists: Flow<List<MyList>> = myListDao.getArchivedLists()

    suspend fun insert(myList: MyList) {
        val now = System.currentTimeMillis()
        val prepared = myList.copy(
            syncId = myList.syncId.ifBlank { UUID.randomUUID().toString() },
            updatedAt = now,
            deletedAt = null,
            isDirty = true
        )
        myListDao.insert(prepared)
        SyncManager.notifyLocalMutation()
    }

    suspend fun update(myList: MyList) {
        val now = System.currentTimeMillis()
        val resolvedSyncId = myList.syncId.ifBlank { UUID.randomUUID().toString() }
        val latestRev = myListDao.getListBySyncId(resolvedSyncId)?.baseRevision
            ?: myListDao.getListById(myList.id)?.baseRevision
            ?: 0L
        val prepared = myList.copy(
            syncId = resolvedSyncId,
            updatedAt = now,
            baseRevision = maxOf(myList.baseRevision, latestRev),
            isDirty = true
        )
        myListDao.update(prepared)
        SyncManager.notifyLocalMutation()
    }

    suspend fun delete(myList: MyList) {
        myListDao.softDelete(myList.id, System.currentTimeMillis())
        SyncManager.notifyLocalMutation()
    }
}
