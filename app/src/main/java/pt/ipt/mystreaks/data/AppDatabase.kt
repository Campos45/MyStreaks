package pt.ipt.mystreaks.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import pt.ipt.mystreaks.data.dao.AppLogDao
import pt.ipt.mystreaks.data.dao.DiaryDao
import pt.ipt.mystreaks.data.dao.MyListDao
import pt.ipt.mystreaks.data.dao.StreakDao
import pt.ipt.mystreaks.data.dao.SyncConflictDao
import pt.ipt.mystreaks.data.dao.TagDao
import pt.ipt.mystreaks.data.dao.TaskDao
import pt.ipt.mystreaks.data.model.AppLog
import pt.ipt.mystreaks.data.model.DiaryEntry
import pt.ipt.mystreaks.data.model.MyList
import pt.ipt.mystreaks.data.model.Streak
import pt.ipt.mystreaks.data.model.SyncConflict
import pt.ipt.mystreaks.data.model.Tag
import pt.ipt.mystreaks.data.model.Task
import pt.ipt.mystreaks.sync.CryptoManager
import pt.ipt.mystreaks.utils.DateHelper
import java.util.UUID

@Database(
    entities = [
        Task::class,
        AppLog::class,
        Streak::class,
        Tag::class,
        MyList::class,
        DiaryEntry::class,
        SyncConflict::class
    ],
    version = 10,
    exportSchema = true
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {

    abstract fun taskDao(): TaskDao
    abstract fun appLogDao(): AppLogDao
    abstract fun streakDao(): StreakDao
    abstract fun tagDao(): TagDao
    abstract fun myListDao(): MyListDao
    abstract fun diaryDao(): DiaryDao
    abstract fun syncConflictDao(): SyncConflictDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `tags` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `color` TEXT NOT NULL, `type` TEXT NOT NULL DEFAULT 'S')")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `lists_table` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `content` TEXT NOT NULL DEFAULT '',
                        `tag` TEXT,
                        `backgroundColor` TEXT,
                        `isPinned` INTEGER NOT NULL DEFAULT 0,
                        `orderIndex` INTEGER NOT NULL DEFAULT 0,
                        `isArchived` INTEGER NOT NULL DEFAULT 0
                    )
                """.trimIndent())
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `tasks_table` ADD COLUMN `completionNote` TEXT")
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `diary_entries` (
                        `dateMillis` INTEGER PRIMARY KEY NOT NULL,
                        `content` TEXT NOT NULL DEFAULT '',
                        `updatedAt` INTEGER NOT NULL DEFAULT 0
                    )
                """.trimIndent())
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `tasks_table` ADD COLUMN `endDate` INTEGER")
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `tasks_table` ADD COLUMN `reminderMinutesBefore` INTEGER DEFAULT 15")
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val now = System.currentTimeMillis()

                // 1. Add sync columns to all 5 synced tables
                db.execSQL("ALTER TABLE `streaks_table` ADD COLUMN `syncId` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `streaks_table` ADD COLUMN `updatedAt` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `streaks_table` ADD COLUMN `deletedAt` INTEGER")
                db.execSQL("ALTER TABLE `streaks_table` ADD COLUMN `baseRevision` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `streaks_table` ADD COLUMN `isDirty` INTEGER NOT NULL DEFAULT 1")

                db.execSQL("ALTER TABLE `tasks_table` ADD COLUMN `recurrenceId` TEXT")
                db.execSQL("ALTER TABLE `tasks_table` ADD COLUMN `syncId` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `tasks_table` ADD COLUMN `updatedAt` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `tasks_table` ADD COLUMN `deletedAt` INTEGER")
                db.execSQL("ALTER TABLE `tasks_table` ADD COLUMN `baseRevision` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `tasks_table` ADD COLUMN `isDirty` INTEGER NOT NULL DEFAULT 1")

                db.execSQL("ALTER TABLE `lists_table` ADD COLUMN `syncId` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `lists_table` ADD COLUMN `updatedAt` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `lists_table` ADD COLUMN `deletedAt` INTEGER")
                db.execSQL("ALTER TABLE `lists_table` ADD COLUMN `baseRevision` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `lists_table` ADD COLUMN `isDirty` INTEGER NOT NULL DEFAULT 1")

                db.execSQL("ALTER TABLE `tags` ADD COLUMN `syncId` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `tags` ADD COLUMN `updatedAt` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `tags` ADD COLUMN `deletedAt` INTEGER")
                db.execSQL("ALTER TABLE `tags` ADD COLUMN `baseRevision` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `tags` ADD COLUMN `isDirty` INTEGER NOT NULL DEFAULT 1")

                db.execSQL("ALTER TABLE `diary_entries` ADD COLUMN `mood` TEXT")
                db.execSQL("ALTER TABLE `diary_entries` ADD COLUMN `syncId` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `diary_entries` ADD COLUMN `deletedAt` INTEGER")
                db.execSQL("ALTER TABLE `diary_entries` ADD COLUMN `baseRevision` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `diary_entries` ADD COLUMN `isDirty` INTEGER NOT NULL DEFAULT 1")

                // 2. Backfill deterministic UUID v5 syncIds (matching desktop importer.rs)
                backfillSyncIds(db, "streaks_table", "SELECT id, type, name FROM streaks_table") { cursor ->
                    val id = cursor.getInt(0)
                    val type = cursor.getString(1) ?: "D"
                    val name = cursor.getString(2) ?: ""
                    id to CryptoManager.deterministicSyncId("streak", "$type:$name")
                }
                db.execSQL("UPDATE `streaks_table` SET `updatedAt` = ? WHERE `updatedAt` = 0", arrayOf(now))

                backfillSyncIds(db, "tasks_table", "SELECT id, name, dueDate, orderIndex FROM tasks_table") { cursor ->
                    val id = cursor.getInt(0)
                    val name = cursor.getString(1) ?: ""
                    val dueDate = if (cursor.isNull(2)) 0L else cursor.getLong(2)
                    val orderIndex = cursor.getInt(3)
                    id to CryptoManager.deterministicSyncId("task", "$name:$dueDate:$orderIndex")
                }
                db.execSQL("UPDATE `tasks_table` SET `updatedAt` = ? WHERE `updatedAt` = 0", arrayOf(now))

                backfillSyncIds(db, "lists_table", "SELECT id, name, orderIndex FROM lists_table") { cursor ->
                    val id = cursor.getInt(0)
                    val name = (cursor.getString(1) ?: "").trim().ifEmpty { "Sem título" }
                    val orderIndex = cursor.getInt(2)
                    id to CryptoManager.deterministicSyncId("list", "$name:$orderIndex")
                }
                db.execSQL("UPDATE `lists_table` SET `updatedAt` = ? WHERE `updatedAt` = 0", arrayOf(now))

                backfillSyncIds(db, "tags", "SELECT id, type, name FROM tags") { cursor ->
                    val id = cursor.getInt(0)
                    val type = cursor.getString(1) ?: "S"
                    val name = cursor.getString(2) ?: ""
                    id to CryptoManager.deterministicSyncId("tag", "$type:$name")
                }
                db.execSQL("UPDATE `tags` SET `updatedAt` = ? WHERE `updatedAt` = 0", arrayOf(now))

                val diaryUpdates = mutableListOf<Pair<Long, String>>()
                val seenDiaryIds = hashSetOf<String>()
                db.query("SELECT dateMillis FROM diary_entries").use { cursor ->
                    while (cursor.moveToNext()) {
                        val dateMillis = cursor.getLong(0)
                        val dateIso = DateHelper.toLocalDate(dateMillis).toString()
                        var sid = CryptoManager.deterministicSyncId("diary", dateIso)
                        if (!seenDiaryIds.add(sid)) {
                            sid = UUID.randomUUID().toString()
                            seenDiaryIds.add(sid)
                        }
                        diaryUpdates.add(dateMillis to sid)
                    }
                }
                db.compileStatement(
                    "UPDATE `diary_entries` SET `syncId` = ?, `updatedAt` = CASE WHEN `updatedAt` = 0 THEN ? ELSE `updatedAt` END WHERE `dateMillis` = ?"
                ).use { stmt ->
                    for ((dateMillis, sid) in diaryUpdates) {
                        stmt.clearBindings()
                        stmt.bindString(1, sid)
                        stmt.bindLong(2, now)
                        stmt.bindLong(3, dateMillis)
                        stmt.executeUpdateDelete()
                    }
                }

                // 3. Create Room-expected unique indices on syncId
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_streaks_table_syncId` ON `streaks_table` (`syncId`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_tasks_table_syncId` ON `tasks_table` (`syncId`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_lists_table_syncId` ON `lists_table` (`syncId`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_tags_syncId` ON `tags` (`syncId`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_diary_entries_syncId` ON `diary_entries` (`syncId`)")

                // 4. Create sync_conflicts table
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `sync_conflicts` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `entityType` TEXT NOT NULL,
                        `entitySyncId` TEXT NOT NULL,
                        `fieldName` TEXT NOT NULL,
                        `description` TEXT NOT NULL,
                        `localValue` TEXT,
                        `remoteValue` TEXT,
                        `resolved` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL
                    )
                """.trimIndent())
            }

            private fun backfillSyncIds(
                db: SupportSQLiteDatabase,
                table: String,
                selectQuery: String,
                compute: (android.database.Cursor) -> Pair<Int, String>
            ) {
                val updates = mutableListOf<Pair<Int, String>>()
                val seen = hashSetOf<String>()
                db.query(selectQuery).use { cursor ->
                    while (cursor.moveToNext()) {
                        val (id, candidate) = compute(cursor)
                        val uniqueId = if (seen.add(candidate)) candidate else {
                            UUID.randomUUID().toString().also { seen.add(it) }
                        }
                        updates.add(id to uniqueId)
                    }
                }
                db.compileStatement("UPDATE `$table` SET `syncId` = ? WHERE `id` = ?").use { stmt ->
                    for ((id, syncId) in updates) {
                        stmt.clearBindings()
                        stmt.bindString(1, syncId)
                        stmt.bindLong(2, id.toLong())
                        stmt.executeUpdateDelete()
                    }
                }
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_table_deletedAt_isCompleted` ON `tasks_table` (`deletedAt`, `isCompleted`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_table_dueDate` ON `tasks_table` (`dueDate`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_table_isDirty` ON `tasks_table` (`isDirty`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_streaks_table_deletedAt_isArchived` ON `streaks_table` (`deletedAt`, `isArchived`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_streaks_table_isDirty` ON `streaks_table` (`isDirty`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_lists_table_deletedAt_isArchived` ON `lists_table` (`deletedAt`, `isArchived`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_lists_table_isDirty` ON `lists_table` (`isDirty`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_tags_deletedAt` ON `tags` (`deletedAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_tags_isDirty` ON `tags` (`isDirty`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_diary_entries_deletedAt` ON `diary_entries` (`deletedAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_diary_entries_isDirty` ON `diary_entries` (`isDirty`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_logs_table_timestamp` ON `logs_table` (`timestamp`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_sync_conflicts_resolved` ON `sync_conflicts` (`resolved`)")
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `diary_entries_new` (
                        `dateMillis` INTEGER NOT NULL,
                        `content` TEXT NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        `mood` TEXT,
                        `syncId` TEXT NOT NULL,
                        `deletedAt` INTEGER,
                        `baseRevision` INTEGER NOT NULL,
                        `isDirty` INTEGER NOT NULL,
                        `dateIso` TEXT NOT NULL,
                        PRIMARY KEY(`dateIso`)
                    )
                """.trimIndent())

                data class Row(
                    val dateMillis: Long,
                    val content: String,
                    val updatedAt: Long,
                    val mood: String?,
                    val syncId: String,
                    val deletedAt: Long?,
                    val baseRevision: Long,
                    val isDirty: Int,
                    val dateIso: String
                )

                val dedupedByIso = linkedMapOf<String, Row>()
                db.query("SELECT dateMillis, content, updatedAt, mood, syncId, deletedAt, baseRevision, isDirty FROM diary_entries").use { cursor ->
                    while (cursor.moveToNext()) {
                        val dateMillis = cursor.getLong(0)
                        val content = cursor.getString(1) ?: ""
                        val updatedAt = cursor.getLong(2)
                        val mood = if (cursor.isNull(3)) null else cursor.getString(3)
                        val syncId = cursor.getString(4)?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
                        val deletedAt = if (cursor.isNull(5)) null else cursor.getLong(5)
                        val baseRevision = cursor.getLong(6)
                        val isDirty = cursor.getInt(7)
                        val dateIso = DateHelper.toLocalDate(dateMillis).toString()
                        val candidate = Row(dateMillis, content, updatedAt, mood, syncId, deletedAt, baseRevision, isDirty, dateIso)
                        val existing = dedupedByIso[dateIso]
                        if (existing == null || candidate.updatedAt >= existing.updatedAt) {
                            dedupedByIso[dateIso] = candidate
                        }
                    }
                }

                val seenSyncIds = hashSetOf<String>()
                db.compileStatement("""
                    INSERT OR REPLACE INTO `diary_entries_new`
                    (`dateMillis`, `content`, `updatedAt`, `mood`, `syncId`, `deletedAt`, `baseRevision`, `isDirty`, `dateIso`)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent()).use { stmt ->
                    for (row in dedupedByIso.values) {
                        val uniqueSyncId = if (seenSyncIds.add(row.syncId)) {
                            row.syncId
                        } else {
                            UUID.randomUUID().toString().also { seenSyncIds.add(it) }
                        }
                        stmt.clearBindings()
                        stmt.bindLong(1, row.dateMillis)
                        stmt.bindString(2, row.content)
                        stmt.bindLong(3, row.updatedAt)
                        if (row.mood != null) stmt.bindString(4, row.mood) else stmt.bindNull(4)
                        stmt.bindString(5, uniqueSyncId)
                        if (row.deletedAt != null) stmt.bindLong(6, row.deletedAt) else stmt.bindNull(6)
                        stmt.bindLong(7, row.baseRevision)
                        stmt.bindLong(8, row.isDirty.toLong())
                        stmt.bindString(9, row.dateIso)
                        stmt.executeInsert()
                    }
                }

                db.execSQL("DROP TABLE `diary_entries`")
                db.execSQL("ALTER TABLE `diary_entries_new` RENAME TO `diary_entries`")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_diary_entries_syncId` ON `diary_entries` (`syncId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_diary_entries_deletedAt` ON `diary_entries` (`deletedAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_diary_entries_isDirty` ON `diary_entries` (`isDirty`)")
            }
        }

        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `tasks_table` ADD COLUMN `isAllDay` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `lists_table` ADD COLUMN `checklistJson` TEXT NOT NULL DEFAULT '[]'")
            }
        }

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "mystreaks_database"
                )
                    .addMigrations(
                        MIGRATION_1_2,
                        MIGRATION_2_3,
                        MIGRATION_3_4,
                        MIGRATION_4_5,
                        MIGRATION_5_6,
                        MIGRATION_6_7,
                        MIGRATION_7_8,
                        MIGRATION_8_9,
                        MIGRATION_9_10
                    )
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
