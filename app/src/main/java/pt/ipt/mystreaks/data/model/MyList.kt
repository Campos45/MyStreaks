package pt.ipt.mystreaks.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

@Entity(
    tableName = "lists_table",
    indices = [
        Index(value = ["syncId"], unique = true),
        Index(value = ["deletedAt", "isArchived"]),
        Index(value = ["isDirty"])
    ]
)
data class MyList(
    @PrimaryKey(autoGenerate = true)
    val id: Int = 0,
    val name: String,
    var content: String = "",
    var tag: String? = null,
    var backgroundColor: String? = null,

    // NOVO: Define se a lista está afixada no topo
    var isPinned: Boolean = false,

    var orderIndex: Int = 0,
    var isArchived: Boolean = false,
    var checklistJson: String = "[]",

    var syncId: String = UUID.randomUUID().toString(),
    var updatedAt: Long = System.currentTimeMillis(),
    var deletedAt: Long? = null,
    var baseRevision: Long = 0L,
    var isDirty: Boolean = true
)

data class ListChecklistItem(
    val syncId: String = UUID.randomUUID().toString(),
    var text: String = "",
    var isChecked: Boolean = false,
    var orderIndex: Int = 0
)