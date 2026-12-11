package pt.ipt.mystreaks.ui.auth

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import pt.ipt.mystreaks.R
import pt.ipt.mystreaks.databinding.ActivityWelcomeAuthBinding
import pt.ipt.mystreaks.sync.GoogleSignInHelper
import pt.ipt.mystreaks.sync.KeyBundleCheckResult
import pt.ipt.mystreaks.sync.ServerTlsException
import pt.ipt.mystreaks.sync.SyncManager

class WelcomeAuthActivity : AppCompatActivity() {

    private lateinit var binding: ActivityWelcomeAuthBinding
    private lateinit var syncManager: SyncManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityWelcomeAuthBinding.inflate(layoutInflater)
        setContentView(binding.root)

        syncManager = SyncManager(this)
        binding.etWelcomeServerUrl.setText(syncManager.store.getServerUrl())
        binding.etWelcomeClientId.setText(syncManager.store.getGoogleClientId())

        binding.btnWelcomeAdvanced.setOnClickListener {
            val vis = binding.tilWelcomeClientId.visibility == View.VISIBLE
            binding.tilWelcomeClientId.visibility = if (vis) View.GONE else View.VISIBLE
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
            syncManager.store.setOfflineModeChosen(true)
            setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_AUTHENTICATED, false))
            finish()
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

    private fun showError(msg: String) {
        binding.tvWelcomeError.visibility = View.VISIBLE
        binding.tvWelcomeError.text = msg
    }

    private fun handleKeyBundleResult(res: KeyBundleCheckResult) {
        val finishAuthed: () -> Unit = {
            setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_AUTHENTICATED, true))
            finish()
        }
        when (res) {
            is KeyBundleCheckResult.ExistingVault -> {
                VaultAuthDialogs.showUnlockVaultDialog(
                    context = this,
                    scope = lifecycleScope,
                    syncManager = syncManager,
                    onUnlocked = finishAuthed
                )
            }
            KeyBundleCheckResult.NoVaultOnServer -> {
                VaultAuthDialogs.showCreateVaultDialog(
                    context = this,
                    scope = lifecycleScope,
                    syncManager = syncManager,
                    onCreated = finishAuthed
                )
            }
        }
    }

    companion object {
        const val EXTRA_AUTHENTICATED = "EXTRA_AUTHENTICATED"
    }
}
