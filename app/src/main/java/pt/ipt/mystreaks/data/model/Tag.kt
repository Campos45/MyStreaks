package pt.ipt.mystreaks.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

@Entity(
    tableName = "tags",
    indices = [
        Index(value = ["syncId"], unique = true),
        Index(value = ["deletedAt"]),
        Index(value = ["isDirty"])
    ]
)
data class Tag(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val name: String,
    val color: String,
    val type: String,
    val syncId: String = UUID.randomUUID().toString(),
    val updatedAt: Long = System.currentTimeMillis(),
    val deletedAt: Long? = null,
    val baseRevision: Long = 0L,
    val isDirty: Boolean = true
) {
    // ESTA LINHA É A CHAVE: Diz ao Android para mostrar apenas o nome no Dropdown
    override fun toString(): String {
        return name
    }
}