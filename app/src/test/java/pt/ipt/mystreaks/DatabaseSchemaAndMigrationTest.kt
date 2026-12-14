package pt.ipt.mystreaks

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pt.ipt.mystreaks.data.AppDatabase
import pt.ipt.mystreaks.sync.CryptoManager
import pt.ipt.mystreaks.utils.DateHelper
import java.io.File

class DatabaseSchemaAndMigrationTest {

    private fun locateSchemaFile(version: Int): File {
        val rel = "schemas/pt.ipt.mystreaks.data.AppDatabase/$version.json"
        val candidates = listOf(File(rel), File("app/$rel"))
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate Room schema file for version $version")
    }

    @Test
    fun migrationsChainContiguouslyFrom1To10() {
        val migrations = listOf(
            AppDatabase.MIGRATION_1_2,
            AppDatabase.MIGRATION_2_3,
            AppDatabase.MIGRATION_3_4,
            AppDatabase.MIGRATION_4_5,
            AppDatabase.MIGRATION_5_6,
            AppDatabase.MIGRATION_6_7,
            AppDatabase.MIGRATION_7_8,
            AppDatabase.MIGRATION_8_9,
            AppDatabase.MIGRATION_9_10
        )
        assertEquals(9, migrations.size)
        for ((idx, migration) in migrations.withIndex()) {
            assertEquals(idx + 1, migration.startVersion)
            assertEquals(idx + 2, migration.endVersion)
        }
    }

    @Test
    fun schemaV10IncludesAllDayAndChecklistColumns() {
        val v10Json = JsonParser.parseString(locateSchemaFile(10).readText()).asJsonObject
        assertEquals(10, v10Json.getAsJsonObject("database").get("version").asInt)
        val entities = v10Json.getAsJsonObject("database").getAsJsonArray("entities")
            .associateBy { it.asJsonObject.get("tableName").asString }

        val taskCols = entities.getValue("tasks_table").asJsonObject
            .getAsJsonArray("fields").map { it.asJsonObject.get("columnName").asString }.toSet()
        assertTrue(taskCols.contains("isAllDay"))

        val listCols = entities.getValue("lists_table").asJsonObject
            .getAsJsonArray("fields").map { it.asJsonObject.get("columnName").asString }.toSet()
        assertTrue(listCols.contains("checklistJson"))
    }

    @Test
    fun schemaV8ToV9MigratesDiaryPrimaryKeyAndKeepsAllSyncIndices() {
        val v8Json = JsonParser.parseString(locateSchemaFile(8).readText()).asJsonObject
        val v9Json = JsonParser.parseString(locateSchemaFile(9).readText()).asJsonObject

        assertEquals(8, v8Json.getAsJsonObject("database").get("version").asInt)
        assertEquals(9, v9Json.getAsJsonObject("database").get("version").asInt)

        val v8Entities = v8Json.getAsJsonObject("database").getAsJsonArray("entities")
            .associateBy { it.asJsonObject.get("tableName").asString }
        val v9Entities = v9Json.getAsJsonObject("database").getAsJsonArray("entities")
            .associateBy { it.asJsonObject.get("tableName").asString }

        val diaryV8Pk = v8Entities.getValue("diary_entries").asJsonObject
            .getAsJsonObject("primaryKey").getAsJsonArray("columnNames")
            .map { it.asString }
        val diaryV9Pk = v9Entities.getValue("diary_entries").asJsonObject
            .getAsJsonObject("primaryKey").getAsJsonArray("columnNames")
            .map { it.asString }

        assertEquals(listOf("dateMillis"), diaryV8Pk)
        assertEquals(listOf("dateIso"), diaryV9Pk)

        val expectedUniqueSyncIndices = mapOf(
            "streaks_table" to "index_streaks_table_syncId",
            "tasks_table" to "index_tasks_table_syncId",
            "lists_table" to "index_lists_table_syncId",
            "tags" to "index_tags_syncId",
            "diary_entries" to "index_diary_entries_syncId"
        )
        for ((table, expectedIndex) in expectedUniqueSyncIndices) {
            val indices = v9Entities.getValue(table).asJsonObject.getAsJsonArray("indices")
                .map { it.asJsonObject }
            val match = indices.firstOrNull { it.get("name").asString == expectedIndex }
            assertTrue("Missing index $expectedIndex on $table", match != null)
            assertTrue("Index $expectedIndex on $table must be unique", match!!.get("unique").asBoolean)
        }

        val streaksIndices = v9Entities.getValue("streaks_table").asJsonObject
            .getAsJsonArray("indices").map { it.asJsonObject.get("name").asString }.toSet()
        assertTrue(streaksIndices.contains("index_streaks_table_deletedAt_isArchived"))
        assertTrue(streaksIndices.contains("index_streaks_table_isDirty"))

        val tasksIndices = v9Entities.getValue("tasks_table").asJsonObject
            .getAsJsonArray("indices").map { it.asJsonObject.get("name").asString }.toSet()
        assertTrue(tasksIndices.contains("index_tasks_table_deletedAt_isCompleted"))
        assertTrue(tasksIndices.contains("index_tasks_table_dueDate"))
        assertTrue(tasksIndices.contains("index_tasks_table_isDirty"))
    }

    @Test
    fun deterministicBackfillIdsAreUuidAndTimezoneDiaryDatesDeduplicateByIsoDay() {
        val id1 = CryptoManager.deterministicSyncId("diary", "2026-12-12")
        val id2 = CryptoManager.deterministicSyncId("diary", "2026-12-12")
        val idOther = CryptoManager.deterministicSyncId("streak", "D:Meditar")
        assertEquals(id1, id2)
        assertFalse(id1 == idOther)

        val d = java.time.LocalDate.of(2026, 12, 12)
        val morning = DateHelper.startOfDayMillis(d) + 3_600_000L
        val evening = DateHelper.startOfDayMillis(d) + 72_000_000L
        assertEquals("2026-12-12", DateHelper.toLocalDate(morning).toString())
        assertEquals("2026-12-12", DateHelper.toLocalDate(evening).toString())
    }
}
