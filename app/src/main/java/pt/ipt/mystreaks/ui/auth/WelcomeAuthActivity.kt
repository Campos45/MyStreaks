package pt.ipt.mystreaks.ui.auth

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pt.ipt.mystreaks.R
import pt.ipt.mystreaks.data.BackupJsonParser
import pt.ipt.mystreaks.databinding.ActivityWelcomeAuthBinding
import pt.ipt.mystreaks.sync.GoogleSignInHelper
import pt.ipt.mystreaks.sync.KeyBundleCheckResult
import pt.ipt.mystreaks.sync.ServerTlsException
import pt.ipt.mystreaks.sync.SyncManager
import java.io.InputStreamReader

class WelcomeAuthActivity : AppCompatActivity() {

    private lateinit var binding: ActivityWelcomeAuthBinding
    private lateinit var syncManager: SyncManager
    private var pendingBackupJson: String? = null

    private val importBackupLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri ?: return@registerForActivityResult
        lifecycleScope.launch {
            try {
                val (json, summaryText) = withContext(Dispatchers.IO) {
                    val input = contentResolver.openInputStream(uri)
                        ?: throw IllegalStateException("Não foi possível ler o ficheiro.")
                    val raw = InputStreamReader(input).use { it.readText() }
                    val parsed = BackupJsonParser.parse(raw, Gson())
                    val sCount = parsed.streaks?.size ?: 0
                    val tCount = parsed.tasks?.size ?: 0
                    val lCount = parsed.lists?.size ?: 0
                    val dCount = parsed.diaryEntries?.size ?: 0
                    raw to "Backup pronto: $sCount streaks, $tCount tarefas, $lCount notas, $dCount diários (toca p/ limpar)"
                }
                pendingBackupJson = json
                binding.tvWelcomeBackupStatus.visibility = View.VISIBLE
                binding.tvWelcomeBackupStatus.text = summaryText
            } catch (e: Exception) {
                pendingBackupJson = null
                binding.tvWelcomeBackupStatus.visibility = View.GONE
                showError("Backup JSON inválido: ${e.message}")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityWelcomeAuthBinding.inflate(layoutInflater)
        setContentView(binding.root)

        syncManager = SyncManager(this)
        binding.etWelcomeServerUrl.setText(syncManager.store.getServerUrl())
        binding.etWelcomeClientId.setText(syncManager.store.getGoogleClientId())
        updateHttpWarning(syncManager.store.getServerUrl())
        binding.etWelcomeServerUrl.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) {
                updateHttpWarning(s?.toString().orEmpty())
            }
        })

        binding.btnWelcomeAdvanced.setOnClickListener {
            val vis = binding.tilWelcomeClientId.visibility == View.VISIBLE
            binding.tilWelcomeClientId.visibility = if (vis) View.GONE else View.VISIBLE
        }

        binding.btnWelcomeImportBackup.setOnClickListener {
            importBackupLauncher.launch(arrayOf("application/json", "*/*"))
        }

        binding.tvWelcomeBackupStatus.setOnClickListener {
            pendingBackupJson = null
            binding.tvWelcomeBackupStatus.visibility = View.GONE
        }

        binding.btnWelcomeGoogle.setOnClickListener {
            startGoogleLogin()
        }

        binding.btnWelcomeLocalAccount.setOnClickListener {
            val url = binding.etWelcomeServerUrl.text?.toString()?.trim().orEmpty()
            VaultAuthDialogs.showLocalAccountAuthDialog(
                context = this,
                scope = lifecycleScope,
                syncManager = syncManager,
                serverUrl = url
            ) { result ->
                handleKeyBundleResult(result)
            }
        }

        binding.btnWelcomeOffline.setOnClickListener {
            completeAndFinish(authenticated = false)
        }
    }

    private fun startGoogleLogin() {
        val rawUrl = binding.etWelcomeServerUrl.text?.toString()?.trim().orEmpty()
        if (rawUrl.isBlank()) {
            showError("Indica o URL do servidor CasaOS/Tailscale (ex: http://100.x.y.z:8443).")
            return
        }
        val cleanUrl = syncManager.normalizeServerUrl(rawUrl)
        binding.etWelcomeServerUrl.setText(cleanUrl)
        val manualCid = if (binding.tilWelcomeClientId.visibility == View.VISIBLE) {
            binding.etWelcomeClientId.text?.toString()?.trim()
        } else {
            null
        }

        binding.tvWelcomeError.visibility = View.GONE
        binding.btnWelcomeGoogle.isEnabled = false

        lifecycleScope.launch {
            try {
                val res = GoogleSignInHelper.signInAndCheckVault(
                    activity = this@WelcomeAuthActivity,
                    syncManager = syncManager,
                    serverUrl = cleanUrl,
                    manualClientId = manualCid
                )
                handleKeyBundleResult(res)
            } catch (_: GetCredentialCancellationException) {
                Toast.makeText(this@WelcomeAuthActivity, "Login cancelado.", Toast.LENGTH_SHORT).show()
            } catch (e: ServerTlsException) {
                showTlsOrSwitchDialog(cleanUrl, e.message ?: "Erro HTTPS/TLS")
            } catch (e: Exception) {
                showError(e.message ?: e.javaClass.simpleName)
            } finally {
                binding.btnWelcomeGoogle.isEnabled = true
            }
        }
    }

    private fun showTlsOrSwitchDialog(failedUrl: String, message: String) {
        showError(message)
        if (!failedUrl.startsWith("https://")) return
        val withoutScheme = failedUrl.removePrefix("https://")
        val httpCandidate = if (withoutScheme.contains(":")) {
            "http://$withoutScheme"
        } else {
            "http://$withoutScheme:8443"
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Falha HTTPS/TLS")
            .setMessage("$message\n\nQueres tentar por HTTP ($httpCandidate)?")
            .setPositiveButton("Tentar HTTP") { _, _ ->
                binding.etWelcomeServerUrl.setText(httpCandidate)
                startGoogleLogin()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun updateHttpWarning(rawUrl: String) {
        val clean = rawUrl.trim().lowercase()
        val isPlainNonLocal = clean.startsWith("http://") &&
            !clean.startsWith("http://localhost") &&
            !clean.startsWith("http://127.0.0.1")
        binding.tilWelcomeServerUrl.helperText = if (isPlainNonLocal) {
            "Ligação HTTP sem TLS — usar apenas dentro da VPN Tailscale."
        } else {
            null
        }
    }

    private fun showError(msg: String) {
        binding.tvWelcomeError.visibility = View.VISIBLE
        binding.tvWelcomeError.text = msg
    }

    private fun completeAndFinish(authenticated: Boolean) {
        val backupJson = pendingBackupJson
        if (backupJson.isNullOrBlank()) {
            if (!authenticated) syncManager.store.setOfflineModeChosen(true)
            setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_AUTHENTICATED, authenticated))
            finish()
            return
        }

        binding.btnWelcomeOffline.isEnabled = false
        binding.btnWelcomeGoogle.isEnabled = false
        lifecycleScope.launch {
            try {
                val stats = withContext(Dispatchers.IO) {
                    syncManager.restoreBackupJson(backupJson)
                }
                Toast.makeText(
                    this@WelcomeAuthActivity,
                    "Base inicial importada: ${stats.streaks} streaks, ${stats.tasks} tarefas, ${stats.lists} listas!",
                    Toast.LENGTH_LONG
                ).show()
                if (!authenticated) syncManager.store.setOfflineModeChosen(true)
                setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_AUTHENTICATED, authenticated))
                finish()
            } catch (e: Exception) {
                showError("Falha ao importar backup: ${e.message}")
                binding.btnWelcomeOffline.isEnabled = true
                binding.btnWelcomeGoogle.isEnabled = true
            }
        }
    }

    private fun handleKeyBundleResult(res: KeyBundleCheckResult) {
        when (res) {
            is KeyBundleCheckResult.ExistingVault -> {
                VaultAuthDialogs.showUnlockVaultDialog(
                    context = this,
                    scope = lifecycleScope,
                    syncManager = syncManager,
                    onUnlocked = { completeAndFinish(authenticated = true) }
                )
            }
            KeyBundleCheckResult.NoVaultOnServer -> {
                VaultAuthDialogs.showCreateVaultDialog(
                    context = this,
                    scope = lifecycleScope,
                    syncManager = syncManager,
                    onCreated = { completeAndFinish(authenticated = true) }
                )
            }
        }
    }

    companion object {
        const val EXTRA_AUTHENTICATED = "EXTRA_AUTHENTICATED"
    }
}
