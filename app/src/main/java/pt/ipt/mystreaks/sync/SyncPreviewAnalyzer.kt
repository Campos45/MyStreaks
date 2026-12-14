package pt.ipt.mystreaks.sync

import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken

data class SyncPreviewItem(
    val entityType: String,
    val syncId: String,
    val label: String,
    val action: String, // "pull_new" | "pull_update" | "pull_delete" | "conflict" | "older_remote" | "push_local"
    val updatedAt: Long,
    val localUpdatedAt: Long?,
    val deletedAt: Long?,
    val isOlderThanLocal: Boolean,
    val summary: String
)

data class SyncPreview(
    val serverLatestRevision: Long,
    val localRevision: Long,
    val lastSyncAt: Long?,
    val lastSyncDevice: String?,
    val serverActiveRecords: Long,
    val serverDeletedRecords: Long,
    val localActiveRecords: Int,
    val pushCount: Int,
    val pullNewCount: Int,
    val pullUpdateCount: Int,
    val pullDeleteCount: Int,
    val conflictCount: Int,
    val remoteOlderCount: Int,
    val riskWarnings: List<String>,
    val items: List<SyncPreviewItem>
) {
    fun hasPendingChanges(): Boolean =
        pushCount + pullNewCount + pullUpdateCount + pullDeleteCount + conflictCount + remoteOlderCount > 0

    fun requiresExplicitRiskConfirmation(): Boolean =
        remoteOlderCount > 0 || pullDeleteCount >= 3
}

data class RemotePreviewCandidate(
    val entityType: String,
    val syncId: String,
    val entityJson: String,
    val revision: Long,
    val updatedAt: Long,
    val deletedAt: Long?,
    val localUpdatedAt: Long?,
    val localDeletedAt: Long?,
    val localIsDirty: Boolean
)

data class LocalCheckpointInfo(
    val id: String,
    val createdAt: Long,
    val reason: String,
    val sizeBytes: Long
)

data class ImportStats(
    val tags: Int,
    val streaks: Int,
    val tasks: Int,
    val lists: Int,
    val diaryEntries: Int
)

class SyncSafetyBrakeException(
    val preview: SyncPreview
) : IllegalStateException(
    "Sincronização automática pausada: ${preview.remoteOlderCount} registo(s) mais antigo(s), " +
        "${preview.pullDeleteCount} eliminação(ões). Rever na pré-visualização."
)

object SyncPreviewAnalyzer {
    private val gson = Gson()
    private val longListType = object : TypeToken<List<Long>>() {}.type

    fun extractLabelAndSummary(
        entityType: String,
        entityJson: String,
        syncId: String,
        deletedAt: Long?
    ): Pair<String, String> {
        return runCatching {
            val obj = JsonParser.parseString(entityJson).asJsonObject
            val rawName = obj.get("name")?.takeIf { !it.isJsonNull }?.asString
                ?: obj.get("date_iso")?.takeIf { !it.isJsonNull }?.asString
                ?: ""
            val label = rawName.trim().ifBlank { SyncPayloadMapper.extractLabelFromEntityJson(entityJson, syncId) }

            if (deletedAt != null) {
                return@runCatching label to "Marcado para eliminação"
            }
            val summary = when (entityType) {
                "streak" -> {
                    val stype = obj.get("type")?.takeIf { !it.isJsonNull }?.asString ?: "D"
                    val datesRaw = obj.get("completed_dates_json")?.takeIf { !it.isJsonNull }?.asString ?: "[]"
                    val datesCount = runCatching {
                        gson.fromJson<List<Long>>(datesRaw, longListType)?.size ?: 0
                    }.getOrDefault(0)
                    "Hábito ($stype) • $datesCount registos"
                }
                "task" -> {
                    val done = obj.get("is_completed")?.takeIf { !it.isJsonNull }?.asBoolean ?: false
                    val prio = obj.get("priority")?.takeIf { !it.isJsonNull }?.asInt ?: 3
                    if (done) "Tarefa concluída • P$prio" else "Tarefa pendente • P$prio"
                }
                "list" -> {
                    val len = obj.get("content")?.takeIf { !it.isJsonNull }?.asString?.length ?: 0
                    "Nota • $len caracteres"
                }
                "tag" -> {
                    val color = obj.get("color")?.takeIf { !it.isJsonNull }?.asString ?: "#757575"
                    "Etiqueta ($color)"
                }
                "diary" -> {
                    val len = obj.get("content")?.takeIf { !it.isJsonNull }?.asString?.length ?: 0
                    "Diário • $len caracteres"
                }
                else -> entityType
            }
            label to summary
        }.getOrElse {
            entityType to (if (deletedAt != null) "Marcado para eliminação" else "")
        }
    }

    fun analyze(
        summary: SyncSummaryResponse,
        localRevision: Long,
        localActiveRecords: Int,
        dirtyItems: List<SyncPreviewItem>,
        remoteCandidates: List<RemotePreviewCandidate>
    ): SyncPreview {
        var pullNewCount = 0
        var pullUpdateCount = 0
        var pullDeleteCount = 0
        var conflictCount = 0
        var remoteOlderCount = 0

        val items = mutableListOf<SyncPreviewItem>()
        items.addAll(dirtyItems)

        for (item in remoteCandidates) {
            val (label, desc) = extractLabelAndSummary(
                entityType = item.entityType,
                entityJson = item.entityJson,
                syncId = item.syncId,
                deletedAt = item.deletedAt
            )

            val hasLocal = item.localUpdatedAt != null
            if (!hasLocal) {
                if (item.deletedAt != null) continue
                pullNewCount++
                items.add(
                    SyncPreviewItem(
                        entityType = item.entityType,
                        syncId = item.syncId,
                        label = label,
                        action = "pull_new",
                        updatedAt = item.updatedAt,
                        localUpdatedAt = null,
                        deletedAt = null,
                        isOlderThanLocal = false,
                        summary = desc
                    )
                )
            } else {
                val localUa = item.localUpdatedAt!!
                val isOlder = item.localDeletedAt == null &&
                    !item.localIsDirty &&
                    item.updatedAt + 60_000L < localUa
                if (isOlder) remoteOlderCount++

                val action = when {
                    item.localIsDirty -> {
                        conflictCount++
                        "conflict"
                    }
                    item.deletedAt != null && item.localDeletedAt == null -> {
                        pullDeleteCount++
                        "pull_delete"
                    }
                    isOlder -> {
                        pullUpdateCount++
                        "older_remote"
                    }
                    else -> {
                        pullUpdateCount++
                        "pull_update"
                    }
                }
                items.add(
                    SyncPreviewItem(
                        entityType = item.entityType,
                        syncId = item.syncId,
                        label = label,
                        action = action,
                        updatedAt = item.updatedAt,
                        localUpdatedAt = localUa,
                        deletedAt = item.deletedAt,
                        isOlderThanLocal = isOlder,
                        summary = desc
                    )
                )
            }
        }

        val warnings = mutableListOf<String>()
        if (remoteOlderCount > 0) {
            warnings.add(
                "Atenção: $remoteOlderCount registo(s) do servidor têm data mais antiga do que os teus dados locais (possível versão anterior)."
            )
        }
        if (pullDeleteCount >= 3 || (pullDeleteCount > 0 && localActiveRecords > 0 && pullDeleteCount * 2 >= localActiveRecords)) {
            warnings.add(
                "Atenção: Esta sincronização vai eliminar $pullDeleteCount registo(s) neste dispositivo."
            )
        }
        if (conflictCount > 0) {
            warnings.add(
                "$conflictCount item(ns) têm alterações simultâneas cá e noutro dispositivo — será criado conflito manual."
            )
        }
        if (summary.activeRecords == 0L && localActiveRecords > 0 && localRevision > 0L) {
            warnings.add(
                "O servidor não tem registos ativos enquanto este telemóvel tem $localActiveRecords."
            )
        }

        val sorted = items.sortedByDescending { it.updatedAt }.take(150)

        return SyncPreview(
            serverLatestRevision = summary.latestRevision,
            localRevision = localRevision,
            lastSyncAt = summary.lastSyncAt,
            lastSyncDevice = summary.lastSyncDevice,
            serverActiveRecords = summary.activeRecords,
            serverDeletedRecords = summary.deletedRecords,
            localActiveRecords = localActiveRecords,
            pushCount = dirtyItems.size,
            pullNewCount = pullNewCount,
            pullUpdateCount = pullUpdateCount,
            pullDeleteCount = pullDeleteCount,
            conflictCount = conflictCount,
            remoteOlderCount = remoteOlderCount,
            riskWarnings = warnings,
            items = sorted
        )
    }
}
