package pt.ipt.mystreaks.sync

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.google.gson.Gson
import pt.ipt.mystreaks.BuildConfig
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class SyncVaultStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val gson = Gson()

    fun getServerUrl(): String {
        val saved = prefs.getString(KEY_SERVER_URL, "")?.trim()?.trimEnd('/') ?: ""
        return saved.ifBlank { BuildConfig.DEFAULT_SERVER_URL.trim().trimEnd('/') }
    }

    fun saveServerUrl(url: String) {
        prefs.edit().putString(KEY_SERVER_URL, url.trim().trimEnd('/')).apply()
    }

    fun getGoogleClientId(): String = prefs.getString(KEY_GOOGLE_CLIENT_ID, "")?.trim() ?: ""

    fun saveGoogleClientId(clientId: String) {
        prefs.edit().putString(KEY_GOOGLE_CLIENT_ID, clientId.trim()).apply()
    }

    fun getEmail(): String? = prefs.getString(KEY_EMAIL, null)

    fun getLastRevision(): Long = prefs.getLong(KEY_LAST_REVISION, 0L)

    fun saveLastRevision(revision: Long) {
        prefs.edit().putLong(KEY_LAST_REVISION, revision).apply()
    }

    fun saveAuthSession(
        accessToken: String,
        refreshToken: String,
        email: String,
        authType: String = getAuthType()
    ) {
        prefs.edit()
            .putString(KEY_ACCESS_TOKEN_ENC, encryptWithKeystore(accessToken.toByteArray(StandardCharsets.UTF_8)))
            .putString(KEY_REFRESH_TOKEN_ENC, encryptWithKeystore(refreshToken.toByteArray(StandardCharsets.UTF_8)))
            .putString(KEY_EMAIL, email)
            .putString(KEY_AUTH_TYPE, authType)
            .putBoolean(KEY_OFFLINE_MODE, false)
            .apply()
    }

    fun getAuthType(): String = prefs.getString(KEY_AUTH_TYPE, "google") ?: "google"

    fun isOfflineModeChosen(): Boolean = prefs.getBoolean(KEY_OFFLINE_MODE, false)

    fun setOfflineModeChosen(chosen: Boolean) {
        prefs.edit().putBoolean(KEY_OFFLINE_MODE, chosen).apply()
    }

    fun isAutoSyncPaused(): Boolean = prefs.getBoolean(KEY_AUTO_SYNC_PAUSED, false)

    fun setAutoSyncPaused(paused: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_SYNC_PAUSED, paused).apply()
    }

    fun isPendingKeyBundleUpload(): Boolean =
        prefs.getBoolean(KEY_PENDING_KEY_BUNDLE_UPLOAD, false)

    fun setPendingKeyBundleUpload(pending: Boolean) {
        prefs.edit().putBoolean(KEY_PENDING_KEY_BUNDLE_UPLOAD, pending).apply()
    }

    fun getAccessToken(): String? {
        val enc = prefs.getString(KEY_ACCESS_TOKEN_ENC, null) ?: return null
        return decryptWithKeystore(enc)?.let { String(it, StandardCharsets.UTF_8) }
    }

    fun getRefreshToken(): String? {
        val enc = prefs.getString(KEY_REFRESH_TOKEN_ENC, null) ?: return null
        return decryptWithKeystore(enc)?.let { String(it, StandardCharsets.UTF_8) }
    }

    fun isAuthenticated(): Boolean = !getRefreshToken().isNullOrBlank()

    fun saveVaultConfig(config: VaultConfig) {
        prefs.edit().putString(KEY_VAULT_CONFIG, gson.toJson(config)).apply()
    }

    fun getVaultConfig(): VaultConfig? {
        val json = prefs.getString(KEY_VAULT_CONFIG, null) ?: return null
        return runCatching { gson.fromJson(json, VaultConfig::class.java) }.getOrNull()
    }

    fun saveDek(dek: ByteArray) {
        require(dek.size == 32) { "DEK must be 32 bytes" }
        val encrypted = encryptWithKeystore(dek)
        prefs.edit().putString(KEY_DEK_ENC, encrypted).apply()
    }

    fun loadDek(): ByteArray? {
        val enc = prefs.getString(KEY_DEK_ENC, null) ?: return null
        val bytes = decryptWithKeystore(enc) ?: return null
        return if (bytes.size == 32) bytes else null
    }

    fun isVaultUnlocked(): Boolean = loadDek() != null

    fun lockVault() {
        prefs.edit().remove(KEY_DEK_ENC).apply()
    }

    fun logout() {
        prefs.edit()
            .remove(KEY_ACCESS_TOKEN_ENC)
            .remove(KEY_REFRESH_TOKEN_ENC)
            .remove(KEY_EMAIL)
            .remove(KEY_AUTH_TYPE)
            .remove(KEY_OFFLINE_MODE)
            .remove(KEY_DEK_ENC)
            .remove(KEY_VAULT_CONFIG)
            .remove(KEY_LAST_REVISION)
            .remove(KEY_AUTO_SYNC_PAUSED)
            .remove(KEY_PENDING_KEY_BUNDLE_UPLOAD)
            .apply()
    }

    private fun getOrCreateKeystoreKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getKey(KEYSTORE_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEYSTORE_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun encryptWithKeystore(plain: ByteArray): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKeystoreKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(plain)
        val payload = ByteArray(1 + iv.size + ct.size)
        payload[0] = iv.size.toByte()
        System.arraycopy(iv, 0, payload, 1, iv.size)
        System.arraycopy(ct, 0, payload, 1 + iv.size, ct.size)
        return Base64.getEncoder().encodeToString(payload)
    }

    private fun decryptWithKeystore(b64: String): ByteArray? {
        return runCatching {
            val payload = Base64.getDecoder().decode(b64)
            val ivLen = payload[0].toInt() and 0xFF
            val iv = payload.copyOfRange(1, 1 + ivLen)
            val ct = payload.copyOfRange(1 + ivLen, payload.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKeystoreKey(), GCMParameterSpec(128, iv))
            cipher.doFinal(ct)
        }.getOrNull()
    }

    companion object {
        private const val PREFS_NAME = "mystreaks_sync_prefs"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEYSTORE_ALIAS = "mystreaks_sync_keystore_key"

        private const val KEY_SERVER_URL = "server_url"
        private const val KEY_GOOGLE_CLIENT_ID = "google_client_id"
        private const val KEY_ACCESS_TOKEN_ENC = "access_token_enc"
        private const val KEY_REFRESH_TOKEN_ENC = "refresh_token_enc"
        private const val KEY_EMAIL = "email"
        private const val KEY_AUTH_TYPE = "auth_type"
        private const val KEY_OFFLINE_MODE = "offline_mode_chosen"
        private const val KEY_LAST_REVISION = "last_revision"
        private const val KEY_VAULT_CONFIG = "vault_config"
        private const val KEY_DEK_ENC = "dek_enc"
        private const val KEY_AUTO_SYNC_PAUSED = "auto_sync_paused"
        private const val KEY_PENDING_KEY_BUNDLE_UPLOAD = "pending_key_bundle_upload"
    }
}
