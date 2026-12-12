package pt.ipt.mystreaks.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import pt.ipt.mystreaks.utils.DateHelper

@Entity(
    tableName = "diary_entries",
    indices = [
        Index(value = ["syncId"], unique = true),
        Index(value = ["deletedAt"]),
        Index(value = ["isDirty"])
    ]
)
data class DiaryEntry(
    val dateMillis: Long, // Local start of day millis (kept for compatibility/export)
    val content: String = "",
    val updatedAt: Long = System.currentTimeMillis(),
    val mood: String? = null,
    val syncId: String = "",
    val deletedAt: Long? = null,
    val baseRevision: Long = 0L,
    val isDirty: Boolean = true,
    @PrimaryKey val dateIso: String = DateHelper.toLocalDate(dateMillis).toString()
)
