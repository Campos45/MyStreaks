package pt.ipt.mystreaks

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pt.ipt.mystreaks.data.model.DiaryEntry
import pt.ipt.mystreaks.data.model.ListChecklistItem
import pt.ipt.mystreaks.data.model.MyList
import pt.ipt.mystreaks.data.model.Streak
import pt.ipt.mystreaks.data.model.StreakRecord
import pt.ipt.mystreaks.data.model.SubTask
import pt.ipt.mystreaks.data.model.Tag
import pt.ipt.mystreaks.data.model.Task
import pt.ipt.mystreaks.sync.SyncPayloadMapper
import pt.ipt.mystreaks.utils.DateHelper
import java.time.LocalDate

class SyncPayloadMapperTest {

    @Test
    fun streakPayload_roundtripsProtocolV1Json() {
        val todayMillis = DateHelper.startOfDayMillis(LocalDate.now())
        val streak = Streak(
            id = 4,
            name = "Meditar",
            type = "D",
            isArchived = false,
            orderIndex = 2,
            remindHour = 8,
            remindMinute = 30,
            tag = "Saúde",
            completedDates = listOf(todayMillis),
            notifyDays = listOf(1, 3, 5),
            history = listOf(StreakRecord(10, 1700000000000L, 1700864000000L)),
            syncId = "sync-streak-1"
        )

        val json = SyncPayloadMapper.streakToJson(streak)
        val obj = JsonParser.parseString(json).asJsonObject
        assertEquals("sync-streak-1", obj.get("sync_id").asString)
        assertFalse(obj.get("is_archived").asBoolean)
        assertTrue(obj.get("completed_dates_json").isJsonPrimitive)

        val restored = SyncPayloadMapper.streakFromJson(
            syncId = "sync-streak-1",
            json = json,
            revision = 7L,
            updatedAt = 1733702400000L,
            deletedAt = null,
            existing = streak
        )
        assertEquals(4, restored.id)
        assertEquals("Meditar", restored.name)
        assertEquals(1, restored.completedDates.size)
        assertEquals(listOf(1, 3, 5), restored.notifyDays)
        assertEquals(1, restored.history.size)
        assertEquals(7L, restored.baseRevision)
        assertFalse(restored.isDirty)
    }

    @Test
    fun taskPayload_roundtripsSubtasksAndPreservesLegacyPayload() {
        val existing = Task(
            id = 9,
            name = "Original",
            subTasks = listOf(SubTask("Passo 1", true)),
            syncId = "sync-task-1"
        )
        val remote = Task(
            name = "Atualizada",
            isCompleted = true,
            completionDate = 1733702400000L,
            subTasks = listOf(
                SubTask("Passo A", true, "sub-1"),
                SubTask("Passo B", false, "sub-2")
            ),
            priority = 5,
            tag = "Trabalho",
            orderIndex = 1,
            notes = "Detalhes",
            dueDate = 1733700000000L,
            endDate = 1733701000000L,
            reminderMinutesBefore = 15,
            recurrenceId = "rec-uuid",
            isArchived = false,
            completionNote = "Concluído",
            syncId = "sync-task-1"
        )

        val json = SyncPayloadMapper.taskToJson(remote)
        val applied = SyncPayloadMapper.taskFromJson(
            syncId = "sync-task-1",
            json = json,
            revision = 12L,
            updatedAt = 1733702500000L,
            deletedAt = null,
            existing = existing
        )

        assertEquals(9, applied.id)
        assertEquals("Atualizada", applied.name)
        assertEquals(5, applied.priority)
        assertTrue(applied.isCompleted)
        assertEquals("rec-uuid", applied.recurrenceId)
        assertEquals("Concluído", applied.completionNote)
        assertEquals(2, applied.subTasks.size)
        assertEquals("Passo A", applied.subTasks[0].name)
        assertTrue(applied.subTasks[0].isCompleted)
        assertEquals("sub-1", applied.subTasks[0].syncId)
        assertEquals(12L, applied.baseRevision)
        assertFalse(applied.isDirty)

        // Legacy payload without "subtasks" key preserves existing subtasks
        val legacyObj = JsonParser.parseString(json).asJsonObject
        legacyObj.remove("subtasks")
        val appliedLegacy = SyncPayloadMapper.taskFromJson(
            syncId = "sync-task-1",
            json = legacyObj.toString(),
            revision = 13L,
            updatedAt = 1733702600000L,
            deletedAt = null,
            existing = existing
        )
        assertEquals(1, appliedLegacy.subTasks.size)
        assertEquals("Passo 1", appliedLegacy.subTasks[0].name)
    }

    @Test
    fun streakMerge_unionsDatesAcrossDevices() {
        val day1 = DateHelper.startOfDayMillis(LocalDate.of(2026, 12, 7))
        val day2 = DateHelper.startOfDayMillis(LocalDate.of(2026, 12, 8))
        val day3 = DateHelper.startOfDayMillis(LocalDate.of(2026, 12, 9))

        val local = Streak(name = "Ler", type = "D", completedDates = listOf(day1, day2), syncId = "s1")
        val remote = Streak(name = "Ler", type = "D", completedDates = listOf(day2, day3), syncId = "s1")

        val mergedJson = SyncPayloadMapper.mergeStreakJsonDates(
            SyncPayloadMapper.streakToJson(local),
            SyncPayloadMapper.streakToJson(remote)
        )
        val merged = SyncPayloadMapper.streakFromJson("s1", mergedJson, 5L, 1000L, null)
        assertEquals(3, merged.completedDates.size)
        assertTrue(merged.completedDates.containsAll(listOf(day1, day2, day3)))
        assertEquals(1, merged.history.size)
        assertEquals(3, merged.history.first().count)
    }

    @Test
    fun listTagAndDiaryPayloads_roundtripCorrectly() {
        val list = MyList(
            id = 3,
            name = "Compras",
            content = "<b>Leite</b>",
            tag = "Casa",
            backgroundColor = "#FFFBEB",
            isPinned = true,
            orderIndex = 1,
            isArchived = false,
            syncId = "sync-list-1"
        )
        val listRestored = SyncPayloadMapper.listFromJson(
            syncId = "sync-list-1",
            json = SyncPayloadMapper.listToJson(list),
            revision = 2L,
            updatedAt = 100L,
            deletedAt = null,
            existing = list
        )
        assertEquals("Compras", listRestored.name)
        assertTrue(listRestored.isPinned)
        assertEquals(3, listRestored.id)

        val tag = Tag(id = 5, name = "Estudo", color = "#448AFF", type = "T", syncId = "sync-tag-1")
        val tagRestored = SyncPayloadMapper.tagFromJson(
            syncId = "sync-tag-1",
            json = SyncPayloadMapper.tagToJson(tag),
            revision = 3L,
            updatedAt = 200L,
            deletedAt = null,
            existing = tag
        )
        assertEquals("Estudo", tagRestored.name)
        assertEquals("#448AFF", tagRestored.color)
        assertEquals("T", tagRestored.type)

        val dateMillis = DateHelper.startOfDayMillis(LocalDate.of(2026, 12, 9))
        val diary = DiaryEntry(
            dateMillis = dateMillis,
            content = "Dia produtivo",
            updatedAt = 300L,
            mood = "😄",
            syncId = "sync-diary-1"
        )
        val diaryJson = SyncPayloadMapper.diaryToJson(diary)
        val diaryObj = JsonParser.parseString(diaryJson).asJsonObject
        assertEquals("2026-12-09", diaryObj.get("date_iso").asString)
        assertEquals("😄", diaryObj.get("mood").asString)

        val diaryRestored = SyncPayloadMapper.diaryFromJson(
            syncId = "sync-diary-1",
            json = diaryJson,
            revision = 4L,
            updatedAt = 300L,
            deletedAt = null
        )
        assertEquals(dateMillis, diaryRestored.dateMillis)
        assertEquals("Dia produtivo", diaryRestored.content)
        assertEquals("😄", diaryRestored.mood)
        assertNull(diaryRestored.deletedAt)
    }

    @Test
    fun normalizeServerUrl_handlesSchemesAndTailscaleHosts() {
        assertEquals("http://100.64.0.10:8443", pt.ipt.mystreaks.sync.SyncManager.normalizeServerUrl("100.64.0.10:8443/"))
        assertEquals("https://casaos.tail123.ts.net", pt.ipt.mystreaks.sync.SyncManager.normalizeServerUrl("casaos.tail123.ts.net/"))
        assertEquals("https://casaos.tail123.ts.net", pt.ipt.mystreaks.sync.SyncManager.normalizeServerUrl("HTTPS://casaos.tail123.ts.net/"))
        assertEquals("http://100.64.0.10:8443", pt.ipt.mystreaks.sync.SyncManager.normalizeServerUrl("HTTP://100.64.0.10:8443/"))
    }

    @Test
    fun areEntitiesSemanticallyEqual_handlesDerivedStreakNoiseAndRealChanges() {
        val localStreak = """
            {
              "sync_id":"s-1",
              "name":"Corrida",
              "type":"D",
              "is_archived":false,
              "order_index":0,
              "remind_hour":8,
              "remind_minute":0,
              "tag":"",
              "completed_dates_json":"[1700000000000,1700172800000]",
              "notify_days_json":"[5,1]",
              "history_json":"[{\"count\":1}]"
            }
        """.trimIndent()
        val remoteStreak = """
            {
              "sync_id":"s-1",
              "name":"Corrida",
              "type":"D",
              "is_archived":false,
              "order_index":0,
              "remind_hour":8,
              "remind_minute":0,
              "tag":null,
              "completed_dates_json":"[1700172800000,1700000000000]",
              "notify_days_json":"[1,5]",
              "history_json":"[]"
            }
        """.trimIndent()
        assertTrue(SyncPayloadMapper.areEntitiesSemanticallyEqual("streak", localStreak, null, remoteStreak, null))

        val changedStreak = remoteStreak.replace("Corrida", "Corrida 5km")
        assertFalse(SyncPayloadMapper.areEntitiesSemanticallyEqual("streak", localStreak, null, changedStreak, null))

        // Delete vs active must never be treated as equal; delete vs delete is equal
        assertFalse(SyncPayloadMapper.areEntitiesSemanticallyEqual("streak", localStreak, null, remoteStreak, 999L))
        assertTrue(SyncPayloadMapper.areEntitiesSemanticallyEqual("streak", localStreak, 500L, remoteStreak, 999L))

        val taskA = SyncPayloadMapper.taskToJson(
            Task(
                name = "Ler livro",
                isCompleted = true,
                subTasks = listOf(SubTask("Cap 1", true, "sub-a")),
                priority = 4,
                notes = "",
                syncId = "t-1"
            )
        )
        val taskB = """
            {
              "sync_id":"t-1",
              "name":"Ler livro",
              "is_completed":true,
              "completion_date":null,
              "priority":4,
              "tag":null,
              "order_index":0,
              "notes":null,
              "due_date":null,
              "end_date":null,
              "reminder_minutes_before":15,
              "recurrence_id":null,
              "is_archived":false,
              "completion_note":null,
              "subtasks":[{"sync_id":"other-uuid","name":"Cap 1","is_completed":true,"order_index":0}]
            }
        """.trimIndent()
        assertTrue(SyncPayloadMapper.areEntitiesSemanticallyEqual("task", taskA, null, taskB, null))
        assertFalse(
            SyncPayloadMapper.areEntitiesSemanticallyEqual(
                "task",
                taskA,
                null,
                taskB.replace("\"is_completed\":true", "\"is_completed\":false"),
                null
            )
        )
    }

    @Test
    fun allDayTasksAndListChecklists_roundtripAndCompareSemantically() {
        val allDayTask = Task(
            name = "Rever apontamentos",
            dueDate = 1_750_000_000_000L,
            endDate = null,
            isAllDay = true,
            reminderMinutesBefore = null,
            syncId = "task-all-day"
        )
        val jsonLocal = SyncPayloadMapper.taskToJson(allDayTask)
        val roundtripped = SyncPayloadMapper.taskFromJson(
            syncId = "task-all-day",
            json = jsonLocal,
            revision = 1L,
            updatedAt = 1_750_000_000_000L,
            deletedAt = null,
            existing = null
        )
        assertTrue(roundtripped.isAllDay)
        assertNull(roundtripped.endDate)

        // All-day task should treat reminder_minutes_before differences as semantically equal
        val jsonRemoteDifferentReminder = jsonLocal.replace(
            "\"reminder_minutes_before\":null",
            "\"reminder_minutes_before\":15"
        )
        assertTrue(
            SyncPayloadMapper.areEntitiesSemanticallyEqual(
                "task",
                jsonLocal,
                null,
                jsonRemoteDifferentReminder,
                null
            )
        )
        assertFalse(
            SyncPayloadMapper.areEntitiesSemanticallyEqual(
                "task",
                jsonLocal,
                null,
                jsonLocal.replace("\"is_all_day\":true", "\"is_all_day\":false"),
                null
            )
        )

        val checklist = listOf(
            ListChecklistItem(syncId = "i-1", text = "Comprar leite", isChecked = false, orderIndex = 0),
            ListChecklistItem(syncId = "i-2", text = "Pão", isChecked = true, orderIndex = 1)
        )
        val myList = MyList(
            name = "Supermercado",
            content = "<p>Notas</p>",
            checklistJson = SyncPayloadMapper.serializeListChecklist(checklist),
            syncId = "list-cl-1"
        )
        val listJson = SyncPayloadMapper.listToJson(myList)
        val parsedList = SyncPayloadMapper.listFromJson(
            syncId = "list-cl-1",
            json = listJson,
            revision = 1L,
            updatedAt = 1_750_000_000_000L,
            deletedAt = null,
            existing = null
        )
        val parsedChecklist = SyncPayloadMapper.parseListChecklist(parsedList.checklistJson)
        assertEquals(2, parsedChecklist.size)
        assertEquals("Comprar leite", parsedChecklist[0].text)
        assertFalse(parsedChecklist[0].isChecked)
        assertEquals("Pão", parsedChecklist[1].text)
        assertTrue(parsedChecklist[1].isChecked)

        val toggledChecklistJson = SyncPayloadMapper.serializeListChecklist(
            listOf(checklist[0].copy(isChecked = true), checklist[1])
        )
        val otherListJson = SyncPayloadMapper.listToJson(myList.copy(checklistJson = toggledChecklistJson))
        assertFalse(
            SyncPayloadMapper.areEntitiesSemanticallyEqual(
                "list",
                listJson,
                null,
                otherListJson,
                null
            )
        )
    }
}
