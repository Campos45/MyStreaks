package pt.ipt.mystreaks.sync

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import androidx.room.withTransaction
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.google.gson.JsonParser
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import pt.ipt.mystreaks.data.AppDatabase
import pt.ipt.mystreaks.data.model.SyncConflict
import pt.ipt.mystreaks.widget.DiaryWidgetProvider
import retrofit2.Response
import java.util.concurrent.TimeUnit

data class SyncResult(
    val pushed: Int,
    val pulled: Int,
    val conflictsCreated: Int,
    val latestRevision: Long
)

data class AuthClientIds(
    val webClientId: String,
    val desktopClientId: String,
    val androidClientId: String = "",
    val hasClientSecret: Boolean = false
)

sealed class KeyBundleCheckResult {
    data class ExistingVault(val config: VaultConfig) : KeyBundleCheckResult()
    object NoVaultOnServer : KeyBundleCheckResult()
}

class ServerTlsException(
    val url: String,
    cause: javax.net.ssl.SSLException
) : IllegalStateException(
    "Erro HTTPS/TLS ao ligar a $url (${cause.message ?: cause.javaClass.simpleName}). " +
        "Se o teu servidor CasaOS corre na porta :8443 sem 'tailscale serve', usa http:// em vez de https://.",
    cause
)

class SyncManager(private val context: Context) {

    private val appContext = context.applicationContext
    private val db = AppDatabase.getDatabase(appContext)
    val store = SyncVaultStore(appContext)

    fun normalizeServerUrl(raw: String): String = Companion.normalizeServerUrl(raw)

    suspend fun resolveAuthClientIds(serverUrl: String, overrideClientId: String? = null): AuthClientIds {
        val manual = overrideClientId?.trim().orEmpty()
        if (manual.isNotBlank()) {
            store.saveGoogleClientId(manual)
            return AuthClientIds(webClientId = manual, desktopClientId = manual)
        }
        val baseUrl = normalizeServerUrl(serverUrl)
        require(baseUrl.startsWith("http://") || baseUrl.startsWith("https://")) {
            "URL do servidor inválido."
        }
        val api = SyncApiService.create(baseUrl)
        val resp = try {
            api.getAuthConfig()
        } catch (e: javax.net.ssl.SSLException) {
            throw ServerTlsException(baseUrl, e)
        }
        if (resp.code() == 404) {
            throw IllegalStateException(
                "O servidor CasaOS em $baseUrl ainda está na versão antiga (falta /auth/config e /auth/google-code). " +
                    "No CasaOS, dentro da pasta 'server', corre: git pull && docker compose up -d --build"
            )
        }
        if (resp.isSuccessful && resp.body() != null) {
            val body = resp.body()!!
            val webId = body.googleClientId.trim()
            val desktopId = body.desktopClientId.trim().ifBlank { webId }
            val androidId = body.androidClientId.trim()
            if (webId.isNotBlank() || desktopId.isNotBlank()) {
                if (webId.isNotBlank()) store.saveGoogleClientId(webId)
                return AuthClientIds(
                    webClientId = webId.ifBlank { desktopId },
                    desktopClientId = desktopId.ifBlank { webId },
                    androidClientId = androidId,
                    hasClientSecret = body.hasClientSecret
                )
            }
        }
        val cached = store.getGoogleClientId()
        if (cached.isNotBlank()) return AuthClientIds(cached, cached)
        throw IllegalStateException("GOOGLE_CLIENT_ID não configurado no servidor CasaOS.")
    }

    suspend fun resolveGoogleClientId(serverUrl: String, overrideClientId: String? = null): String {
        return resolveAuthClientIds(serverUrl, overrideClientId).webClientId
    }

    suspend fun authenticateWithGoogle(
        serverUrl: String,
        idToken: String,
        deviceName: String
    ): KeyBundleCheckResult {
        val baseUrl = normalizeServerUrl(serverUrl)
        require(baseUrl.startsWith("http://") || baseUrl.startsWith("https://")) {
            "URL do servidor deve começar por http:// ou https://"
        }
        store.saveServerUrl(baseUrl)

        val api = SyncApiService.create(baseUrl)
        val authResp = api.authGoogle(GoogleAuthRequest(idToken.trim(), deviceName))
        if (!authResp.isSuccessful || authResp.body() == null) {
            val err = authResp.errorBody()?.string().orEmpty()
            throw IllegalStateException("Falha na autenticação: ${err.ifBlank { authResp.message() }}")
        }

        val auth = authResp.body()!!
        store.saveAuthSession(auth.accessToken, auth.refreshToken, auth.email)

        val bundleResp = api.getKeyBundle("Bearer ${auth.accessToken}")
        return when {
            bundleResp.isSuccessful && bundleResp.body() != null -> {
                val cfg = bundleResp.body()!!
                store.saveVaultConfig(cfg)
                KeyBundleCheckResult.ExistingVault(cfg)
            }
            bundleResp.code() == 404 -> KeyBundleCheckResult.NoVaultOnServer
            else -> throw IllegalStateException(
                "Erro ao verificar cofre no servidor (${bundleResp.code()})"
            )
        }
    }

    suspend fun fetchServerKeyBundle(): KeyBundleCheckResult {
        val (baseUrl, api) = requireApi()
        val resp = executeWithRefresh(baseUrl, api) { bearer -> api.getKeyBundle(bearer) }
        return when {
            resp.isSuccessful && resp.body() != null -> {
                val cfg = resp.body()!!
                store.saveVaultConfig(cfg)
                KeyBundleCheckResult.ExistingVault(cfg)
            }
            resp.code() == 404 -> KeyBundleCheckResult.NoVaultOnServer
            else -> throw IllegalStateException("Erro ao obter key-bundle (${resp.code()})")
        }
    }

    suspend fun setupNewVault(masterPassword: String): String {
        val (baseUrl, api) = requireApi()
        val created = CryptoManager.createVault(masterPassword)
        val resp = executeWithRefresh(baseUrl, api) { bearer ->
            api.putKeyBundle(bearer, created.vaultConfig, overwrite = false)
        }
        if (resp.code() == 409) {
            throw IllegalStateException("Já existe um cofre encriptado nesta conta. Usa 'Desbloquear cofre existente'.")
        }
        if (!resp.isSuccessful) {
            throw IllegalStateException("Falha ao enviar key-bundle (${resp.code()})")
        }
        store.saveVaultConfig(created.vaultConfig)
        store.saveDek(created.dek)
        created.dek.fill(0)
        enqueuePeriodicSync(appContext)
        return created.recoveryKey
    }

    suspend fun unlockWithMasterPassword(masterPassword: String) {
        val cached = store.getVaultConfig()
        val config = if (cached != null) {
            val remote = runCatching {
                val res = fetchServerKeyBundle()
                if (res is KeyBundleCheckResult.ExistingVault) res.config else null
            }.getOrNull()
            remote ?: cached
        } else {
            when (val fetched = fetchServerKeyBundle()) {
                is KeyBundleCheckResult.ExistingVault -> fetched.config
                KeyBundleCheckResult.NoVaultOnServer ->
                    throw IllegalStateException("Nenhum cofre encontrado no servidor.")
            }
        }

        val dek = CryptoManager.unlockWithPassword(config, masterPassword)
        store.saveDek(dek)
        dek.fill(0)
        enqueuePeriodicSync(appContext)
    }

    suspend fun unlockWithRecoveryKey(recoveryKey: String, newPassword: String? = null) {
        val cached = store.getVaultConfig()
        val config = if (cached != null) {
            val remote = runCatching {
                val res = fetchServerKeyBundle()
                if (res is KeyBundleCheckResult.ExistingVault) res.config else null
            }.getOrNull()
            remote ?: cached
        } else {
            when (val fetched = fetchServerKeyBundle()) {
                is KeyBundleCheckResult.ExistingVault -> fetched.config
                KeyBundleCheckResult.NoVaultOnServer ->
                    throw IllegalStateException("Nenhum cofre encontrado no servidor.")
            }
        }

        val (dek, updatedConfig) = CryptoManager.unlockWithRecoveryKey(config, recoveryKey, newPassword)
        if (newPassword != null) {
            val (baseUrl, api) = requireApi()
            val resp = executeWithRefresh(baseUrl, api) { bearer ->
                api.putKeyBundle(bearer, updatedConfig)
            }
            if (!resp.isSuccessful) {
                dek.fill(0)
                throw IllegalStateException("Falha ao atualizar key-bundle (${resp.code()})")
            }
            store.saveVaultConfig(updatedConfig)
        }
        store.saveDek(dek)
        dek.fill(0)
        enqueuePeriodicSync(appContext)
    }

    suspend fun changeMasterPassword(currentPassword: String, newPassword: String) {
        val (baseUrl, api) = requireApi()
        val config = when (val fetched = runCatching { fetchServerKeyBundle() }.getOrNull()) {
            is KeyBundleCheckResult.ExistingVault -> fetched.config
            else -> store.getVaultConfig()
                ?: throw IllegalStateException("Cofre não configurado.")
        }
        val (dek, updatedConfig) = CryptoManager.changePassword(config, currentPassword, newPassword)
        try {
            val resp = executeWithRefresh(baseUrl, api) { bearer ->
                api.putKeyBundle(bearer, updatedConfig)
            }
            if (!resp.isSuccessful) {
                throw IllegalStateException("Falha ao atualizar key-bundle (${resp.code()})")
            }
            store.saveVaultConfig(updatedConfig)
            store.saveDek(dek)
        } finally {
            dek.fill(0)
        }
    }

    suspend fun authenticateWithGoogleCode(
        serverUrl: String,
        code: String,
        codeVerifier: String,
        redirectUri: String,
        deviceName: String,
        clientId: String? = null
    ): KeyBundleCheckResult {
        val baseUrl = normalizeServerUrl(serverUrl)
        require(baseUrl.startsWith("http://") || baseUrl.startsWith("https://")) {
            "URL do servidor deve começar por http:// ou https://"
        }
        store.saveServerUrl(baseUrl)

        val api = SyncApiService.create(baseUrl)
        val authResp = api.authGoogleCode(
            GoogleCodeAuthRequest(
                code = code.trim(),
                codeVerifier = codeVerifier.trim(),
                redirectUri = redirectUri.trim(),
                deviceName = deviceName,
                clientId = clientId?.trim()?.takeIf { it.isNotEmpty() }
            )
        )
        if (authResp.code() == 404) {
            throw IllegalStateException(
                "O servidor CasaOS ainda não tem o endpoint /auth/google-code. Atualiza o servidor com 'git pull && docker compose up -d --build'."
            )
        }
        if (!authResp.isSuccessful || authResp.body() == null) {
            val err = authResp.errorBody()?.string().orEmpty()
            throw IllegalStateException("Falha na autenticação: ${err.ifBlank { authResp.message() }}")
        }

        val auth = authResp.body()!!
        store.saveAuthSession(auth.accessToken, auth.refreshToken, auth.email)

        val bundleResp = api.getKeyBundle("Bearer ${auth.accessToken}")
        return when {
            bundleResp.isSuccessful && bundleResp.body() != null -> {
                val cfg = bundleResp.body()!!
                store.saveVaultConfig(cfg)
                KeyBundleCheckResult.ExistingVault(cfg)
            }
            bundleResp.code() == 404 -> KeyBundleCheckResult.NoVaultOnServer
            else -> throw IllegalStateException(
                "Erro ao verificar cofre no servidor (${bundleResp.code()})"
            )
        }
    }

    suspend fun syncNow(): SyncResult = syncMutex.withLock {
        val (baseUrl, api) = requireApi()
        val dek = store.loadDek() ?: throw IllegalStateException("Cofre E2EE bloqueado.")

        try {
            // 1. Collect all dirty local entities
            data class DirtyMeta(val updatedAt: Long, val localJson: String)

            val dirtyMap = mutableMapOf<Pair<String, String>, DirtyMeta>()
            val pushRecords = mutableListOf<PushRecordDto>()

            val dirtyStreaks = db.streakDao().getDirtyStreaks()
            for (s in dirtyStreaks) {
                val json = SyncPayloadMapper.streakToJson(s)
                dirtyMap["streak" to s.syncId] = DirtyMeta(s.updatedAt, json)
                pushRecords.add(
                    PushRecordDto(
                        entityType = "streak",
                        syncId = s.syncId,
                        baseRevision = s.baseRevision,
                        ciphertextB64 = CryptoManager.encryptE2eePayload(dek, json),
                        updatedAt = s.updatedAt,
                        deletedAt = s.deletedAt
                    )
                )
            }

            val dirtyTasks = db.taskDao().getDirtyTasks()
            for (t in dirtyTasks) {
                val json = SyncPayloadMapper.taskToJson(t)
                dirtyMap["task" to t.syncId] = DirtyMeta(t.updatedAt, json)
                pushRecords.add(
                    PushRecordDto(
                        entityType = "task",
                        syncId = t.syncId,
                        baseRevision = t.baseRevision,
                        ciphertextB64 = CryptoManager.encryptE2eePayload(dek, json),
                        updatedAt = t.updatedAt,
                        deletedAt = t.deletedAt
                    )
                )
            }

            val dirtyLists = db.myListDao().getDirtyLists()
            for (l in dirtyLists) {
                val json = SyncPayloadMapper.listToJson(l)
                dirtyMap["list" to l.syncId] = DirtyMeta(l.updatedAt, json)
                pushRecords.add(
                    PushRecordDto(
                        entityType = "list",
                        syncId = l.syncId,
                        baseRevision = l.baseRevision,
                        ciphertextB64 = CryptoManager.encryptE2eePayload(dek, json),
                        updatedAt = l.updatedAt,
                        deletedAt = l.deletedAt
                    )
                )
            }

            val dirtyTags = db.tagDao().getDirtyTags()
            for (tg in dirtyTags) {
                val json = SyncPayloadMapper.tagToJson(tg)
                dirtyMap["tag" to tg.syncId] = DirtyMeta(tg.updatedAt, json)
                pushRecords.add(
                    PushRecordDto(
                        entityType = "tag",
                        syncId = tg.syncId,
                        baseRevision = tg.baseRevision,
                        ciphertextB64 = CryptoManager.encryptE2eePayload(dek, json),
                        updatedAt = tg.updatedAt,
                        deletedAt = tg.deletedAt
                    )
                )
            }

            val dirtyDiaries = db.diaryDao().getDirtyEntries()
            for (d in dirtyDiaries) {
                val json = SyncPayloadMapper.diaryToJson(d)
                dirtyMap["diary" to d.syncId] = DirtyMeta(d.updatedAt, json)
                pushRecords.add(
                    PushRecordDto(
                        entityType = "diary",
                        syncId = d.syncId,
                        baseRevision = d.baseRevision,
                        ciphertextB64 = CryptoManager.encryptE2eePayload(dek, json),
                        updatedAt = d.updatedAt,
                        deletedAt = d.deletedAt
                    )
                )
            }

            // 2. Push to server in batches of 200
            var totalPushed = 0
            var conflictsCreated = 0

            for (batch in pushRecords.chunked(200)) {
                val pushResp = executeWithRefresh(baseUrl, api) { bearer ->
                    api.push(bearer, PushRequest(batch))
                }
                if (!pushResp.isSuccessful || pushResp.body() == null) {
                    val err = pushResp.errorBody()?.string().orEmpty()
                    throw IllegalStateException("Erro no servidor (/sync/push): ${err.ifBlank { pushResp.message() }}")
                }
                val pushBody = pushResp.body()!!
                totalPushed += pushBody.applied.size

                db.withTransaction {
                    for (applied in pushBody.applied) {
                        val expectedUpdatedAt = dirtyMap[applied.entityType to applied.syncId]?.updatedAt ?: continue
                        markEntitySynced(applied.entityType, applied.syncId, applied.newRevision, expectedUpdatedAt)
                    }

                    for (conflict in pushBody.conflicts) {
                        val remotePlain = CryptoManager.decryptE2eePayload(dek, conflict.remoteCiphertextB64)
                        val localJson = dirtyMap[conflict.entityType to conflict.syncId]?.localJson
                        val label = SyncPayloadMapper.extractLabelFromEntityJson(remotePlain, conflict.syncId)
                        val wrapperJson = SyncPayloadMapper.buildConflictWrapperJson(
                            entityJson = remotePlain,
                            revision = conflict.serverRevision,
                            updatedAt = conflict.remoteUpdatedAt,
                            deletedAt = conflict.remoteDeletedAt
                        )
                        val createdNew = upsertConflict(
                            entityType = conflict.entityType,
                            entitySyncId = conflict.syncId,
                            fieldName = "rev:${conflict.serverRevision}",
                            description = "Conflito offline em ${conflict.entityType} '$label'",
                            localValue = localJson,
                            remoteValue = wrapperJson
                        )
                        if (createdNew) conflictsCreated++
                    }
                }
            }

            // If there were 0 dirty records, still ensure push endpoint isn't needed and move directly to pull.
            // 3. Pull remote changes with pagination
            var sinceRev = store.getLastRevision()
            var latestServerRev = sinceRev
            var pulled = 0

            while (true) {
                val pullResp = executeWithRefresh(baseUrl, api) { bearer ->
                    api.pull(bearer, sinceRev, 200)
                }
                if (!pullResp.isSuccessful || pullResp.body() == null) {
                    val err = pullResp.errorBody()?.string().orEmpty()
                    throw IllegalStateException("Erro no servidor (/sync/pull): ${err.ifBlank { pullResp.message() }}")
                }
                val pullBody = pullResp.body()!!
                latestServerRev = pullBody.latestRevision

                db.withTransaction {
                    for (item in pullBody.records) {
                        val remotePlain = CryptoManager.decryptE2eePayload(dek, item.ciphertextB64)
                        val localDirtyPair = readLocalDirtyState(item.entityType, item.syncId)
                        if (localDirtyPair != null && localDirtyPair.first) {
                            val label = SyncPayloadMapper.extractLabelFromEntityJson(remotePlain, item.syncId)
                            val wrapperJson = SyncPayloadMapper.buildConflictWrapperJson(
                                entityJson = remotePlain,
                                revision = item.revision,
                                updatedAt = item.updatedAt,
                                deletedAt = item.deletedAt
                            )
                            val createdNew = upsertConflict(
                                entityType = item.entityType,
                                entitySyncId = item.syncId,
                                fieldName = "rev:${item.revision}",
                                description = "Alteração remota vs local em ${item.entityType} '$label'",
                                localValue = localDirtyPair.second,
                                remoteValue = wrapperJson
                            )
                            if (createdNew) conflictsCreated++
                        } else {
                            applyRemoteEntity(
                                entityType = item.entityType,
                                syncId = item.syncId,
                                entityJson = remotePlain,
                                revision = item.revision,
                                updatedAt = item.updatedAt,
                                deletedAt = item.deletedAt
                            )
                            pulled++
                        }
                    }
                }

                val cursor = if (pullBody.hasMore) pullBody.lastReturnedRevision else pullBody.latestRevision
                store.saveLastRevision(cursor)
                if (!pullBody.hasMore || pullBody.records.isEmpty() || cursor <= sinceRev) {
                    break
                }
                sinceRev = cursor
            }

            // Notify widgets to refresh after pull/push
            DiaryWidgetProvider.triggerUpdate(appContext)
            appContext.sendBroadcast(Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE).apply {
                setPackage(appContext.packageName)
            })

            return@withLock SyncResult(
                pushed = totalPushed,
                pulled = pulled,
                conflictsCreated = conflictsCreated,
                latestRevision = latestServerRev
            )
        } finally {
            dek.fill(0)
        }
    }

    private suspend fun upsertConflict(
        entityType: String,
        entitySyncId: String,
        fieldName: String,
        description: String,
        localValue: String?,
        remoteValue: String?
    ): Boolean {
        val dao = db.syncConflictDao()
        val existing = dao.getUnresolvedConflict(entityType, entitySyncId)
        val now = System.currentTimeMillis()
        return if (existing != null) {
            dao.updateConflict(
                id = existing.id,
                fieldName = fieldName,
                description = description,
                localValue = localValue,
                remoteValue = remoteValue,
                createdAt = now
            )
            false
        } else {
            dao.insert(
                SyncConflict(
                    entityType = entityType,
                    entitySyncId = entitySyncId,
                    fieldName = fieldName,
                    description = description,
                    localValue = localValue,
                    remoteValue = remoteValue,
                    resolved = false,
                    createdAt = now
                )
            )
            true
        }
    }

    suspend fun resolveConflicts(
        acceptedIds: List<Int>,
        rejectedIds: List<Int>,
        mergedStreakIds: List<Int> = emptyList()
    ) {
        db.withTransaction {
            val conflictDao = db.syncConflictDao()

            for (cid in acceptedIds) {
                val conflict = conflictDao.getById(cid) ?: continue
                val remoteJson = conflict.remoteValue
                if (!remoteJson.isNullOrBlank()) {
                    val wrapper = JsonParser.parseString(remoteJson).asJsonObject
                    val rev = wrapper.get("revision")?.asLong ?: 0L
                    val ua = wrapper.get("updated_at")?.asLong ?: System.currentTimeMillis()
                    val da = wrapper.get("deleted_at")?.let { if (it.isJsonNull) null else it.asLong }
                    val entityJson = wrapper.get("entity").toString()
                    applyRemoteEntity(
                        entityType = conflict.entityType,
                        syncId = conflict.entitySyncId,
                        entityJson = entityJson,
                        revision = rev,
                        updatedAt = ua,
                        deletedAt = da
                    )
                }
                conflictDao.markResolved(cid)
            }

            for (cid in mergedStreakIds) {
                val conflict = conflictDao.getById(cid) ?: continue
                val remoteJson = conflict.remoteValue
                val localJson = conflict.localValue
                if (conflict.entityType == "streak" && !remoteJson.isNullOrBlank() && !localJson.isNullOrBlank()) {
                    val wrapper = JsonParser.parseString(remoteJson).asJsonObject
                    val rev = wrapper.get("revision")?.asLong ?: 0L
                    val remoteEntityJson = wrapper.get("entity").toString()
                    val mergedEntityJson = SyncPayloadMapper.mergeStreakJsonDates(localJson, remoteEntityJson)
                    val now = System.currentTimeMillis()
                    val existing = db.streakDao().getStreakBySyncId(conflict.entitySyncId)
                    val mapped = SyncPayloadMapper.streakFromJson(
                        conflict.entitySyncId,
                        mergedEntityJson,
                        rev,
                        now,
                        null,
                        existing
                    ).copy(isDirty = true)
                    db.streakDao().upsert(mapped)
                }
                conflictDao.markResolved(cid)
            }

            for (cid in rejectedIds) {
                val conflict = conflictDao.getById(cid) ?: continue
                val remoteJson = conflict.remoteValue
                if (!remoteJson.isNullOrBlank()) {
                    val wrapper = JsonParser.parseString(remoteJson).asJsonObject
                    val serverRev = wrapper.get("revision")?.asLong ?: 0L
                    updateEntityBaseRevisionDirty(conflict.entityType, conflict.entitySyncId, serverRev)
                }
                conflictDao.markResolved(cid)
            }
        }
    }

    suspend fun getBackupStatus(): List<BackupSlotDto> {
        val (baseUrl, api) = requireApi()
        val resp = executeWithRefresh(baseUrl, api) { bearer -> api.backupStatus(bearer) }
        if (!resp.isSuccessful || resp.body() == null) {
            throw IllegalStateException("Erro ao obter estado dos backups (${resp.code()})")
        }
        return resp.body()!!.slots
    }

    suspend fun triggerServerBackup() {
        val (baseUrl, api) = requireApi()
        val resp = executeWithRefresh(baseUrl, api) { bearer -> api.backupRun(bearer) }
        if (!resp.isSuccessful) {
            throw IllegalStateException("Falha ao executar backup no servidor (${resp.code()})")
        }
    }

    suspend fun restoreFromServerBackupSlot(slot: Int): Int {
        val (baseUrl, api) = requireApi()
        val dek = store.loadDek() ?: throw IllegalStateException("Cofre E2EE bloqueado.")
        try {
            val resp = executeWithRefresh(baseUrl, api) { bearer -> api.downloadBackupSlot(bearer, slot) }
            if (!resp.isSuccessful || resp.body() == null) {
                throw IllegalStateException("Erro ao descarregar backup #$slot (${resp.code()})")
            }
            val records = resp.body()!!.snapshot.records
            var restored = 0
            db.withTransaction {
                for (rec in records) {
                    val plain = CryptoManager.decryptE2eePayload(dek, rec.ciphertextB64)
                    applyRemoteEntity(
                        entityType = rec.entityType,
                        syncId = rec.syncId,
                        entityJson = plain,
                        revision = rec.revision,
                        updatedAt = System.currentTimeMillis(),
                        deletedAt = rec.deletedAt
                    )
                    // Mark as dirty so restoring an older slot can propagate cleanly if needed
                    updateEntityBaseRevisionDirty(rec.entityType, rec.syncId, rec.revision)
                    restored++
                }
            }
            return restored
        } finally {
            dek.fill(0)
        }
    }

    suspend fun getDevices(): List<DeviceDto> {
        val (baseUrl, api) = requireApi()
        val resp = executeWithRefresh(baseUrl, api) { bearer -> api.getDevices(bearer) }
        if (!resp.isSuccessful || resp.body() == null) {
            throw IllegalStateException("Erro ao listar dispositivos (${resp.code()})")
        }
        return resp.body()!!.devices
    }

    suspend fun revokeDevice(deviceId: String) {
        val (baseUrl, api) = requireApi()
        val resp = executeWithRefresh(baseUrl, api) { bearer -> api.revokeDevice(bearer, deviceId) }
        if (!resp.isSuccessful) {
            throw IllegalStateException("Falha ao revogar dispositivo (${resp.code()})")
        }
    }

    suspend fun logoutFromServer() {
        runCatching {
            val (baseUrl, api) = requireApi()
            val rt = store.getRefreshToken()
            executeWithRefresh(baseUrl, api) { bearer -> api.logout(bearer, LogoutRequest(rt)) }
        }
        store.logout()
    }

    private suspend fun markEntitySynced(
        entityType: String,
        syncId: String,
        newRevision: Long,
        expectedUpdatedAt: Long
    ) {
        when (entityType) {
            "streak" -> db.streakDao().markSynced(syncId, newRevision, expectedUpdatedAt)
            "task" -> db.taskDao().markSynced(syncId, newRevision, expectedUpdatedAt)
            "list" -> db.myListDao().markSynced(syncId, newRevision, expectedUpdatedAt)
            "tag" -> db.tagDao().markSynced(syncId, newRevision, expectedUpdatedAt)
            "diary" -> db.diaryDao().markSynced(syncId, newRevision, expectedUpdatedAt)
        }
    }

    private suspend fun updateEntityBaseRevisionDirty(
        entityType: String,
        syncId: String,
        serverRevision: Long
    ) {
        when (entityType) {
            "streak" -> db.streakDao().updateBaseRevisionAndDirty(syncId, serverRevision)
            "task" -> db.taskDao().updateBaseRevisionAndDirty(syncId, serverRevision)
            "list" -> db.myListDao().updateBaseRevisionAndDirty(syncId, serverRevision)
            "tag" -> db.tagDao().updateBaseRevisionAndDirty(syncId, serverRevision)
            "diary" -> db.diaryDao().updateBaseRevisionAndDirty(syncId, serverRevision)
        }
    }

    private suspend fun readLocalDirtyState(entityType: String, syncId: String): Pair<Boolean, String>? {
        return when (entityType) {
            "streak" -> db.streakDao().getStreakBySyncId(syncId)?.let {
                it.isDirty to SyncPayloadMapper.streakToJson(it)
            }
            "task" -> db.taskDao().getTaskBySyncId(syncId)?.let {
                it.isDirty to SyncPayloadMapper.taskToJson(it)
            }
            "list" -> db.myListDao().getListBySyncId(syncId)?.let {
                it.isDirty to SyncPayloadMapper.listToJson(it)
            }
            "tag" -> db.tagDao().getTagBySyncId(syncId)?.let {
                it.isDirty to SyncPayloadMapper.tagToJson(it)
            }
            "diary" -> db.diaryDao().getEntryBySyncId(syncId)?.let {
                it.isDirty to SyncPayloadMapper.diaryToJson(it)
            }
            else -> null
        }
    }

    private suspend fun applyRemoteEntity(
        entityType: String,
        syncId: String,
        entityJson: String,
        revision: Long,
        updatedAt: Long,
        deletedAt: Long?
    ) {
        when (entityType) {
            "streak" -> {
                val existing = db.streakDao().getStreakBySyncId(syncId)
                val mapped = SyncPayloadMapper.streakFromJson(syncId, entityJson, revision, updatedAt, deletedAt, existing)
                db.streakDao().upsert(mapped)
            }
            "task" -> {
                val existing = db.taskDao().getTaskBySyncId(syncId)
                val mapped = SyncPayloadMapper.taskFromJson(syncId, entityJson, revision, updatedAt, deletedAt, existing)
                db.taskDao().upsert(mapped)
            }
            "list" -> {
                val existing = db.myListDao().getListBySyncId(syncId)
                val mapped = SyncPayloadMapper.listFromJson(syncId, entityJson, revision, updatedAt, deletedAt, existing)
                db.myListDao().upsert(mapped)
            }
            "tag" -> {
                val existing = db.tagDao().getTagBySyncId(syncId)
                val mapped = SyncPayloadMapper.tagFromJson(syncId, entityJson, revision, updatedAt, deletedAt, existing)
                db.tagDao().upsert(mapped)
            }
            "diary" -> {
                val mapped = SyncPayloadMapper.diaryFromJson(syncId, entityJson, revision, updatedAt, deletedAt)
                db.diaryDao().upsert(mapped)
            }
        }
    }

    private fun requireApi(): Pair<String, SyncApiService> {
        val baseUrl = store.getServerUrl()
        if (baseUrl.isBlank()) {
            throw IllegalStateException("URL do servidor Tailscale não configurado.")
        }
        if (!store.isAuthenticated()) {
            throw IllegalStateException("Sessão Google não autenticada.")
        }
        return baseUrl to SyncApiService.create(baseUrl)
    }

    private suspend fun <T> executeWithRefresh(
        baseUrl: String,
        api: SyncApiService,
        call: suspend (String) -> Response<T>
    ): Response<T> {
        var accessToken = store.getAccessToken()
        if (accessToken.isNullOrBlank()) {
            accessToken = refreshAccessToken(api)
        }
        val firstResp = call("Bearer $accessToken")
        if (firstResp.code() != 401) return firstResp

        val refreshed = refreshAccessToken(api)
        return call("Bearer $refreshed")
    }

    private suspend fun refreshAccessToken(api: SyncApiService): String {
        val refreshToken = store.getRefreshToken()
            ?: throw IllegalStateException("Sessão expirada — entra novamente com Google.")
        val resp = api.refresh(RefreshRequest(refreshToken))
        if (!resp.isSuccessful || resp.body() == null) {
            throw IllegalStateException("Sessão expirada — entra novamente com Google.")
        }
        val auth = resp.body()!!
        store.saveAuthSession(auth.accessToken, auth.refreshToken, auth.email)
        return auth.accessToken
    }

    companion object {
        private const val PERIODIC_SYNC_WORK = "MyStreaksE2eePeriodicSync"
        private const val IMMEDIATE_SYNC_WORK = "MyStreaksE2eeImmediateSync"
        private const val DEBOUNCED_SYNC_WORK = "MyStreaksE2eeDebouncedSync"
        private val syncMutex = Mutex()
        @Volatile
        private var registeredAppContext: Context? = null

        fun registerAppContext(context: Context) {
            registeredAppContext = context.applicationContext
        }

        fun notifyLocalMutation() {
            val ctx = registeredAppContext ?: return
            scheduleDebouncedSync(ctx)
        }

        fun enqueuePeriodicSync(context: Context) {
            val store = SyncVaultStore(context)
            if (!store.isAuthenticated() || !store.isVaultUnlocked() || store.getServerUrl().isBlank()) {
                return
            }
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val req = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                PERIODIC_SYNC_WORK,
                ExistingPeriodicWorkPolicy.KEEP,
                req
            )
        }

        fun cancelPeriodicSync(context: Context) {
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(PERIODIC_SYNC_WORK)
        }

        fun triggerOneTimeSync(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val req = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                IMMEDIATE_SYNC_WORK,
                ExistingWorkPolicy.REPLACE,
                req
            )
        }

        fun scheduleDebouncedSync(context: Context) {
            val store = SyncVaultStore(context)
            if (!store.isAuthenticated() || !store.isVaultUnlocked() || store.getServerUrl().isBlank()) {
                return
            }
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val req = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(constraints)
                .setInitialDelay(5, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                DEBOUNCED_SYNC_WORK,
                ExistingWorkPolicy.REPLACE,
                req
            )
        }

        fun normalizeServerUrl(raw: String): String {
            var trimmed = raw.trim().trimEnd('/')
            if (trimmed.isEmpty()) return ""
            val lower = trimmed.lowercase()
            trimmed = when {
                lower.startsWith("http://") -> "http://" + trimmed.substring(7)
                lower.startsWith("https://") -> "https://" + trimmed.substring(8)
                lower.startsWith("100.") ||
                    lower.startsWith("192.168.") ||
                    lower.startsWith("10.") ||
                    lower.startsWith("127.") ||
                    lower.startsWith("localhost") ||
                    lower.contains(":8443") -> "http://$trimmed"
                else -> "https://$trimmed"
            }
            return trimmed
        }
    }
}
