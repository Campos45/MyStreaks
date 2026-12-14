package pt.ipt.mystreaks.ui.settings

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.asLiveData
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import pt.ipt.mystreaks.data.AppDatabase
import pt.ipt.mystreaks.data.model.Tag
import pt.ipt.mystreaks.data.repository.TagRepository
import pt.ipt.mystreaks.sync.SyncManager
import java.util.UUID

class TagViewModel(application: Application) : AndroidViewModel(application) {

    private val database: AppDatabase = AppDatabase.getDatabase(application)
    private val repository: TagRepository
    val allTags: LiveData<List<Tag>>

    init {
        val tagDao = database.tagDao()
        repository = TagRepository(tagDao)
        allTags = repository.allTags.asLiveData()
    }

    fun insert(tag: Tag) = viewModelScope.launch(Dispatchers.IO) {
        repository.insert(tag)
    }

    fun saveTag(editingTag: Tag?, name: String, color: String, type: String) = viewModelScope.launch(Dispatchers.IO) {
        val trimmedName = name.trim()
        if (trimmedName.isEmpty()) return@launch
        val now = System.currentTimeMillis()
        val resolvedSyncId = editingTag?.syncId?.ifBlank { UUID.randomUUID().toString() }
        val latestRev = if (resolvedSyncId != null) {
            database.tagDao().getTagBySyncId(resolvedSyncId)?.baseRevision ?: 0L
        } else {
            0L
        }
        val updatedTag = editingTag?.copy(
            name = trimmedName,
            color = color,
            type = type,
            syncId = resolvedSyncId!!,
            updatedAt = now,
            deletedAt = null,
            baseRevision = maxOf(editingTag.baseRevision, latestRev),
            isDirty = true
        ) ?: Tag(
            name = trimmedName,
            color = color,
            type = type,
            updatedAt = now,
            isDirty = true
        )

        val oldName = editingTag?.name?.trim()
        val renamed = oldName != null && oldName != trimmedName
        database.withTransaction {
            database.tagDao().upsert(updatedTag)
            if (renamed) {
                val targetOldName = oldName!!
                when (type) {
                    "S" -> database.streakDao().renameTag(targetOldName, trimmedName, now)
                    "T" -> database.taskDao().renameTag(targetOldName, trimmedName, now)
                    "L" -> database.myListDao().renameTag(targetOldName, trimmedName, now)
                    else -> {
                        database.streakDao().renameTag(targetOldName, trimmedName, now)
                        database.taskDao().renameTag(targetOldName, trimmedName, now)
                        database.myListDao().renameTag(targetOldName, trimmedName, now)
                    }
                }
            }
        }
        SyncManager.notifyLocalMutation()
    }

    fun delete(tag: Tag) = viewModelScope.launch(Dispatchers.IO) {
        repository.delete(tag)
    }
}