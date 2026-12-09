package pt.ipt.mystreaks.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "sync_conflicts")
data class SyncConflict(
    @PrimaryKey(autoGenerate = true)
    val id: Int = 0,
    val entityType: String,
    val entitySyncId: String,
    val fieldName: String,
    val description: String,
    val localValue: String?,
    val remoteValue: String?,
    val resolved: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)
