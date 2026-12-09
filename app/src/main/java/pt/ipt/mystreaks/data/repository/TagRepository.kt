package pt.ipt.mystreaks.data.repository

import kotlinx.coroutines.flow.Flow
import pt.ipt.mystreaks.data.dao.TagDao
import pt.ipt.mystreaks.data.model.Tag
import pt.ipt.mystreaks.sync.SyncManager
import java.util.UUID

class TagRepository(private val tagDao: TagDao) {

    val allTags: Flow<List<Tag>> = tagDao.getAllTags()

    suspend fun insert(tag: Tag) {
        val now = System.currentTimeMillis()
        val prepared = tag.copy(
            syncId = tag.syncId.ifBlank { UUID.randomUUID().toString() },
            updatedAt = now,
            deletedAt = null,
            isDirty = true
        )
        tagDao.insert(prepared)
        SyncManager.notifyLocalMutation()
    }

    suspend fun delete(tag: Tag) {
        tagDao.softDelete(tag.id, System.currentTimeMillis())
        SyncManager.notifyLocalMutation()
    }
}
