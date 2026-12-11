package pt.ipt.mystreaks.sync

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.room.withTransaction
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import pt.ipt.mystreaks.data.AppDatabase
import pt.ipt.mystreaks.data.BackupJsonParser
import pt.ipt.mystreaks.data.MyFullBackup
import pt.ipt.mystreaks.data.model.SyncConflict
import pt.ipt.mystreaks.widget.DiaryWidgetProvider
import retrofit2.Response
import java.io.File
import java.util.UUID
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

    private suspend fun fetchKeyBundleAfterAuth(api: SyncApiService, accessToken: String): KeyBundleCheckResult {
        val bundleResp = api.getKeyBundle("Bearer $accessToken")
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
        store.saveAuthSession(auth.accessToken, auth.refreshToken, auth.email, authType = "google")
        return fetchKeyBundleAfterAuth(api, auth.accessToken)
    }

    suspend fun authenticateLocalAccount(
        serverUrl: String,
        username: String,
        password: String,
        isRegister: Boolean,
        deviceName: String
    ): KeyBundleCheckResult {
        val baseUrl = normalizeServerUrl(serverUrl)
        require(baseUrl.startsWith("http://") || baseUrl.startsWith("https://")) {
            "URL do servidor deve começar por http:// ou https://"
        }
        store.saveServerUrl(baseUrl)

        val api = SyncApiService.create(baseUrl)
        val req = LocalAuthRequest(username.trim(), password, deviceName)
        val authResp = if (isRegister) api.registerLocal(req) else api.loginLocal(req)
        if (!authResp.isSuccessful || authResp.body() == null) {
            val err = authResp.errorBody()?.string().orEmpty()
            throw IllegalStateException("Falha na conta local: ${err.ifBlank { authResp.message() }}")
        }

        val auth = authResp.body()!!
        store.saveAuthSession(auth.accessToken, auth.refreshToken, auth.email, authType = "local")
        return fetchKeyBundleAfterAuth(api, auth.accessToken)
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
        store.saveAuthSession(auth.accessToken, auth.refreshToken, auth.email, authType = "google")
        return fetchKeyBundleAfterAuth(api, auth.accessToken)
    }

    private fun checkpointsDir(): File = File(appContext.filesDir, "checkpoints")

    suspend fun exportBackupJson(): String {
        val streaks = db.streakDao().getAllStreaksSync()
        val tasks = db.taskDao().getAllTasksSync()
        val lists = db.myListDao().getAllListsSync()
        val tags = db.tagDao().getAllTagsSyncList()
        val diaryEntries = db.diaryDao().getAllEntriesSync()
        return Gson().toJson(MyFullBackup(streaks, tasks, lists, tags, diaryEntries))
    }

    suspend fun restoreBackupJson(json: String): ImportStats {
        val gson = Gson()
        val backup = BackupJsonParser.parse(json, gson)
        val now = System.currentTimeMillis()
        var tagCount = 0
        var taskCount = 0
        var streakCount = 0
        var listCount = 0
        var diaryCount = 0

        db.withTransaction {
            backup.tags?.forEach { tag ->
                val types = if (tag.type.isBlank()) listOf("S", "T", "L") else listOf(tag.type)
                val multiType = types.size > 1
                for (t in types) {
                    val sid = if (!multiType && tag.syncId.isNotBlank()) {
                        tag.syncId
                    } else {
                        CryptoManager.deterministicSyncId("tag", "$t:${tag.name}")
                    }
                    val existing = db.tagDao().getTagBySyncId(sid)
                    db.tagDao().upsert(
                        tag.copy(
                            id = existing?.id ?: 0,
                            type = t,
                            syncId = sid,
                            updatedAt = now,
                            deletedAt = null,
                            baseRevision = existing?.baseRevision ?: 0L,
                            isDirty = true
                        )
                    )
                    tagCount++
                }
            }

            backup.tasks?.forEach { task ->
                val existing = db.taskDao().getTaskBySyncId(task.syncId)
                db.taskDao().upsert(
                    task.copy(
                        id = existing?.id ?: 0,
                        updatedAt = now,
                        deletedAt = null,
                        baseRevision = existing?.baseRevision ?: 0L,
                        isDirty = true
                    )
                )
                taskCount++
            }

            backup.streaks?.forEach { streak ->
                val existing = db.streakDao().getStreakBySyncId(streak.syncId)
                db.streakDao().upsert(
                    streak.copy(
                        id = existing?.id ?: 0,
                        updatedAt = now,
                        deletedAt = null,
                        baseRevision = existing?.baseRevision ?: 0L,
                        isDirty = true
                    )
                )
                streakCount++
            }

            backup.lists?.forEach { list ->
                val existing = db.myListDao().getListBySyncId(list.syncId)
                db.myListDao().upsert(
                    list.copy(
                        id = existing?.id ?: 0,
                        updatedAt = now,
                        deletedAt = null,
                        baseRevision = existing?.baseRevision ?: 0L,
                        isDirty = true
                    )
                )
                listCount++
            }

            backup.diaryEntries?.forEach { entry ->
                val existingByDate = db.diaryDao().getEntryByDateIncludingDeleted(entry.dateMillis)
                val existingBySync = db.diaryDao().getEntryBySyncId(entry.syncId)
                val resolvedSyncId = when {
                    existingByDate != null -> existingByDate.syncId
                    existingBySync != null && existingBySync.dateMillis != entry.dateMillis ->
                        UUID.randomUUID().toString()
                    else -> entry.syncId
                }
                db.diaryDao().upsert(
                    entry.copy(
                        syncId = resolvedSyncId,
                        updatedAt = now,
                        deletedAt = null,
                        baseRevision = existingByDate?.baseRevision ?: 0L,
                        isDirty = true
                    )
                )
                diaryCount++
            }
        }
        notifyLocalMutation()
        return ImportStats(tagCount, streakCount, taskCount, listCount, diaryCount)
    }

    suspend fun saveLocalCheckpoint(reason: String): LocalCheckpointInfo {
        val dek = store.loadDek() ?: throw IllegalStateException("Cofre E2EE bloqueado.")
        try {
            return saveLocalCheckpointWithDek(dek, reason)
        } finally {
            dek.fill(0)
        }
    }

    private suspend fun saveLocalCheckpointWithDek(dek: ByteArray, reason: String): LocalCheckpointInfo {
        val dir = checkpointsDir()
        if (!dir.exists()) dir.mkdirs()
        val json = exportBackupJson()
        val cipher = CryptoManager.encryptE2eePayload(dek, json)
        val now = System.currentTimeMillis()
        val id = "cp_$now"
        val obj = JsonObject().apply {
            addProperty("id", id)
            addProperty("createdAt", now)
            addProperty("reason", reason)
            addProperty("ciphertextB64", cipher)
        }
        val file = File(dir, "$id.json")
        val content = obj.toString()
        file.writeText(content)

        val all = listLocalCheckpoints()
        if (all.size > 5) {
            all.drop(5).forEach { old ->
                File(dir, "${old.id}.json").delete()
            }
        }
        return LocalCheckpointInfo(id, now, reason, file.length())
    }

    fun listLocalCheckpoints(): List<LocalCheckpointInfo> {
        val dir = checkpointsDir()
        if (!dir.exists()) return emptyList()
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") } ?: return emptyList()
        return files.mapNotNull { f ->
            runCatching {
                val obj = JsonParser.parseString(f.readText()).asJsonObject
                val id = obj.get("id")?.asString ?: return@mapNotNull null
                val createdAt = obj.get("createdAt")?.asLong ?: 0L
                val reason = obj.get("reason")?.asString ?: "Pré-sincronização"
                LocalCheckpointInfo(id, createdAt, reason, f.length())
            }.getOrNull()
        }.sortedByDescending { it.createdAt }
    }

    suspend fun restoreLocalCheckpoint(id: String): ImportStats {
        require(!id.contains("/") && !id.contains("\\") && !id.contains("..")) {
            "Identificador de checkpoint inválido."
        }
        val dek = store.loadDek() ?: throw IllegalStateException("Cofre E2EE bloqueado.")
        try {
            val file = File(checkpointsDir(), "$id.json")
            if (!file.exists()) throw IllegalStateException("Checkpoint não encontrado.")
            val obj = JsonParser.parseString(file.readText()).asJsonObject
            val cipher = obj.get("ciphertextB64")?.asString
                ?: throw IllegalStateException("Checkpoint corrompido.")
            val plain = CryptoManager.decryptE2eePayload(dek, cipher)
            if (countActiveLocalRecords() > 0) {
                runCatching { saveLocalCheckpointWithDek(dek, "Antes de restaurar checkpoint") }
            }
            return restoreBackupJson(plain)
        } finally {
            dek.fill(0)
        }
    }

    private suspend fun countActiveLocalRecords(): Int {
        return db.streakDao().getAllStreaksSync().count { it.deletedAt == null } +
            db.taskDao().getAllTasksSync().count { it.deletedAt == null } +
            db.myListDao().getAllListsSync().count { it.deletedAt == null } +
            db.tagDao().getAllTagsSyncList().count { it.deletedAt == null } +
            db.diaryDao().getAllEntriesSync().count { it.deletedAt == null }
    }

    private data class LocalMetaState(
        val updatedAt: Long,
        val deletedAt: Long?,
        val isDirty: Boolean
    )

    private suspend fun readLocalMetaState(entityType: String, syncId: String): LocalMetaState? {
        return when (entityType) {
            "streak" -> db.streakDao().getStreakBySyncId(syncId)?.let { LocalMetaState(it.updatedAt, it.deletedAt, it.isDirty) }
            "task" -> db.taskDao().getTaskBySyncId(syncId)?.let { LocalMetaState(it.updatedAt, it.deletedAt, it.isDirty) }
            "list" -> db.myListDao().getListBySyncId(syncId)?.let { LocalMetaState(it.updatedAt, it.deletedAt, it.isDirty) }
            "tag" -> db.tagDao().getTagBySyncId(syncId)?.let { LocalMetaState(it.updatedAt, it.deletedAt, it.isDirty) }
            "diary" -> db.diaryDao().getEntryBySyncId(syncId)?.let { LocalMetaState(it.updatedAt, it.deletedAt, it.isDirty) }
            else -> null
        }
    }

    private data class DirtyCollected(
        val dirtyMap: Map<Pair<String, String>, Pair<Long, String>>,
        val pushRecords: List<PushRecordDto>,
        val previewItems: List<SyncPreviewItem>
    )

    private suspend fun collectDirtyRecords(dek: ByteArray?): DirtyCollected {
        val dirtyMap = mutableMapOf<Pair<String, String>, Pair<Long, String>>()
        val pushRecords = mutableListOf<PushRecordDto>()
        val previewItems = mutableListOf<SyncPreviewItem>()

        fun addEntity(
            entityType: String,
            syncId: String,
            baseRev: Long,
            updatedAt: Long,
            deletedAt: Long?,
            json: String
        ) {
            dirtyMap[entityType to syncId] = updatedAt to json
            if (dek != null) {
                pushRecords.add(
                    PushRecordDto(
                        entityType = entityType,
                        syncId = syncId,
                        baseRevision = baseRev,
                        ciphertextB64 = CryptoManager.encryptE2eePayload(dek, json),
                        updatedAt = updatedAt,
                        deletedAt = deletedAt
                    )
                )
            }
            val (label, sum) = SyncPreviewAnalyzer.extractLabelAndSummary(entityType, json, syncId, deletedAt)
            previewItems.add(
                SyncPreviewItem(
                    entityType = entityType,
                    syncId = syncId,
                    label = label,
                    action = "push_local",
                    updatedAt = updatedAt,
                    localUpdatedAt = updatedAt,
                    deletedAt = deletedAt,
                    isOlderThanLocal = false,
                    summary = "A enviar: $sum"
                )
            )
        }

        for (s in db.streakDao().getDirtyStreaks()) {
            addEntity("streak", s.syncId, s.baseRevision, s.updatedAt, s.deletedAt, SyncPayloadMapper.streakToJson(s))
        }
        for (t in db.taskDao().getDirtyTasks()) {
            addEntity("task", t.syncId, t.baseRevision, t.updatedAt, t.deletedAt, SyncPayloadMapper.taskToJson(t))
        }
        for (l in db.myListDao().getDirtyLists()) {
            addEntity("list", l.syncId, l.baseRevision, l.updatedAt, l.deletedAt, SyncPayloadMapper.listToJson(l))
        }
        for (tg in db.tagDao().getDirtyTags()) {
            addEntity("tag", tg.syncId, tg.baseRevision, tg.updatedAt, tg.deletedAt, SyncPayloadMapper.tagToJson(tg))
        }
        for (d in db.diaryDao().getDirtyEntries()) {
            addEntity("diary", d.syncId, d.baseRevision, d.updatedAt, d.deletedAt, SyncPayloadMapper.diaryToJson(d))
        }

        return DirtyCollected(dirtyMap, pushRecords, previewItems)
    }

    private data class DecryptedPullRecord(
        val entityType: String,
        val syncId: String,
        val revision: Long,
        val entityJson: String,
        val updatedAt: Long,
        val deletedAt: Long?
    )

    private suspend fun pullAllSince(
        baseUrl: String,
        api: SyncApiService,
        dek: ByteArray,
        initialSinceRev: Long
    ): Pair<List<DecryptedPullRecord>, Long> {
        var sinceRev = initialSinceRev
        var latestServerRev = initialSinceRev
        var finalCursor = initialSinceRev
        val list = mutableListOf<DecryptedPullRecord>()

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

            for (item in pullBody.records) {
                val plain = CryptoManager.decryptE2eePayload(dek, item.ciphertextB64)
                list.add(
                    DecryptedPullRecord(
                        entityType = item.entityType,
                        syncId = item.syncId,
                        revision = item.revision,
                        entityJson = plain,
                        updatedAt = item.updatedAt,
                        deletedAt = item.deletedAt
                    )
                )
            }

            val cursor = if (pullBody.hasMore) pullBody.lastReturnedRevision else pullBody.latestRevision
            finalCursor = maxOf(finalCursor, cursor, latestServerRev)
            if (!pullBody.hasMore || pullBody.records.isEmpty() || cursor <= sinceRev) {
                break
            }
            sinceRev = cursor
        }
        return list to finalCursor
    }

    suspend fun previewSync(): SyncPreview {
        val (baseUrl, api) = requireApi()
        val dek = store.loadDek() ?: throw IllegalStateException("Cofre E2EE bloqueado.")
        try {
            val localRev = store.getLastRevision()
            val dirty = collectDirtyRecords(null)
            val localActive = countActiveLocalRecords()

            val summaryResp = executeWithRefresh(baseUrl, api) { bearer -> api.getSyncSummary(bearer) }
            if (!summaryResp.isSuccessful || summaryResp.body() == null) {
                throw IllegalStateException("Erro ao consultar resumo do servidor (${summaryResp.code()})")
            }
            val summary = summaryResp.body()!!

            val (pulled, _) = pullAllSince(baseUrl, api, dek, localRev)
            val candidates = pulled.map { rec ->
                val meta = readLocalMetaState(rec.entityType, rec.syncId)
                RemotePreviewCandidate(
                    entityType = rec.entityType,
                    syncId = rec.syncId,
                    entityJson = rec.entityJson,
                    revision = rec.revision,
                    updatedAt = rec.updatedAt,
                    deletedAt = rec.deletedAt,
                    localUpdatedAt = meta?.updatedAt,
                    localDeletedAt = meta?.deletedAt,
                    localIsDirty = meta?.isDirty ?: false
                )
            }
            return SyncPreviewAnalyzer.analyze(summary, localRev, localActive, dirty.previewItems, candidates)
        } finally {
            dek.fill(0)
        }
    }

    suspend fun syncNow(
        isBackground: Boolean = false,
        forceOverwriteOlder: Boolean = false
    ): SyncResult = syncMutex.withLock {
        val (baseUrl, api) = requireApi()
        val dek = store.loadDek() ?: throw IllegalStateException("Cofre E2EE bloqueado.")
        val deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "Android" }

        try {
            // 1. Collect all dirty local entities
            val dirty = collectDirtyRecords(dek)

            // 2. Push to server in batches of 200
            var totalPushed = 0
            var conflictsCreated = 0

            for (batch in dirty.pushRecords.chunked(200)) {
                val pushResp = executeWithRefresh(baseUrl, api) { bearer ->
                    api.push(bearer, PushRequest(batch, deviceName = deviceName, forceOverwriteOlder = forceOverwriteOlder))
                }
                if (!pushResp.isSuccessful || pushResp.body() == null) {
                    val err = pushResp.errorBody()?.string().orEmpty()
                    throw IllegalStateException("Erro no servidor (/sync/push): ${err.ifBlank { pushResp.message() }}")
                }
                val pushBody = pushResp.body()!!
                totalPushed += pushBody.applied.size

                db.withTransaction {
                    for (applied in pushBody.applied) {
                        val expectedUpdatedAt = dirty.dirtyMap[applied.entityType to applied.syncId]?.first ?: continue
                        markEntitySynced(applied.entityType, applied.syncId, applied.newRevision, expectedUpdatedAt)
                    }

                    for (conflict in pushBody.conflicts) {
                        val remotePlain = CryptoManager.decryptE2eePayload(dek, conflict.remoteCiphertextB64)
                        val localJson = dirty.dirtyMap[conflict.entityType to conflict.syncId]?.second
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

            // 3. Pull remote changes with pagination (buffered first for Safety Shield)
            val localRev = store.getLastRevision()
            val (bufferedPulls, finalCursor) = pullAllSince(baseUrl, api, dek, localRev)
            val localActive = countActiveLocalRecords()

            if (isBackground && bufferedPulls.isNotEmpty()) {
                val candidates = bufferedPulls.map { rec ->
                    val meta = readLocalMetaState(rec.entityType, rec.syncId)
                    RemotePreviewCandidate(
                        entityType = rec.entityType,
                        syncId = rec.syncId,
                        entityJson = rec.entityJson,
                        revision = rec.revision,
                        updatedAt = rec.updatedAt,
                        deletedAt = rec.deletedAt,
                        localUpdatedAt = meta?.updatedAt,
                        localDeletedAt = meta?.deletedAt,
                        localIsDirty = meta?.isDirty ?: false
                    )
                }
                val checkSummary = SyncSummaryResponse(latestRevision = finalCursor)
                val checkPreview = SyncPreviewAnalyzer.analyze(
                    checkSummary,
                    localRev,
                    localActive,
                    emptyList(),
                    candidates
                )
                if (checkPreview.requiresExplicitRiskConfirmation()) {
                    throw SyncSafetyBrakeException(checkPreview)
                }
            }

            if (bufferedPulls.isNotEmpty() && localActive > 0) {
                val cpReason = if (forceOverwriteOlder) "Pré-sincronização (forçada)" else "Pré-sincronização automática"
                runCatching { saveLocalCheckpointWithDek(dek, cpReason) }
            }

            var pulled = 0
            db.withTransaction {
                for (item in bufferedPulls) {
                    val localDirtyPair = readLocalDirtyState(item.entityType, item.syncId)
                    if (localDirtyPair != null && localDirtyPair.first) {
                        val label = SyncPayloadMapper.extractLabelFromEntityJson(item.entityJson, item.syncId)
                        val wrapperJson = SyncPayloadMapper.buildConflictWrapperJson(
                            entityJson = item.entityJson,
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
                            entityJson = item.entityJson,
                            revision = item.revision,
                            updatedAt = item.updatedAt,
                            deletedAt = item.deletedAt
                        )
                        pulled++
                    }
                }
            }

            store.saveLastRevision(finalCursor)

            // Notify widgets to refresh after pull/push
            DiaryWidgetProvider.triggerUpdate(appContext)
            appContext.sendBroadcast(Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE).apply {
                setPackage(appContext.packageName)
            })

            return@withLock SyncResult(
                pushed = totalPushed,
                pulled = pulled,
                conflictsCreated = conflictsCreated,
                latestRevision = finalCursor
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
        if (acceptedIds.isNotEmpty() || rejectedIds.isNotEmpty() || mergedStreakIds.isNotEmpty()) {
            notifyLocalMutation()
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

    suspend fun ensureFreshAccessToken(forceRefresh: Boolean = false): Pair<String, String>? {
        val baseUrl = store.getServerUrl()
        if (baseUrl.isBlank() || !store.isAuthenticated()) return null
        val api = SyncApiService.create(baseUrl)
        val token = if (forceRefresh) {
            refreshAccessToken(api)
        } else {
            store.getAccessToken()?.takeIf { it.isNotBlank() } ?: refreshAccessToken(api)
        }
        return baseUrl to token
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
                .setInitialDelay(1, TimeUnit.SECONDS)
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
