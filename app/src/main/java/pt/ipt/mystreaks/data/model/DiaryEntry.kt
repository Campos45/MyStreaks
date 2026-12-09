package pt.ipt.mystreaks.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "diary_entries",
    indices = [Index(value = ["syncId"], unique = true)]
)
data class DiaryEntry(
    @PrimaryKey val dateMillis: Long, // Normalized start of day in local timezone millis
    val content: String = "",
    val updatedAt: Long = System.currentTimeMillis(),
    val mood: String? = null,
    val syncId: String = "",
    val deletedAt: Long? = null,
    val baseRevision: Long = 0L,
    val isDirty: Boolean = true
)
