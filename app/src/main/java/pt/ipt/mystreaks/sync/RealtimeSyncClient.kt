package pt.ipt.mystreaks.sync

import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

/**
 * Foreground SSE listener that pulls immediately whenever another device pushes
 * a higher revision to CasaOS, while letting WorkManager handle background/offline sync.
 */
class RealtimeSyncClient(
    private val syncManager: SyncManager,
    private val onSafetyBrake: ((SyncSafetyBrakeException) -> Unit)? = null
) {
    private val client: OkHttpClient = SyncApiService.sharedClient.newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    private var listenerJob: Job? = null

    fun start(scope: CoroutineScope) {
        if (listenerJob?.isActive == true) return
        listenerJob = scope.launch(Dispatchers.IO) {
            var backoffMs = 2_000L
            var consecutiveAuthFailures = 0
            while (isActive) {
                if (!syncManager.store.isAuthenticated() || !syncManager.store.isVaultUnlocked()) {
                    delay(4_000L)
                    backoffMs = 2_000L
                    consecutiveAuthFailures = 0
                    continue
                }
                val creds = runCatching { syncManager.ensureFreshAccessToken(false) }.getOrNull()
                if (creds == null) {
                    consecutiveAuthFailures++
                    if (consecutiveAuthFailures >= 3) {
                        // Refresh token revoked/expired: stop spamming the server until user re-authenticates
                        break
                    }
                    delay(backoffMs)
                    backoffMs = (backoffMs * 2).coerceAtMost(30_000L)
                    continue
                }
                val (baseUrl, token) = creds
                val req = Request.Builder()
                    .url("$baseUrl/sync/events")
                    .header("Authorization", "Bearer $token")
                    .header("Accept", "text/event-stream")
                    .build()

                try {
                    client.newCall(req).execute().use { resp ->
                        when {
                            resp.code == 401 -> {
                                val refreshed = runCatching { syncManager.ensureFreshAccessToken(true) }.getOrNull()
                                if (refreshed == null) {
                                    consecutiveAuthFailures++
                                    if (consecutiveAuthFailures >= 3) {
                                        return@launch
                                    }
                                    delay(backoffMs)
                                    backoffMs = (backoffMs * 2).coerceAtMost(30_000L)
                                } else {
                                    consecutiveAuthFailures = 0
                                    delay(1_000L)
                                }
                            }
                            resp.isSuccessful -> {
                                backoffMs = 2_000L
                                consecutiveAuthFailures = 0
                                val stream = resp.body?.byteStream() ?: return@use
                                BufferedReader(InputStreamReader(stream)).use { reader ->
                                    while (isActive) {
                                        val line = reader.readLine() ?: break
                                        val trimmed = line.trim()
                                        if (trimmed.startsWith("data:")) {
                                            val payload = trimmed.removePrefix("data:").trim()
                                            val remoteRev = runCatching {
                                                JsonParser.parseString(payload).asJsonObject
                                                    .get("latestRevision")?.asLong ?: 0L
                                            }.getOrDefault(0L)
                                            if (remoteRev > syncManager.store.getLastRevision() &&
                                                !syncManager.store.isAutoSyncPaused()
                                            ) {
                                                try {
                                                    syncManager.syncNow(isBackground = true)
                                                } catch (brake: SyncSafetyBrakeException) {
                                                    onSafetyBrake?.invoke(brake)
                                                } catch (_: Exception) {
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            else -> {
                                delay(backoffMs)
                                backoffMs = (backoffMs * 2).coerceAtMost(15_000L)
                            }
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Exception) {
                    delay(backoffMs)
                    backoffMs = (backoffMs * 2).coerceAtMost(15_000L)
                }
            }
        }
    }

    fun stop() {
        listenerJob?.cancel()
        listenerJob = null
    }
}
