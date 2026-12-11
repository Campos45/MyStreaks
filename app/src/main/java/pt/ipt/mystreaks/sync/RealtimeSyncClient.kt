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
    private val syncManager: SyncManager
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    private var listenerJob: Job? = null

    fun start(scope: CoroutineScope) {
        if (listenerJob?.isActive == true) return
        listenerJob = scope.launch(Dispatchers.IO) {
            var backoffMs = 2_000L
            while (isActive) {
                val creds = runCatching { syncManager.ensureFreshAccessToken(false) }.getOrNull()
                if (creds == null || !syncManager.store.isVaultUnlocked()) {
                    delay(4_000L)
                    backoffMs = 2_000L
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
                                runCatching { syncManager.ensureFreshAccessToken(true) }
                                delay(1_000L)
                            }
                            resp.isSuccessful -> {
                                backoffMs = 2_000L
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
                                            if (remoteRev > syncManager.store.getLastRevision()) {
                                                runCatching {
                                                    syncManager.syncNow(isBackground = true)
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
