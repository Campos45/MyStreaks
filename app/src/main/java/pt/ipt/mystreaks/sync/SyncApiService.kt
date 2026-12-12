package pt.ipt.mystreaks.sync

import com.google.gson.annotations.SerializedName
import okhttp3.OkHttpClient
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class GoogleAuthRequest(
    val idToken: String,
    val deviceName: String
)

data class GoogleCodeAuthRequest(
    val code: String,
    val codeVerifier: String,
    val redirectUri: String,
    val deviceName: String,
    val clientId: String? = null
)

data class LocalAuthRequest(
    val username: String,
    val password: String,
    val deviceName: String
)

data class AuthConfigResponse(
    val googleClientId: String = "",
    val desktopClientId: String = "",
    val androidClientId: String = "",
    val hasClientSecret: Boolean = false,
    val localRegistrationEnabled: Boolean = false
)

data class RefreshRequest(
    val refreshToken: String
)

data class LogoutRequest(
    val refreshToken: String? = null
)

data class AuthResponse(
    val accessToken: String,
    val refreshToken: String,
    val userId: String? = null,
    val email: String
)

data class DeviceDto(
    val id: String,
    val deviceName: String,
    val createdAt: Long,
    val expiresAt: Long
)

data class DevicesResponse(
    val devices: List<DeviceDto> = emptyList()
)

data class PushRecordDto(
    val entityType: String,
    val syncId: String,
    val baseRevision: Long,
    val ciphertextB64: String,
    val updatedAt: Long,
    val deletedAt: Long?
)

data class PushRequest(
    val records: List<PushRecordDto>,
    val deviceName: String? = null,
    val forceOverwriteOlder: Boolean = false
)

data class SyncSummaryResponse(
    val latestRevision: Long = 0L,
    val lastSyncAt: Long? = null,
    val lastSyncDevice: String? = null,
    val totalRecords: Long = 0L,
    val activeRecords: Long = 0L,
    val deletedRecords: Long = 0L
)

data class AppliedRecordDto(
    val entityType: String,
    val syncId: String,
    val newRevision: Long
)

data class ConflictRecordDto(
    val entityType: String,
    val syncId: String,
    val serverRevision: Long,
    val remoteCiphertextB64: String,
    val remoteUpdatedAt: Long,
    val remoteDeletedAt: Long?
)

data class PushResponse(
    val applied: List<AppliedRecordDto> = emptyList(),
    val conflicts: List<ConflictRecordDto> = emptyList(),
    val latestRevision: Long = 0L
)

data class PullRecordDto(
    val entityType: String,
    val syncId: String,
    val revision: Long,
    val ciphertextB64: String,
    val updatedAt: Long,
    val deletedAt: Long?
)

data class PullResponse(
    val records: List<PullRecordDto> = emptyList(),
    val latestRevision: Long = 0L,
    val lastReturnedRevision: Long = 0L,
    val hasMore: Boolean = false
)

data class BackupSlotDto(
    val slot: Int,
    val exists: Boolean,
    val sizeBytes: Long,
    val sha256Valid: Boolean,
    val modifiedAt: String? = null
)

data class BackupStatusResponse(
    val slots: List<BackupSlotDto> = emptyList()
)

data class BackupSnapshotRecordDto(
    @SerializedName("entity_type") val entityType: String,
    @SerializedName("sync_id") val syncId: String,
    val revision: Long,
    @SerializedName("ciphertext_b64") val ciphertextB64: String,
    @SerializedName("updated_at") val updatedAt: Long,
    @SerializedName("deleted_at") val deletedAt: Long? = null
)

data class BackupSnapshotDto(
    val version: Int = 1,
    val exportedAt: String? = null,
    val nextRevision: Long = 0L,
    val records: List<BackupSnapshotRecordDto> = emptyList()
)

data class BackupDownloadResponse(
    val slot: Int,
    val sha256: String,
    val snapshot: BackupSnapshotDto
)

data class KeyBundlePutResponse(
    val ok: Boolean = true
)

interface SyncApiService {
    @GET("auth/config")
    suspend fun getAuthConfig(): Response<AuthConfigResponse>

    @POST("auth/google")
    suspend fun authGoogle(@Body body: GoogleAuthRequest): Response<AuthResponse>

    @POST("auth/google-code")
    suspend fun authGoogleCode(@Body body: GoogleCodeAuthRequest): Response<AuthResponse>

    @POST("auth/register")
    suspend fun registerLocal(@Body body: LocalAuthRequest): Response<AuthResponse>

    @POST("auth/login")
    suspend fun loginLocal(@Body body: LocalAuthRequest): Response<AuthResponse>

    @POST("auth/refresh")
    suspend fun refresh(@Body body: RefreshRequest): Response<AuthResponse>

    @POST("auth/logout")
    suspend fun logout(
        @Header("Authorization") bearer: String,
        @Body body: LogoutRequest
    ): Response<Map<String, Any>>

    @GET("auth/devices")
    suspend fun getDevices(@Header("Authorization") bearer: String): Response<DevicesResponse>

    @DELETE("auth/devices/{id}")
    suspend fun revokeDevice(
        @Header("Authorization") bearer: String,
        @Path("id") id: String
    ): Response<Map<String, Any>>

    @DELETE("auth/account")
    suspend fun deleteAccount(
        @Header("Authorization") bearer: String
    ): Response<Map<String, Any>>

    @GET("auth/key-bundle")
    suspend fun getKeyBundle(@Header("Authorization") bearer: String): Response<VaultConfig>

    @PUT("auth/key-bundle")
    suspend fun putKeyBundle(
        @Header("Authorization") bearer: String,
        @Body bundle: VaultConfig,
        @Query("overwrite") overwrite: Boolean = true
    ): Response<KeyBundlePutResponse>

    @POST("sync/push")
    suspend fun push(
        @Header("Authorization") bearer: String,
        @Body body: PushRequest
    ): Response<PushResponse>

    @GET("sync/summary")
    suspend fun getSyncSummary(@Header("Authorization") bearer: String): Response<SyncSummaryResponse>

    @GET("sync/pull")
    suspend fun pull(
        @Header("Authorization") bearer: String,
        @Query("since_revision") sinceRevision: Long,
        @Query("limit") limit: Int = 500
    ): Response<PullResponse>

    @GET("backup/status")
    suspend fun backupStatus(@Header("Authorization") bearer: String): Response<BackupStatusResponse>

    @POST("backup/run")
    suspend fun backupRun(@Header("Authorization") bearer: String): Response<Map<String, Any>>

    @GET("backup/download/{slot}")
    suspend fun downloadBackupSlot(
        @Header("Authorization") bearer: String,
        @Path("slot") slot: Int
    ): Response<BackupDownloadResponse>

    companion object {
        val sharedClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .build()
        }

        private val gsonConverterFactory: GsonConverterFactory by lazy {
            GsonConverterFactory.create()
        }

        private val serviceCache = ConcurrentHashMap<String, SyncApiService>()

        fun create(baseUrl: String): SyncApiService {
            val normalized = baseUrl.trim().trimEnd('/') + "/"
            return serviceCache.computeIfAbsent(normalized) { url ->
                Retrofit.Builder()
                    .baseUrl(url)
                    .client(sharedClient)
                    .addConverterFactory(gsonConverterFactory)
                    .build()
                    .create(SyncApiService::class.java)
            }
        }
    }
}
