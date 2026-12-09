package pt.ipt.mystreaks.sync

import com.google.gson.annotations.SerializedName
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class VaultConfig(
    @SerializedName("salt_b64") val saltB64: String,
    @SerializedName("wrapped_dek_pw_b64") val wrappedDekPwB64: String,
    @SerializedName("recovery_salt_b64") val recoverySaltB64: String,
    @SerializedName("wrapped_dek_recovery_b64") val wrappedDekRecoveryB64: String,
    @SerializedName("auto_unlock_enabled") val autoUnlockEnabled: Boolean = true
)

object CryptoManager {

    private const val NONCE_LEN = 12
    private const val GCM_TAG_BITS = 128
    private const val KEY_LEN_BYTES = 32
    private const val SALT_LEN_BYTES = 16

    // Argon2id parameters matching MyStreaks E2EE Sync Protocol v1 & desktop/src-tauri/src/crypto.rs
    private const val ARGON2_MEMORY_KIB = 65536
    private const val ARGON2_ITERATIONS = 3
    private const val ARGON2_PARALLELISM = 1

    private val MYSTREAKS_NAMESPACE: UUID =
        UUID.fromString("6ba7b810-9dad-11d1-80b4-00c04fd430c8")

    private val secureRandom = SecureRandom()

    fun deterministicSyncId(entityType: String, naturalKey: String): String {
        val input = "$entityType:${naturalKey.trim().lowercase()}"
        return uuidV5(MYSTREAKS_NAMESPACE, input.toByteArray(StandardCharsets.UTF_8)).toString()
    }

    private fun uuidV5(namespace: UUID, nameBytes: ByteArray): UUID {
        val nsBytes = ByteBuffer.allocate(16)
            .putLong(namespace.mostSignificantBits)
            .putLong(namespace.leastSignificantBits)
            .array()

        val sha1 = MessageDigest.getInstance("SHA-1")
        sha1.update(nsBytes)
        sha1.update(nameBytes)
        val hash = sha1.digest()

        hash[6] = ((hash[6].toInt() and 0x0F) or 0x50).toByte() // Version 5
        hash[8] = ((hash[8].toInt() and 0x3F) or 0x80).toByte() // IETF Variant

        val bb = ByteBuffer.wrap(hash, 0, 16)
        return UUID(bb.long, bb.long)
    }

    fun randomBytes(length: Int): ByteArray {
        val bytes = ByteArray(length)
        secureRandom.nextBytes(bytes)
        return bytes
    }

    fun deriveKek(secret: String, salt: ByteArray): ByteArray {
        val params = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withMemoryAsKB(ARGON2_MEMORY_KIB)
            .withIterations(ARGON2_ITERATIONS)
            .withParallelism(ARGON2_PARALLELISM)
            .withSalt(salt)
            .build()

        val generator = Argon2BytesGenerator()
        generator.init(params)
        val output = ByteArray(KEY_LEN_BYTES)
        val secretBytes = secret.toByteArray(StandardCharsets.UTF_8)
        try {
            generator.generateBytes(secretBytes, output)
        } finally {
            secretBytes.fill(0)
        }
        return output
    }

    fun wrapKey(dek: ByteArray, kek: ByteArray): String {
        require(dek.size == KEY_LEN_BYTES) { "DEK must be 32 bytes" }
        require(kek.size == KEY_LEN_BYTES) { "KEK must be 32 bytes" }
        return aesGcmEncrypt(kek, dek)
    }

    fun unwrapKey(wrappedB64: String, kek: ByteArray): ByteArray {
        require(kek.size == KEY_LEN_BYTES) { "KEK must be 32 bytes" }
        val plain = try {
            aesGcmDecrypt(kek, wrappedB64)
        } catch (e: Exception) {
            throw IllegalArgumentException("Password ou chave de recuperação incorreta.", e)
        }
        if (plain.size != KEY_LEN_BYTES) {
            throw IllegalStateException("Unwrapped DEK has unexpected length: ${plain.size}")
        }
        return plain
    }

    fun encryptE2eePayload(dek: ByteArray, plaintext: String): String {
        require(dek.size == KEY_LEN_BYTES) { "DEK must be 32 bytes" }
        return aesGcmEncrypt(dek, plaintext.toByteArray(StandardCharsets.UTF_8))
    }

    fun decryptE2eePayload(dek: ByteArray, ciphertextB64: String): String {
        require(dek.size == KEY_LEN_BYTES) { "DEK must be 32 bytes" }
        val plain = try {
            aesGcmDecrypt(dek, ciphertextB64)
        } catch (e: Exception) {
            throw IllegalStateException("Falha ao decifrar registo E2EE (DEK incorreta?).", e)
        }
        return String(plain, StandardCharsets.UTF_8)
    }

    fun formatRecoveryKey(raw: ByteArray): String {
        val hex = raw.joinToString("") { "%02X".format(it) }
        return hex.chunked(4).joinToString("-")
    }

    data class CreatedVault(
        val dek: ByteArray,
        val vaultConfig: VaultConfig,
        val recoveryKey: String
    )

    fun createVault(masterPassword: String): CreatedVault {
        require(masterPassword.length >= 8) {
            "A Master Password deve ter pelo menos 8 caracteres."
        }
        val dek = randomBytes(KEY_LEN_BYTES)
        val pwSalt = randomBytes(SALT_LEN_BYTES)
        val pwKek = deriveKek(masterPassword, pwSalt)
        val wrappedPw = wrapKey(dek, pwKek)
        pwKek.fill(0)

        val recoveryRaw = randomBytes(KEY_LEN_BYTES)
        val recoveryKey = formatRecoveryKey(recoveryRaw)
        val recoverySalt = randomBytes(SALT_LEN_BYTES)
        val recoveryKek = deriveKek(recoveryKey, recoverySalt)
        val wrappedRecovery = wrapKey(dek, recoveryKek)
        recoveryKek.fill(0)

        val encoder = Base64.getEncoder()
        val config = VaultConfig(
            saltB64 = encoder.encodeToString(pwSalt),
            wrappedDekPwB64 = wrappedPw,
            recoverySaltB64 = encoder.encodeToString(recoverySalt),
            wrappedDekRecoveryB64 = wrappedRecovery,
            autoUnlockEnabled = true
        )
        return CreatedVault(dek, config, recoveryKey)
    }

    fun unlockWithPassword(config: VaultConfig, masterPassword: String): ByteArray {
        val salt = Base64.getDecoder().decode(config.saltB64)
        val kek = deriveKek(masterPassword, salt)
        return try {
            unwrapKey(config.wrappedDekPwB64, kek)
        } finally {
            kek.fill(0)
        }
    }

    fun unlockWithRecoveryKey(
        config: VaultConfig,
        recoveryKey: String,
        newPassword: String? = null
    ): Pair<ByteArray, VaultConfig> {
        val normalizedRk = recoveryKey.trim().uppercase()
        val recSalt = Base64.getDecoder().decode(config.recoverySaltB64)
        val recKek = deriveKek(normalizedRk, recSalt)
        val dek = try {
            unwrapKey(config.wrappedDekRecoveryB64, recKek)
        } finally {
            recKek.fill(0)
        }

        if (newPassword == null) {
            return dek to config
        }
        require(newPassword.length >= 8) {
            "A nova Master Password deve ter pelo menos 8 caracteres."
        }
        val newSalt = randomBytes(SALT_LEN_BYTES)
        val newKek = deriveKek(newPassword, newSalt)
        val newWrapped = try {
            wrapKey(dek, newKek)
        } finally {
            newKek.fill(0)
        }
        val updatedConfig = config.copy(
            saltB64 = Base64.getEncoder().encodeToString(newSalt),
            wrappedDekPwB64 = newWrapped
        )
        return dek to updatedConfig
    }

    fun changePassword(
        config: VaultConfig,
        currentPassword: String,
        newPassword: String
    ): Pair<ByteArray, VaultConfig> {
        require(newPassword.length >= 8) {
            "A nova Master Password deve ter pelo menos 8 caracteres."
        }
        val dek = unlockWithPassword(config, currentPassword)
        val newSalt = randomBytes(SALT_LEN_BYTES)
        val newKek = deriveKek(newPassword, newSalt)
        val newWrapped = try {
            wrapKey(dek, newKek)
        } finally {
            newKek.fill(0)
        }
        val updatedConfig = config.copy(
            saltB64 = Base64.getEncoder().encodeToString(newSalt),
            wrappedDekPwB64 = newWrapped
        )
        return dek to updatedConfig
    }

    private fun aesGcmEncrypt(keyBytes: ByteArray, plaintextBytes: ByteArray): String {
        val nonce = randomBytes(NONCE_LEN)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(keyBytes, "AES"),
            GCMParameterSpec(GCM_TAG_BITS, nonce)
        )
        val ciphertext = cipher.doFinal(plaintextBytes)
        val payload = ByteArray(NONCE_LEN + ciphertext.size)
        System.arraycopy(nonce, 0, payload, 0, NONCE_LEN)
        System.arraycopy(ciphertext, 0, payload, NONCE_LEN, ciphertext.size)
        return Base64.getEncoder().encodeToString(payload)
    }

    private fun aesGcmDecrypt(keyBytes: ByteArray, payloadB64: String): ByteArray {
        val payload = Base64.getDecoder().decode(payloadB64)
        if (payload.size <= NONCE_LEN) {
            throw IllegalArgumentException("Invalid encrypted payload length")
        }
        val nonce = payload.copyOfRange(0, NONCE_LEN)
        val ciphertext = payload.copyOfRange(NONCE_LEN, payload.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(keyBytes, "AES"),
            GCMParameterSpec(GCM_TAG_BITS, nonce)
        )
        return cipher.doFinal(ciphertext)
    }
}
