package pt.ipt.mystreaks

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import pt.ipt.mystreaks.sync.CryptoManager
import java.util.Base64

class CryptoManagerTest {

    @Test
    fun deterministicSyncId_isStableNormalizedAndMatchesUuidV5() {
        val a = CryptoManager.deterministicSyncId("streak", "  Ler 20 Páginas ")
        val b = CryptoManager.deterministicSyncId("streak", "ler 20 páginas")
        val c = CryptoManager.deterministicSyncId("task", "ler 20 páginas")

        assertEquals(a, b)
        assertNotEquals(a, c)
        // Version 5 UUID has '5' in the 13th hex char (index 14 with hyphens)
        assertEquals('5', a[14])
    }

    @Test
    fun createVault_unlockWithPasswordAndRecoveryKey_preservesDek() {
        val created = CryptoManager.createVault("PasswordSegura123")
        assertEquals(32, created.dek.size)
        assertTrue(created.recoveryKey.contains("-"))

        val unlocked = CryptoManager.unlockWithPassword(created.vaultConfig, "PasswordSegura123")
        assertArrayEquals(created.dek, unlocked)

        var wrongPwFailed = false
        try {
            CryptoManager.unlockWithPassword(created.vaultConfig, "Errada123")
        } catch (_: IllegalArgumentException) {
            wrongPwFailed = true
        }
        assertTrue(wrongPwFailed)

        val (recoveredDek, updatedConfig) = CryptoManager.unlockWithRecoveryKey(
            created.vaultConfig,
            "  ${created.recoveryKey.lowercase()}  ",
            newPassword = "NovaPassword456"
        )
        assertArrayEquals(created.dek, recoveredDek)

        val unlockedWithNewPw = CryptoManager.unlockWithPassword(updatedConfig, "NovaPassword456")
        assertArrayEquals(created.dek, unlockedWithNewPw)
    }

    @Test
    fun encryptAndDecryptE2eePayload_usesNonce12PlusCiphertextAndTag16() {
        val dek = CryptoManager.randomBytes(32)
        val plaintext = """{"sync_id":"abc","name":"Teste 🚀"}"""
        val b64 = CryptoManager.encryptE2eePayload(dek, plaintext)

        val raw = Base64.getDecoder().decode(b64)
        // 12-byte nonce + plaintext UTF-8 bytes + 16-byte GCM tag
        assertEquals(12 + plaintext.toByteArray(Charsets.UTF_8).size + 16, raw.size)

        val decrypted = CryptoManager.decryptE2eePayload(dek, b64)
        assertEquals(plaintext, decrypted)

        val wrongDek = CryptoManager.randomBytes(32)
        var wrongDekFailed = false
        try {
            CryptoManager.decryptE2eePayload(wrongDek, b64)
        } catch (_: IllegalStateException) {
            wrongDekFailed = true
        }
        assertTrue(wrongDekFailed)
    }
}
