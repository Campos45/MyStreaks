package pt.ipt.mystreaks.ui.auth

import android.content.Context
import android.os.Build
import android.text.InputType
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Toast
import androidx.lifecycle.LifecycleCoroutineScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pt.ipt.mystreaks.R
import pt.ipt.mystreaks.sync.KeyBundleCheckResult
import pt.ipt.mystreaks.sync.SyncManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object VaultAuthDialogs {

    fun showUnlockVaultDialog(
        context: Context,
        scope: LifecycleCoroutineScope,
        syncManager: SyncManager,
        onUnlocked: () -> Unit
    ) {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }
        val etSecret = EditText(context).apply {
            hint = "Master Password"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val cbRecovery = CheckBox(context).apply {
            text = "Usar Recovery Key em vez da Master Password"
        }
        val etNewPw = EditText(context).apply {
            hint = "Nova Master Password (opcional, 8+ chars)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            visibility = View.GONE
        }
        cbRecovery.setOnCheckedChangeListener { _, isChecked ->
            etSecret.hint = if (isChecked) "Recovery Key (XXXX-XXXX-...)" else "Master Password"
            etSecret.inputType = if (isChecked) {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            } else {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
            etNewPw.visibility = if (isChecked) View.VISIBLE else View.GONE
        }

        container.addView(etSecret)
        container.addView(cbRecovery)
        container.addView(etNewPw)

        MaterialAlertDialogBuilder(context)
            .setTitle("Desbloquear Cofre E2EE")
            .setMessage("Introduz a Master Password (ou Recovery Key) usada neste cofre para desencriptar os teus dados.")
            .setView(container)
            .setPositiveButton("Desbloquear") { _, _ ->
                val secret = etSecret.text.toString()
                val useRecovery = cbRecovery.isChecked
                val newPw = etNewPw.text.toString().takeIf { useRecovery && it.isNotBlank() }

                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            if (useRecovery) {
                                syncManager.unlockWithRecoveryKey(secret, newPw)
                            } else {
                                syncManager.unlockWithMasterPassword(secret)
                            }
                        }
                        onUnlocked()
                    } catch (e: Exception) {
                        Toast.makeText(context, "Erro: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    fun showCreateVaultDialog(
        context: Context,
        scope: LifecycleCoroutineScope,
        syncManager: SyncManager,
        onCreated: () -> Unit
    ) {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }
        val etPw = EditText(context).apply {
            hint = "Master Password (mínimo 8 caracteres)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val etConfirm = EditText(context).apply {
            hint = "Confirmar Master Password"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        container.addView(etPw)
        container.addView(etConfirm)

        MaterialAlertDialogBuilder(context)
            .setTitle("Criar Cofre E2EE")
            .setMessage("Ainda não existe cofre no servidor para esta conta. Cria a tua Master Password Zero-Knowledge.")
            .setView(container)
            .setPositiveButton("Criar") { _, _ ->
                val pw = etPw.text.toString()
                val confirm = etConfirm.text.toString()
                if (pw.length < 8) {
                    Toast.makeText(context, "A password deve ter pelo menos 8 caracteres.", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                if (pw != confirm) {
                    Toast.makeText(context, "As passwords não coincidem.", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                scope.launch {
                    try {
                        val rk = withContext(Dispatchers.IO) {
                            syncManager.setupNewVault(pw)
                        }
                        MaterialAlertDialogBuilder(context)
                            .setTitle("Guarda a tua Recovery Key")
                            .setMessage("Se perderes a Master Password, esta chave é a única forma de recuperar os teus dados:\n\n$rk")
                            .setPositiveButton("Já guardei") { _, _ -> onCreated() }
                            .setCancelable(false)
                            .show()
                    } catch (e: Exception) {
                        Toast.makeText(context, "Erro: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    fun showLocalAccountAuthDialog(
        context: Context,
        scope: LifecycleCoroutineScope,
        syncManager: SyncManager,
        serverUrl: String,
        onAuthenticated: (KeyBundleCheckResult) -> Unit
    ) {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }
        val rg = RadioGroup(context).apply {
            orientation = RadioGroup.HORIZONTAL
        }
        val rbLogin = RadioButton(context).apply {
            text = "Entrar"
            isChecked = true
        }
        val rbRegister = RadioButton(context).apply {
            text = "Criar Conta Local"
        }
        rg.addView(rbLogin)
        rg.addView(rbRegister)

        val etUrl = EditText(context).apply {
            hint = "URL Servidor (ex: http://100.x.y.z:8443)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(serverUrl.ifBlank { syncManager.store.getServerUrl() })
        }
        val etUser = EditText(context).apply {
            hint = "Nome de utilizador"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        }
        val etPw = EditText(context).apply {
            hint = "Password da conta (mín. 8 caracteres)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }

        container.addView(rg)
        container.addView(etUrl)
        container.addView(etUser)
        container.addView(etPw)

        val initialUrl = serverUrl.ifBlank { syncManager.store.getServerUrl() }
        if (initialUrl.isNotBlank()) {
            scope.launch {
                val cfg = withContext(Dispatchers.IO) { syncManager.fetchAuthConfig(initialUrl) }
                if (cfg != null && !cfg.localRegistrationEnabled) {
                    rbRegister.visibility = View.GONE
                    rbLogin.isChecked = true
                }
            }
        }

        MaterialAlertDialogBuilder(context)
            .setTitle("Conta no Servidor CasaOS")
            .setMessage("Os teus hábitos e tarefas continuam encriptados Zero-Knowledge; a conta gere a sessão no teu servidor.")
            .setView(container)
            .setPositiveButton("Continuar") { _, _ ->
                val url = etUrl.text.toString().trim()
                val user = etUser.text.toString().trim()
                val pw = etPw.text.toString()
                val isRegister = rbRegister.isChecked
                if (url.isBlank() || user.isBlank() || pw.isBlank()) {
                    Toast.makeText(context, "Preenche todos os campos.", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                if (isRegister && pw.length < 8) {
                    Toast.makeText(context, "A password deve ter pelo menos 8 caracteres.", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "Android" }
                scope.launch {
                    try {
                        val res = withContext(Dispatchers.IO) {
                            syncManager.authenticateLocalAccount(url, user, pw, isRegister, deviceName)
                        }
                        onAuthenticated(res)
                    } catch (e: Exception) {
                        Toast.makeText(context, "Erro: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    fun showLocalCheckpointsDialog(
        context: Context,
        scope: LifecycleCoroutineScope,
        syncManager: SyncManager,
        onRestored: () -> Unit
    ) {
        val list = syncManager.listLocalCheckpoints()
        val fmt = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())

        if (list.isEmpty()) {
            MaterialAlertDialogBuilder(context)
                .setTitle("Pontos de Restauro Locais")
                .setMessage("Ainda não existem checkpoints locais guardados.\nPodes criar um snapshot encriptado agora antes de sincronizar.")
                .setPositiveButton("+ Criar Agora") { _, _ ->
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                syncManager.saveLocalCheckpoint("Checkpoint manual nas Definições")
                            }
                            Toast.makeText(context, "Ponto de restauro guardado!", Toast.LENGTH_SHORT).show()
                        } catch (e: Exception) {
                            Toast.makeText(context, "Erro: ${e.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                }
                .setNegativeButton(R.string.ok, null)
                .show()
            return
        }

        val labels = list.map { cp ->
            val kb = (cp.sizeBytes / 1024L).coerceAtLeast(1L)
            "${cp.reason}\n${fmt.format(Date(cp.createdAt))} • $kb KB (tocar para restaurar)"
        }.toTypedArray()

        MaterialAlertDialogBuilder(context)
            .setTitle("Pontos de Restauro Locais")
            .setItems(labels) { _, idx ->
                val cp = list[idx]
                MaterialAlertDialogBuilder(context)
                    .setTitle("Restaurar Checkpoint?")
                    .setMessage("Restaurar '${cp.reason}' (${fmt.format(Date(cp.createdAt))})?\nOs dados restaurados serão marcados para sincronização.")
                    .setPositiveButton("Restaurar") { _, _ ->
                        scope.launch {
                            try {
                                val stats = withContext(Dispatchers.IO) {
                                    syncManager.restoreLocalCheckpoint(cp.id)
                                }
                                Toast.makeText(
                                    context,
                                    "Restaurado: ${stats.streaks} streaks, ${stats.tasks} tarefas, ${stats.lists} listas.",
                                    Toast.LENGTH_LONG
                                ).show()
                                onRestored()
                            } catch (e: Exception) {
                                Toast.makeText(context, "Erro: ${e.message}", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
            }
            .setPositiveButton("+ Criar Agora") { _, _ ->
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            syncManager.saveLocalCheckpoint("Checkpoint manual nas Definições")
                        }
                        Toast.makeText(context, "Ponto de restauro guardado!", Toast.LENGTH_SHORT).show()
                    } catch (e: Exception) {
                        Toast.makeText(context, "Erro: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton(R.string.ok, null)
            .show()
    }
}
