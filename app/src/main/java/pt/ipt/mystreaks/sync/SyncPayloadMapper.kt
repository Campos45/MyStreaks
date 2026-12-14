package pt.ipt.mystreaks.sync

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import pt.ipt.mystreaks.data.model.DiaryEntry
import pt.ipt.mystreaks.data.model.ListChecklistItem
import pt.ipt.mystreaks.data.model.MyList
import pt.ipt.mystreaks.data.model.Streak
import pt.ipt.mystreaks.data.model.StreakRecord
import pt.ipt.mystreaks.data.model.SubTask
import pt.ipt.mystreaks.data.model.Tag
import pt.ipt.mystreaks.data.model.Task
import pt.ipt.mystreaks.utils.DateHelper
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Date
import java.util.Locale
import java.util.UUID

object SyncPayloadMapper {

    private val gson: Gson = Gson()
    private val nullSerializingGson: Gson = GsonBuilder().serializeNulls().create()

    fun streakToJson(streak: Streak): String {
        val obj = JsonObject().apply {
            addProperty("sync_id", streak.syncId)
            addProperty("name", streak.name)
            addProperty("type", streak.type)
            addProperty("is_archived", streak.isArchived)
            addProperty("order_index", streak.orderIndex)
            if (streak.remindHour != null) addProperty("remind_hour", streak.remindHour) else add("remind_hour", null)
            if (streak.remindMinute != null) addProperty("remind_minute", streak.remindMinute) else add("remind_minute", null)
            if (streak.tag != null) addProperty("tag", streak.tag) else add("tag", null)
            addProperty("completed_dates_json", gson.toJson(streak.completedDates))
            addProperty("notify_days_json", gson.toJson(streak.notifyDays))
            addProperty("history_json", gson.toJson(streak.history))
        }
        return nullSerializingGson.toJson(obj)
    }

    fun streakFromJson(
        syncId: String,
        json: String,
        revision: Long,
        updatedAt: Long,
        deletedAt: Long?,
        existing: Streak? = null
    ): Streak {
        val obj = JsonParser.parseString(json).asJsonObject
        val completedDatesJson = obj.getStringOrNull("completed_dates_json") ?: "[]"
        val notifyDaysJson = obj.getStringOrNull("notify_days_json") ?: "[]"
        val historyJson = obj.getStringOrNull("history_json") ?: "[]"

        val completedDates: List<Long> = runCatching {
            gson.fromJson<List<Long>>(completedDatesJson, object : TypeToken<List<Long>>() {}.type)
        }.getOrNull() ?: emptyList()

        val notifyDays: List<Int> = runCatching {
            gson.fromJson<List<Int>>(notifyDaysJson, object : TypeToken<List<Int>>() {}.type)
        }.getOrNull() ?: emptyList()

        val history: List<StreakRecord> = runCatching {
            gson.fromJson<List<StreakRecord>>(historyJson, object : TypeToken<List<StreakRecord>>() {}.type)
        }.getOrNull() ?: emptyList()

        val base = Streak(
            id = existing?.id ?: 0,
            name = obj.getStringOrNull("name") ?: "",
            type = obj.getStringOrNull("type") ?: "D",
            isArchived = obj.getBooleanOrFalse("is_archived"),
            orderIndex = obj.getIntOrDefault("order_index", 0),
            remindHour = obj.getIntOrNull("remind_hour"),
            remindMinute = obj.getIntOrNull("remind_minute"),
            remindExtra = existing?.remindExtra,
            tag = obj.getStringOrNull("tag"),
            lastResetDate = existing?.lastResetDate ?: System.currentTimeMillis(),
            currentStartDate = existing?.currentStartDate,
            lastIncrementDate = existing?.lastIncrementDate ?: 0L,
            completedDates = completedDates,
            notifyDays = notifyDays,
            history = history,
            syncId = syncId,
            updatedAt = updatedAt,
            deletedAt = deletedAt,
            baseRevision = revision,
            isDirty = false
        )
        return base.toDynamicStreak()
    }

    fun taskToJson(task: Task): String {
        val obj = JsonObject().apply {
            addProperty("sync_id", task.syncId)
            addProperty("name", task.name)
            addProperty("is_completed", task.isCompleted)
            if (task.completionDate != null) addProperty("completion_date", task.completionDate) else add("completion_date", null)
            addProperty("priority", task.priority)
            if (task.tag != null) addProperty("tag", task.tag) else add("tag", null)
            addProperty("order_index", task.orderIndex)
            if (task.notes != null) addProperty("notes", task.notes) else add("notes", null)
            if (task.dueDate != null) addProperty("due_date", task.dueDate) else add("due_date", null)
            if (task.endDate != null) addProperty("end_date", task.endDate) else add("end_date", null)
            if (task.reminderMinutesBefore != null) addProperty("reminder_minutes_before", task.reminderMinutesBefore) else add("reminder_minutes_before", null)
            if (task.recurrenceId != null) addProperty("recurrence_id", task.recurrenceId) else add("recurrence_id", null)
            addProperty("is_archived", task.isArchived)
            if (task.completionNote != null) addProperty("completion_note", task.completionNote) else add("completion_note", null)
            addProperty("is_all_day", task.isAllDay)
            val subsArr = JsonArray()
            task.subTasks.forEachIndexed { idx, sub ->
                val sid = (sub.syncId ?: "").ifBlank {
                    CryptoManager.deterministicSyncId("subtask", "${task.syncId}:$idx:${sub.name}")
                }
                subsArr.add(JsonObject().apply {
                    addProperty("sync_id", sid)
                    addProperty("name", sub.name)
                    addProperty("is_completed", sub.isCompleted)
                    addProperty("order_index", idx)
                })
            }
            add("subtasks", subsArr)
        }
        return nullSerializingGson.toJson(obj)
    }

    fun taskFromJson(
        syncId: String,
        json: String,
        revision: Long,
        updatedAt: Long,
        deletedAt: Long?,
        existing: Task? = null
    ): Task {
        val obj = JsonParser.parseString(json).asJsonObject
        val parsedSubTasks = if (obj.has("subtasks") && obj.get("subtasks").isJsonArray) {
            obj.getAsJsonArray("subtasks").mapNotNull { el ->
                if (!el.isJsonObject) return@mapNotNull null
                val sObj = el.asJsonObject
                val sName = sObj.getStringOrNull("name") ?: return@mapNotNull null
                SubTask(
                    name = sName,
                    isCompleted = sObj.getBooleanOrFalse("is_completed"),
                    syncId = sObj.getStringOrNull("sync_id")
                )
            }
        } else {
            existing?.subTasks ?: emptyList()
        }

        return Task(
            id = existing?.id ?: 0,
            name = obj.getStringOrNull("name") ?: "",
            isCompleted = obj.getBooleanOrFalse("is_completed"),
            completionDate = obj.getLongOrNull("completion_date"),
            subTasks = parsedSubTasks,
            priority = obj.getIntOrDefault("priority", 3).coerceIn(1, 5),
            tag = obj.getStringOrNull("tag"),
            orderIndex = obj.getIntOrDefault("order_index", 0),
            notes = obj.getStringOrNull("notes"),
            dueDate = obj.getLongOrNull("due_date"),
            endDate = obj.getLongOrNull("end_date"),
            reminderMinutesBefore = obj.getIntOrNull("reminder_minutes_before"),
            recurrenceId = obj.getStringOrNull("recurrence_id"),
            isArchived = obj.getBooleanOrFalse("is_archived"),
            completionNote = obj.getStringOrNull("completion_note"),
            isAllDay = obj.getBooleanOrFalse("is_all_day"),
            syncId = syncId,
            updatedAt = updatedAt,
            deletedAt = deletedAt,
            baseRevision = revision,
            isDirty = false
        )
    }

    fun listToJson(list: MyList): String {
        val obj = JsonObject().apply {
            addProperty("sync_id", list.syncId)
            addProperty("name", list.name)
            addProperty("content", list.content)
            if (list.tag != null) addProperty("tag", list.tag) else add("tag", null)
            if (list.backgroundColor != null) addProperty("background_color", list.backgroundColor) else add("background_color", null)
            addProperty("is_pinned", list.isPinned)
            addProperty("order_index", list.orderIndex)
            addProperty("is_archived", list.isArchived)
            addProperty("checklist_json", list.checklistJson.ifBlank { "[]" })
        }
        return nullSerializingGson.toJson(obj)
    }

    fun listFromJson(
        syncId: String,
        json: String,
        revision: Long,
        updatedAt: Long,
        deletedAt: Long?,
        existing: MyList? = null
    ): MyList {
        val obj = JsonParser.parseString(json).asJsonObject
        return MyList(
            id = existing?.id ?: 0,
            name = obj.getStringOrNull("name") ?: "Sem título",
            content = obj.getStringOrNull("content") ?: "",
            tag = obj.getStringOrNull("tag"),
            backgroundColor = obj.getStringOrNull("background_color"),
            isPinned = obj.getBooleanOrFalse("is_pinned"),
            orderIndex = obj.getIntOrDefault("order_index", 0),
            isArchived = obj.getBooleanOrFalse("is_archived"),
            checklistJson = obj.getStringOrNull("checklist_json")?.takeIf { it.isNotBlank() } ?: "[]",
            syncId = syncId,
            updatedAt = updatedAt,
            deletedAt = deletedAt,
            baseRevision = revision,
            isDirty = false
        )
    }

    fun tagToJson(tag: Tag): String {
        val obj = JsonObject().apply {
            addProperty("sync_id", tag.syncId)
            addProperty("name", tag.name)
            addProperty("color", tag.color)
            addProperty("type", tag.type)
        }
        return nullSerializingGson.toJson(obj)
    }

    fun tagFromJson(
        syncId: String,
        json: String,
        revision: Long,
        updatedAt: Long,
        deletedAt: Long?,
        existing: Tag? = null
    ): Tag {
        val obj = JsonParser.parseString(json).asJsonObject
        return Tag(
            id = existing?.id ?: 0,
            name = obj.getStringOrNull("name") ?: "",
            color = obj.getStringOrNull("color") ?: "#757575",
            type = obj.getStringOrNull("type") ?: "S",
            syncId = syncId,
            updatedAt = updatedAt,
            deletedAt = deletedAt,
            baseRevision = revision,
            isDirty = false
        )
    }

    fun diaryToJson(entry: DiaryEntry): String {
        val dateIso = entry.dateIso.ifBlank { DateHelper.toLocalDate(entry.dateMillis).toString() }
        val obj = JsonObject().apply {
            addProperty("sync_id", entry.syncId)
            addProperty("date_iso", dateIso)
            addProperty("content", entry.content)
            if (entry.mood != null) addProperty("mood", entry.mood) else add("mood", null)
        }
        return nullSerializingGson.toJson(obj)
    }

    fun diaryFromJson(
        syncId: String,
        json: String,
        revision: Long,
        updatedAt: Long,
        deletedAt: Long?
    ): DiaryEntry {
        val obj = JsonParser.parseString(json).asJsonObject
        val dateIso = obj.getStringOrNull("date_iso")?.takeIf { it.isNotBlank() } ?: "1970-01-01"
        val dateMillis = runCatching {
            DateHelper.startOfDayMillis(LocalDate.parse(dateIso))
        }.getOrElse { 0L }
        return DiaryEntry(
            dateMillis = dateMillis,
            content = obj.getStringOrNull("content") ?: "",
            updatedAt = updatedAt,
            mood = obj.getStringOrNull("mood"),
            syncId = syncId,
            deletedAt = deletedAt,
            baseRevision = revision,
            isDirty = false,
            dateIso = dateIso
        )
    }

    fun buildConflictWrapperJson(
        entityJson: String,
        revision: Long,
        updatedAt: Long,
        deletedAt: Long?
    ): String {
        val wrapper = JsonObject().apply {
            add("entity", JsonParser.parseString(entityJson))
            addProperty("revision", revision)
            addProperty("updated_at", updatedAt)
            if (deletedAt != null) addProperty("deleted_at", deletedAt) else add("deleted_at", null)
        }
        return nullSerializingGson.toJson(wrapper)
    }

    fun extractLabelFromEntityJson(entityJson: String, fallback: String): String {
        return runCatching {
            val obj = JsonParser.parseString(entityJson).asJsonObject
            obj.getStringOrNull("name") ?: obj.getStringOrNull("date_iso") ?: fallback
        }.getOrDefault(fallback)
    }

    fun mergeStreakJsonDates(localJson: String, remoteEntityJson: String): String {
        val localObj = JsonParser.parseString(localJson).asJsonObject
        val remoteObj = JsonParser.parseString(remoteEntityJson).asJsonObject

        val localDates: List<Long> = runCatching {
            gson.fromJson<List<Long>>(
                localObj.getStringOrNull("completed_dates_json") ?: "[]",
                object : TypeToken<List<Long>>() {}.type
            )
        }.getOrNull() ?: emptyList()

        val remoteDates: List<Long> = runCatching {
            gson.fromJson<List<Long>>(
                remoteObj.getStringOrNull("completed_dates_json") ?: "[]",
                object : TypeToken<List<Long>>() {}.type
            )
        }.getOrNull() ?: emptyList()

        // Deduplicate by calendar day (keeping earliest/first timestamp per day)
        val byDay = linkedMapOf<String, Long>()
        val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        for (ts in (remoteDates + localDates)) {
            val dayKey = dayFmt.format(Date(ts))
            if (!byDay.containsKey(dayKey)) {
                byDay[dayKey] = ts
            }
        }
        val merged = byDay.values.sorted()
        val out = remoteObj.deepCopy()
        val streakType = out.getStringOrNull("type") ?: localObj.getStringOrNull("type") ?: "D"
        val recomputedHistory = Streak(
            name = out.getStringOrNull("name") ?: "",
            type = streakType,
            completedDates = merged
        ).computeHistoryFromCompletedDates()
        out.addProperty("completed_dates_json", gson.toJson(merged))
        out.addProperty("history_json", gson.toJson(recomputedHistory))
        return nullSerializingGson.toJson(out)
    }

    fun formatReadableEntityDiff(
        localJson: String?,
        remoteWrapperJson: String?,
        showRemote: Boolean
    ): String {
        return runCatching {
            val localObj = localJson?.takeIf { it.isNotBlank() }?.let { JsonParser.parseString(it).asJsonObject }
            val remoteWrapper = remoteWrapperJson?.takeIf { it.isNotBlank() }?.let { JsonParser.parseString(it).asJsonObject }
            val remoteObj = remoteWrapper?.get("entity")?.takeIf { it.isJsonObject }?.asJsonObject
            val remoteDeleted = remoteWrapper?.get("deleted_at")?.let { !it.isJsonNull } ?: false

            if (showRemote && remoteDeleted) {
                return@runCatching "🗑️ Registo eliminado no servidor"
            }
            val target = (if (showRemote) remoteObj else localObj) ?: return@runCatching "—"
            val other = if (showRemote) localObj else remoteObj

            val lines = mutableListOf<String>()
            val dtFmt = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
            val dFmt = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault())

            for (key in target.keySet()) {
                if (key == "sync_id" || key == "history_json") continue
                val valA = target.get(key)
                val valB = other?.get(key)
                if (other != null && valA == valB) continue

                val label = when (key) {
                    "name" -> "Nome"
                    "content" -> "Conteúdo"
                    "mood" -> "Estado de espírito"
                    "is_completed" -> "Concluída"
                    "completion_note" -> "Nota de conclusão"
                    "priority" -> "Prioridade"
                    "tag" -> "Tag"
                    "notes" -> "Notas"
                    "due_date" -> "Prazo"
                    "end_date" -> "Fim"
                    "reminder_minutes_before" -> "Aviso (min)"
                    "is_all_day" -> "Dia inteiro"
                    "order_index" -> "Ordem"
                    "background_color" -> "Cor"
                    "is_pinned" -> "Afixada"
                    "is_archived" -> "Arquivada"
                    "completed_dates_json" -> "Dias concluídos"
                    "notify_days_json" -> "Dias de lembrete"
                    "subtasks" -> "Subtarefas"
                    "checklist_json" -> "Checklist"
                    else -> key
                }

                val formattedVal = when {
                    valA == null || valA.isJsonNull -> "—"
                    key == "content" -> valA.asString
                        .replace(Regex("<[^>]*>"), " ")
                        .replace(Regex("\\s+"), " ")
                        .trim()
                        .ifBlank { "(vazio)" }
                    key == "due_date" || key == "end_date" || key == "completion_date" ->
                        dtFmt.format(Date(valA.asLong))
                    key == "is_completed" || key == "is_pinned" || key == "is_archived" || key == "is_all_day" ->
                        if (valA.asBoolean) "Sim" else "Não"
                    key == "completed_dates_json" -> {
                        val list: List<Long> = runCatching {
                            gson.fromJson<List<Long>>(valA.asString, object : TypeToken<List<Long>>() {}.type)
                        }.getOrNull() ?: emptyList()
                        "${list.size} dia(s): " + list.takeLast(5).joinToString(", ") { dFmt.format(Date(it)) }
                    }
                    key == "checklist_json" -> {
                        val items = parseListChecklist(valA.asString)
                        if (items.isEmpty()) "(vazia)"
                        else items.joinToString(", ") { (if (it.isChecked) "☑" else "☐") + " " + it.text }
                    }
                    key == "subtasks" && valA.isJsonArray -> {
                        val arr = valA.asJsonArray
                        arr.joinToString(", ") { el ->
                            val o = el.asJsonObject
                            val mark = if (o.getBooleanOrFalse("is_completed")) "✓" else "○"
                            "$mark ${o.getStringOrNull("name") ?: ""}"
                        }.ifBlank { "(sem subtarefas)" }
                    }
                    else -> valA.toString().trim('"')
                }
                lines.add("• $label: $formattedVal")
            }

            if (lines.isEmpty()) "Sem diferenças visíveis nos campos principais." else lines.joinToString("\n")
        }.getOrDefault(if (showRemote) (remoteWrapperJson ?: "—") else (localJson ?: "—"))
    }

    fun areEntitiesSemanticallyEqual(
        entityType: String,
        localJson: String?,
        localDeletedAt: Long?,
        remoteJson: String,
        remoteDeletedAt: Long?
    ): Boolean {
        val localDeleted = localDeletedAt != null
        val remoteDeleted = remoteDeletedAt != null
        if (localDeleted && remoteDeleted) return true
        if (localDeleted != remoteDeleted) return false
        if (localJson.isNullOrBlank()) return false

        val localObj = runCatching { JsonParser.parseString(localJson).asJsonObject }.getOrNull() ?: return false
        val remoteObj = runCatching { JsonParser.parseString(remoteJson).asJsonObject }.getOrNull() ?: return false

        return when (entityType) {
            "streak" -> {
                (localObj.getStringOrNull("name") ?: "") == (remoteObj.getStringOrNull("name") ?: "") &&
                    (localObj.getStringOrNull("type") ?: "D") == (remoteObj.getStringOrNull("type") ?: "D") &&
                    localObj.getBooleanOrFalse("is_archived") == remoteObj.getBooleanOrFalse("is_archived") &&
                    localObj.getIntOrDefault("order_index", 0) == remoteObj.getIntOrDefault("order_index", 0) &&
                    localObj.getIntOrNull("remind_hour") == remoteObj.getIntOrNull("remind_hour") &&
                    localObj.getIntOrNull("remind_minute") == remoteObj.getIntOrNull("remind_minute") &&
                    localObj.getNormalizedStringOrNull("tag") == remoteObj.getNormalizedStringOrNull("tag") &&
                    normalizedStreakDays(localObj) == normalizedStreakDays(remoteObj) &&
                    normalizedIntSet(localObj, "notify_days_json") == normalizedIntSet(remoteObj, "notify_days_json")
            }
            "task" -> {
                (localObj.getStringOrNull("name") ?: "") == (remoteObj.getStringOrNull("name") ?: "") &&
                    localObj.getBooleanOrFalse("is_completed") == remoteObj.getBooleanOrFalse("is_completed") &&
                    localObj.getLongOrNull("completion_date") == remoteObj.getLongOrNull("completion_date") &&
                    localObj.getIntOrDefault("priority", 3).coerceIn(1, 5) ==
                    remoteObj.getIntOrDefault("priority", 3).coerceIn(1, 5) &&
                    localObj.getNormalizedStringOrNull("tag") == remoteObj.getNormalizedStringOrNull("tag") &&
                    localObj.getIntOrDefault("order_index", 0) == remoteObj.getIntOrDefault("order_index", 0) &&
                    localObj.getNormalizedStringOrNull("notes") == remoteObj.getNormalizedStringOrNull("notes") &&
                    localObj.getLongOrNull("due_date") == remoteObj.getLongOrNull("due_date") &&
                    localObj.getLongOrNull("end_date") == remoteObj.getLongOrNull("end_date") &&
                    localObj.getBooleanOrFalse("is_all_day") == remoteObj.getBooleanOrFalse("is_all_day") &&
                    (localObj.getBooleanOrFalse("is_all_day") ||
                        localObj.getIntOrNull("reminder_minutes_before") ==
                        remoteObj.getIntOrNull("reminder_minutes_before")) &&
                    localObj.getNormalizedStringOrNull("recurrence_id") ==
                    remoteObj.getNormalizedStringOrNull("recurrence_id") &&
                    localObj.getBooleanOrFalse("is_archived") == remoteObj.getBooleanOrFalse("is_archived") &&
                    localObj.getNormalizedStringOrNull("completion_note") ==
                    remoteObj.getNormalizedStringOrNull("completion_note") &&
                    normalizedSubtasks(localObj) == normalizedSubtasks(remoteObj)
            }
            "list" -> {
                (localObj.getStringOrNull("name") ?: "Sem título") ==
                    (remoteObj.getStringOrNull("name") ?: "Sem título") &&
                    (localObj.getStringOrNull("content") ?: "") == (remoteObj.getStringOrNull("content") ?: "") &&
                    localObj.getNormalizedStringOrNull("tag") == remoteObj.getNormalizedStringOrNull("tag") &&
                    localObj.getNormalizedStringOrNull("background_color")?.lowercase(Locale.ROOT) ==
                    remoteObj.getNormalizedStringOrNull("background_color")?.lowercase(Locale.ROOT) &&
                    localObj.getBooleanOrFalse("is_pinned") == remoteObj.getBooleanOrFalse("is_pinned") &&
                    localObj.getIntOrDefault("order_index", 0) == remoteObj.getIntOrDefault("order_index", 0) &&
                    localObj.getBooleanOrFalse("is_archived") == remoteObj.getBooleanOrFalse("is_archived") &&
                    normalizedChecklist(localObj) == normalizedChecklist(remoteObj)
            }
            "tag" -> {
                (localObj.getStringOrNull("name") ?: "") == (remoteObj.getStringOrNull("name") ?: "") &&
                    (localObj.getStringOrNull("color") ?: "#757575").lowercase(Locale.ROOT) ==
                    (remoteObj.getStringOrNull("color") ?: "#757575").lowercase(Locale.ROOT) &&
                    (localObj.getStringOrNull("type") ?: "S") == (remoteObj.getStringOrNull("type") ?: "S")
            }
            "diary" -> {
                (localObj.getStringOrNull("date_iso") ?: "") == (remoteObj.getStringOrNull("date_iso") ?: "") &&
                    (localObj.getStringOrNull("content") ?: "") == (remoteObj.getStringOrNull("content") ?: "") &&
                    localObj.getNormalizedStringOrNull("mood") == remoteObj.getNormalizedStringOrNull("mood")
            }
            else -> localObj == remoteObj
        }
    }

    private fun JsonObject.getNormalizedStringOrNull(key: String): String? {
        return getStringOrNull(key)?.takeIf { it.isNotEmpty() }
    }

    private fun normalizedIntSet(obj: JsonObject, key: String): List<Long> {
        val raw = obj.getStringOrNull(key) ?: return emptyList()
        val parsed = runCatching {
            gson.fromJson<List<Long>>(raw, object : TypeToken<List<Long>>() {}.type)
        }.getOrNull() ?: return emptyList()
        return parsed.distinct().sorted()
    }

    private fun normalizedStreakDays(obj: JsonObject): List<String> {
        val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        return normalizedIntSet(obj, "completed_dates_json")
            .map { ts -> runCatching { dayFmt.format(Date(ts)) }.getOrDefault(ts.toString()) }
            .distinct()
            .sorted()
    }

    private fun normalizedSubtasks(obj: JsonObject): List<Triple<Int, String, Boolean>> {
        val arr = obj.get("subtasks")?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
        return arr.mapIndexedNotNull { idx, el ->
            if (!el.isJsonObject) return@mapIndexedNotNull null
            val sObj = el.asJsonObject
            val sName = sObj.getStringOrNull("name")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapIndexedNotNull null
            val done = sObj.getBooleanOrFalse("is_completed")
            val order = sObj.getIntOrDefault("order_index", idx)
            Triple(order, sName, done)
        }.sortedWith(compareBy<Triple<Int, String, Boolean>>({ it.first }, { it.second }, { it.third }))
    }

    fun parseListChecklist(json: String?): List<ListChecklistItem> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JsonParser.parseString(json).asJsonArray
            arr.mapIndexedNotNull { idx, el ->
                if (!el.isJsonObject) return@mapIndexedNotNull null
                val obj = el.asJsonObject
                val text = obj.getStringOrNull("text")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapIndexedNotNull null
                ListChecklistItem(
                    syncId = obj.getStringOrNull("sync_id")?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
                    text = text,
                    isChecked = obj.getBooleanOrFalse("is_checked"),
                    orderIndex = obj.getIntOrDefault("order_index", idx)
                )
            }.sortedBy { it.orderIndex }
        }.getOrDefault(emptyList())
    }

    fun serializeListChecklist(items: List<ListChecklistItem>): String {
        val arr = JsonArray()
        items.filter { it.text.isNotBlank() }.forEachIndexed { idx, item ->
            arr.add(JsonObject().apply {
                addProperty("sync_id", item.syncId.ifBlank { UUID.randomUUID().toString() })
                addProperty("text", item.text.trim())
                addProperty("is_checked", item.isChecked)
                addProperty("order_index", idx)
            })
        }
        return nullSerializingGson.toJson(arr)
    }

    private fun normalizedChecklist(obj: JsonObject): List<Triple<Int, String, Boolean>> {
        val raw = obj.getStringOrNull("checklist_json") ?: return emptyList()
        return parseListChecklist(raw)
            .mapIndexed { idx, item -> Triple(idx, item.text, item.isChecked) }
            .sortedWith(compareBy<Triple<Int, String, Boolean>>({ it.first }, { it.second }, { it.third }))
    }

    private fun JsonObject.getStringOrNull(key: String): String? {
        val el = get(key) ?: return null
        return if (el.isJsonNull) null else el.asString
    }

    private fun JsonObject.getBooleanOrFalse(key: String): Boolean {
        val el = get(key) ?: return false
        return if (el.isJsonNull) false else el.asBoolean
    }

    private fun JsonObject.getIntOrNull(key: String): Int? {
        val el = get(key) ?: return null
        return if (el.isJsonNull) null else el.asInt
    }

    private fun JsonObject.getIntOrDefault(key: String, default: Int): Int {
        val el = get(key) ?: return default
        return if (el.isJsonNull) default else el.asInt
    }

    private fun JsonObject.getLongOrNull(key: String): Long? {
        val el = get(key) ?: return null
        return if (el.isJsonNull) null else el.asLong
    }
}
