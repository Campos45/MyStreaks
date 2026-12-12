package pt.ipt.mystreaks.ui.settings

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Observer
import androidx.lifecycle.asLiveData
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pt.ipt.mystreaks.R
import pt.ipt.mystreaks.data.AppDatabase
import pt.ipt.mystreaks.data.MyFullBackup
import pt.ipt.mystreaks.data.model.Tag
import pt.ipt.mystreaks.databinding.FragmentSettingsBinding
import pt.ipt.mystreaks.sync.GoogleSignInHelper
import pt.ipt.mystreaks.sync.KeyBundleCheckResult
import pt.ipt.mystreaks.sync.SyncManager
import pt.ipt.mystreaks.ui.auth.VaultAuthDialogs
import pt.ipt.mystreaks.ui.logs.LogsActivity
import pt.ipt.mystreaks.ui.main.MainActivity
import pt.ipt.mystreaks.ui.medals.MedalsActivity
import pt.ipt.mystreaks.utils.AlarmScheduler
import pt.ipt.mystreaks.utils.AppPreferences
import pt.ipt.mystreaks.utils.HexagonColorPickerView
import pt.ipt.mystreaks.utils.setInfoTooltip
import pt.ipt.mystreaks.widget.DiaryWidgetProvider
import pt.ipt.mystreaks.widget.StreakWidgetProvider
import java.io.InputStreamReader
import java.io.OutputStreamWriter

class SettingsFragment : Fragment(R.layout.fragment_settings) {

    private var _binding: FragmentSettingsBinding? = null
    private val binding get() = _binding!!

    private val tagViewModel: TagViewModel by activityViewModels()
    private val database by lazy { AppDatabase.getDatabase(requireContext().applicationContext) }
    private val syncManager by lazy { SyncManager(requireContext().applicationContext) }
    private val gson = Gson()

    private val exportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri?.let {
            val appContext = context?.applicationContext ?: return@let
            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val streaks = database.streakDao().getAllStreaksSync()
                    val tasks = database.taskDao().getAllTasksSync()
                    val lists = database.myListDao().getAllListsSync()
                    val tags = database.tagDao().getAllTagsSyncList()
                    val diaryEntries = database.diaryDao().getAllEntriesSync()

                    val backup = MyFullBackup(streaks, tasks, lists, tags, diaryEntries)
                    val json = gson.toJson(backup)

                    val os = appContext.contentResolver.openOutputStream(it)
                        ?: throw IllegalStateException("Não foi possível abrir o ficheiro para escrita.")
                    os.use { stream ->
                        OutputStreamWriter(stream).use { writer -> writer.write(json) }
                    }
                    withContext(Dispatchers.Main) {
                        if (!isAdded) return@withContext
                        Toast.makeText(requireContext(), "Backup exportado! 📤", Toast.LENGTH_SHORT).show()
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        if (!isAdded) return@withContext
                        Toast.makeText(requireContext(), "Erro: ${e.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private val importLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            val appContext = context?.applicationContext ?: return@let
            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val input = appContext.contentResolver.openInputStream(it)
                        ?: throw IllegalStateException("Não foi possível abrir o ficheiro.")
                    val json = InputStreamReader(input).use { reader -> reader.readText() }
                    syncManager.restoreBackupJson(json)

                    withContext(Dispatchers.Main) {
                        if (!isAdded) return@withContext
                        Toast.makeText(requireContext(), "Importado com sucesso e Alarmes reativados! 📥⏰", Toast.LENGTH_LONG).show()
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        if (!isAdded) return@withContext
                        val detail = e.localizedMessage?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
                        Toast.makeText(requireContext(), "Erro ao importar: $detail", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        _binding = FragmentSettingsBinding.bind(view)

        // Dark Mode Switch
        val isDark = AppPreferences.isDarkMode(requireContext())
        binding.switchDarkMode.isChecked = isDark
        binding.switchDarkMode.setOnCheckedChangeListener { _, isChecked ->
            AppPreferences.setDarkMode(requireContext(), isChecked)
        }
        binding.btnDarkMode.setOnClickListener {
            binding.switchDarkMode.toggle()
        }

        // Language Selector
        val currentLangCode = AppPreferences.getLanguage(requireContext())
        binding.tvCurrentLanguage.text = AppPreferences.getLanguageDisplayName(currentLangCode)
        binding.btnLanguage.setOnClickListener {
            showLanguageSelectorDialog()
        }

        binding.btnManageTagsStreaks.setOnClickListener { showManageTagsDialog("S") }
        binding.btnManageTagsTasks.setOnClickListener { showManageTagsDialog("T") }
        binding.btnManageTagsLists.setOnClickListener { showManageTagsDialog("L") }
        binding.btnMedals.setOnClickListener { startActivity(Intent(requireContext(), MedalsActivity::class.java)) }
        binding.btnLogs.setOnClickListener { startActivity(Intent(requireContext(), LogsActivity::class.java)) }

        fun refreshDiaryReminderLabel() {
            val h = AppPreferences.getDiaryReminderHour(requireContext())
            val m = AppPreferences.getDiaryReminderMinute(requireContext())
            binding.tvDiaryReminderTime.text = String.format("%02d:%02d", h, m)
        }
        refreshDiaryReminderLabel()
        binding.btnDiaryReminder.setOnClickListener {
            val curH = AppPreferences.getDiaryReminderHour(requireContext())
            val curM = AppPreferences.getDiaryReminderMinute(requireContext())
            android.app.TimePickerDialog(requireContext(), { _, hourOfDay, minute ->
                AppPreferences.setDiaryReminderTime(requireContext(), hourOfDay, minute)
                pt.ipt.mystreaks.services.DiaryAlarmReceiver.scheduleDailyReminder(requireContext())
                refreshDiaryReminderLabel()
                Toast.makeText(requireContext(), getString(R.string.diary_reminder_updated, hourOfDay, minute), Toast.LENGTH_SHORT).show()
            }, curH, curM, true).show()
        }

        binding.btnTrash.setOnClickListener { showTrashDialog() }

        binding.btnExportData.setOnClickListener {
            val options = arrayOf("📤 Exportar Backup", "📥 Importar Backup")
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Backup")
                .setItems(options) { _, which ->
                    if (which == 0) exportLauncher.launch("MyStreaks_Backup.json")
                    else importLauncher.launch(arrayOf("application/json", "*/*"))
                }.show()
        }

        setupSyncSection()

        // Tooltips informativos nos botões das Definições
        binding.btnDarkMode.setInfoTooltip(R.string.tooltip_dark_mode)
        binding.switchDarkMode.setInfoTooltip(R.string.tooltip_dark_mode)
        binding.btnLanguage.setInfoTooltip(R.string.tooltip_language)
        binding.btnMedals.setInfoTooltip(R.string.tooltip_medals)
        binding.btnLogs.setInfoTooltip(R.string.tooltip_logs)
        binding.btnExportData.setInfoTooltip(R.string.tooltip_backup)
        binding.btnManageTagsStreaks.setInfoTooltip(R.string.tooltip_manage_tags)
        binding.btnManageTagsTasks.setInfoTooltip(R.string.tooltip_manage_tags)
        binding.btnManageTagsLists.setInfoTooltip(R.string.tooltip_manage_tags)
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null) {
            refreshSyncUI()
        }
    }

    private fun setupSyncSection() {
        val store = syncManager.store
        binding.etSyncServerUrl.setText(store.getServerUrl())
        binding.etGoogleClientId.setText(store.getGoogleClientId())

        refreshSyncUI()

        database.syncConflictDao().getUnresolvedCountFlow().asLiveData().observe(viewLifecycleOwner) { count ->
            val pending = count ?: 0
            if (pending > 0) {
                binding.btnResolveConflicts.visibility = View.VISIBLE
                binding.btnResolveConflicts.text = getString(R.string.sync_resolve_conflicts, pending)
            } else {
                binding.btnResolveConflicts.visibility = View.GONE
            }
        }

        binding.btnGoogleSignIn.setOnClickListener {
            startGoogleSignIn()
        }

        binding.btnLocalAccountSignIn.setOnClickListener {
            val typedUrl = binding.etSyncServerUrl.text?.toString()?.trim().orEmpty()
            VaultAuthDialogs.showLocalAccountAuthDialog(
                context = requireContext(),
                scope = viewLifecycleOwner.lifecycleScope,
                syncManager = syncManager,
                serverUrl = typedUrl
            ) { result ->
                refreshSyncUI()
                handleKeyBundleState(result)
            }
        }

        binding.btnOpenWelcomeAuth.setOnClickListener {
            (activity as? MainActivity)?.launchWelcomeLogin()
        }

        binding.btnToggleAdvancedOAuth.setOnClickListener {
            val isVis = binding.tilServerUrl.visibility == View.VISIBLE
            binding.tilServerUrl.visibility = if (isVis) View.GONE else View.VISIBLE
            binding.tilGoogleClientId.visibility = if (isVis) View.GONE else View.VISIBLE
        }

        binding.btnUnlockVault.setOnClickListener {
            openUnlockVaultDialog()
        }

        binding.btnSyncPreview.setOnClickListener {
            val url = binding.etSyncServerUrl.text?.toString()?.trim().orEmpty()
            if (url.isNotBlank()) store.saveServerUrl(syncManager.normalizeServerUrl(url))
            openSyncPreviewDialog()
        }

        binding.btnSyncNow.setOnClickListener {
            val url = binding.etSyncServerUrl.text?.toString()?.trim().orEmpty()
            if (url.isNotBlank()) store.saveServerUrl(syncManager.normalizeServerUrl(url))
            performSyncNow()
        }

        binding.btnResolveConflicts.setOnClickListener {
            openConflictsDialog()
        }

        binding.btnServerBackups.setOnClickListener {
            val url = binding.etSyncServerUrl.text?.toString()?.trim().orEmpty()
            if (url.isNotBlank()) store.saveServerUrl(syncManager.normalizeServerUrl(url))
            showServerBackupsDialog()
        }

        binding.btnLocalCheckpoints.setOnClickListener {
            VaultAuthDialogs.showLocalCheckpointsDialog(
                context = requireContext(),
                scope = viewLifecycleOwner.lifecycleScope,
                syncManager = syncManager
            ) {
                refreshSyncUI()
            }
        }

        binding.btnLockVault.setOnClickListener {
            store.lockVault()
            SyncManager.cancelPeriodicSync(requireContext())
            refreshSyncUI()
            Toast.makeText(requireContext(), "Cofre bloqueado.", Toast.LENGTH_SHORT).show()
        }

        binding.btnLogoutSync.setOnClickListener {
            val appContext = requireContext().applicationContext
            viewLifecycleOwner.lifecycleScope.launch {
                withContext(Dispatchers.IO) { syncManager.logoutFromServer() }
                SyncManager.cancelPeriodicSync(appContext)
                if (!isAdded) return@launch
                refreshSyncUI()
                Toast.makeText(requireContext(), "Conta desligada.", Toast.LENGTH_SHORT).show()
                (activity as? MainActivity)?.launchWelcomeLogin()
            }
        }

        binding.btnDeleteAccount.setOnClickListener {
            showDeleteAccountDialog()
        }

        binding.btnChangeMasterPw.setOnClickListener {
            showChangeMasterPasswordDialog()
        }

        binding.btnSyncDevices.setOnClickListener {
            showDevicesDialog()
        }
    }

    private fun refreshSyncUI() {
        if (_binding == null) return
        val store = syncManager.store
        val authed = store.isAuthenticated()
        val unlocked = store.isVaultUnlocked()

        if (!authed) {
            val savedUrl = store.getServerUrl()
            binding.tvSyncStatus.text = if (savedUrl.isNotBlank()) {
                "Pronto para iniciar sessão ($savedUrl)"
            } else {
                "Sincronização desligada"
            }
            binding.btnGoogleSignIn.visibility = View.VISIBLE
            binding.btnLocalAccountSignIn.visibility = View.VISIBLE
            binding.layoutSyncUnauthedFooter.visibility = View.VISIBLE
            binding.layoutSyncAuthedActions.visibility = View.GONE
        } else {
            val email = store.getEmail() ?: "Conta"
            val rev = store.getLastRevision()
            val vaultState = if (unlocked) "Cofre desbloqueado" else "Cofre bloqueado"
            val tlsWarn = if (store.getServerUrl().startsWith("http://")) " (HTTP)" else ""
            binding.tvSyncStatus.text = "$email • rev $rev • $vaultState$tlsWarn"
            binding.btnGoogleSignIn.visibility = View.GONE
            binding.btnLocalAccountSignIn.visibility = View.GONE
            binding.tilServerUrl.visibility = View.GONE
            binding.tilGoogleClientId.visibility = View.GONE
            binding.layoutSyncUnauthedFooter.visibility = View.GONE
            binding.layoutSyncAuthedActions.visibility = View.VISIBLE
            binding.btnUnlockVault.visibility = if (unlocked) View.GONE else View.VISIBLE
            binding.btnSyncPreview.visibility = if (unlocked) View.VISIBLE else View.GONE
            binding.btnSyncNow.visibility = if (unlocked) View.VISIBLE else View.GONE
            binding.btnLocalCheckpoints.visibility = if (unlocked) View.VISIBLE else View.GONE
            binding.btnLockVault.visibility = if (unlocked) View.VISIBLE else View.GONE
            binding.btnChangeMasterPw.visibility = if (unlocked) View.VISIBLE else View.GONE
        }
    }

    private fun startGoogleSignIn() {
        val typedUrl = binding.etSyncServerUrl.text?.toString()?.trim().orEmpty()
        val candidateUrl = typedUrl.ifBlank { syncManager.store.getServerUrl() }
        if (candidateUrl.isBlank()) {
            promptServerUrlThenSignIn()
            return
        }
        executeGoogleSignIn(syncManager.normalizeServerUrl(candidateUrl))
    }

    private fun promptServerUrlThenSignIn() {
        val ctx = requireContext()
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }
        val etUrl = EditText(ctx).apply {
            hint = "http://100.x.y.z:8443 ou https://servidor.ts.net"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        container.addView(etUrl)

        MaterialAlertDialogBuilder(ctx)
            .setTitle("Servidor CasaOS (1.ª vez)")
            .setMessage("Indica o endereço Tailscale do teu servidor MyStreaks. Só precisas de fazer isto uma vez.")
            .setView(container)
            .setPositiveButton("Continuar") { _, _ ->
                val raw = etUrl.text.toString().trim()
                if (raw.isBlank()) {
                    Toast.makeText(ctx, "Endereço inválido.", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val normalized = syncManager.normalizeServerUrl(raw)
                binding.etSyncServerUrl.setText(normalized)
                syncManager.store.saveServerUrl(normalized)
                executeGoogleSignIn(normalized)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun executeGoogleSignIn(serverUrl: String) {
        val manualClientId = if (binding.tilGoogleClientId.visibility == View.VISIBLE) {
            binding.etGoogleClientId.text?.toString()?.trim()
        } else {
            null
        }
        binding.etSyncServerUrl.setText(serverUrl)
        syncManager.store.saveServerUrl(serverUrl)
        binding.btnGoogleSignIn.isEnabled = false

        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val keyBundleState = GoogleSignInHelper.signInAndCheckVault(
                    activity = requireActivity(),
                    syncManager = syncManager,
                    serverUrl = serverUrl,
                    manualClientId = manualClientId
                )
                if (!isAdded) return@launch
                refreshSyncUI()
                handleKeyBundleState(keyBundleState)
            } catch (e: GetCredentialCancellationException) {
                if (isAdded) Toast.makeText(requireContext(), "Login cancelado.", Toast.LENGTH_SHORT).show()
            } catch (e: pt.ipt.mystreaks.sync.ServerTlsException) {
                if (isAdded) showLoginErrorDialog(serverUrl, e.message ?: "Erro HTTPS/TLS", allowHttpSwitch = true)
            } catch (e: Exception) {
                if (isAdded) showLoginErrorDialog(serverUrl, e.message ?: e.javaClass.simpleName, allowHttpSwitch = serverUrl.startsWith("https://"))
            } finally {
                if (_binding != null) binding.btnGoogleSignIn.isEnabled = true
            }
        }
    }

    private fun handleKeyBundleState(keyBundleState: KeyBundleCheckResult) {
        when (keyBundleState) {
            is KeyBundleCheckResult.ExistingVault -> openUnlockVaultDialog()
            KeyBundleCheckResult.NoVaultOnServer -> {
                VaultAuthDialogs.showCreateVaultDialog(
                    context = requireContext(),
                    scope = viewLifecycleOwner.lifecycleScope,
                    syncManager = syncManager
                ) {
                    refreshSyncUI()
                    SyncManager.enqueuePeriodicSync(requireContext())
                    openSyncPreviewDialog()
                }
            }
        }
    }

    private fun openUnlockVaultDialog() {
        VaultAuthDialogs.showUnlockVaultDialog(
            context = requireContext(),
            scope = viewLifecycleOwner.lifecycleScope,
            syncManager = syncManager
        ) {
            refreshSyncUI()
            SyncManager.enqueuePeriodicSync(requireContext())
            openSyncPreviewDialog()
        }
    }

    private fun openSyncPreviewDialog() {
        SyncPreviewDialog.show(
            context = requireContext(),
            scope = viewLifecycleOwner.lifecycleScope,
            syncManager = syncManager,
            onSynced = { res ->
                refreshSyncUI()
                Toast.makeText(
                    requireContext(),
                    "Sync: ${res.pushed} enviados, ${res.pulled} recebidos, ${res.conflictsCreated} conflito(s).",
                    Toast.LENGTH_LONG
                ).show()
                if (res.conflictsCreated > 0) {
                    openConflictsDialog()
                }
            }
        )
    }

    private fun showLoginErrorDialog(
        failedUrl: String,
        message: String,
        allowHttpSwitch: Boolean
    ) {
        if (!isAdded) return
        val ctx = requireContext()
        val builder = MaterialAlertDialogBuilder(ctx)
            .setTitle("Falha ao ligar / autenticar")
            .setMessage("Servidor: $failedUrl\n\n$message")
            .setNegativeButton("Alterar URL") { _, _ ->
                binding.tilServerUrl.visibility = View.VISIBLE
                binding.tilGoogleClientId.visibility = View.VISIBLE
                binding.etSyncServerUrl.requestFocus()
            }
            .setNeutralButton(R.string.cancel, null)

        if (allowHttpSwitch && failedUrl.startsWith("https://")) {
            val withoutScheme = failedUrl.removePrefix("https://")
            val httpCandidate = if (withoutScheme.contains(":")) {
                "http://$withoutScheme"
            } else {
                "http://$withoutScheme:8443"
            }
            builder.setPositiveButton("Tentar HTTP ($httpCandidate)") { _, _ ->
                binding.etSyncServerUrl.setText(httpCandidate)
                syncManager.store.saveServerUrl(httpCandidate)
                refreshSyncUI()
                executeGoogleSignIn(httpCandidate)
            }
        }
        builder.show()
    }

    private fun performSyncNow() {
        if (_binding != null) binding.btnSyncNow.isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val res = withContext(Dispatchers.IO) { syncManager.syncNow() }
                if (!isAdded) return@launch
                refreshSyncUI()
                Toast.makeText(
                    requireContext(),
                    "Sync: ${res.pushed} enviados, ${res.pulled} recebidos, ${res.conflictsCreated} conflito(s).",
                    Toast.LENGTH_LONG
                ).show()
                if (res.conflictsCreated > 0) {
                    openConflictsDialog()
                }
            } catch (e: Exception) {
                if (isAdded) {
                    Toast.makeText(requireContext(), "Erro no sync: ${e.message}", Toast.LENGTH_LONG).show()
                }
            } finally {
                if (_binding != null) binding.btnSyncNow.isEnabled = true
            }
        }
    }

    private fun openConflictsDialog() {
        viewLifecycleOwner.lifecycleScope.launch {
            val conflicts = withContext(Dispatchers.IO) {
                database.syncConflictDao().getUnresolvedConflictsSync()
            }
            if (!isAdded) return@launch
            if (conflicts.isEmpty()) {
                Toast.makeText(requireContext(), "Sem conflitos pendentes.", Toast.LENGTH_SHORT).show()
                return@launch
            }
            SyncConflictsDialog.show(requireContext(), conflicts) { accepted, rejected, merged ->
                viewLifecycleOwner.lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        syncManager.resolveConflicts(accepted, rejected, merged)
                    }
                    if (!isAdded) return@launch
                    Toast.makeText(requireContext(), "Conflitos resolvidos!", Toast.LENGTH_SHORT).show()
                    if (rejected.isNotEmpty() || merged.isNotEmpty()) {
                        performSyncNow()
                    }
                }
            }
        }
    }

    private fun showChangeMasterPasswordDialog() {
        val ctx = requireContext()
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }
        val etCurrent = EditText(ctx).apply {
            hint = "Master Password atual"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val etNew = EditText(ctx).apply {
            hint = "Nova Master Password (8+ chars)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val etConfirm = EditText(ctx).apply {
            hint = "Confirmar nova password"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        container.addView(etCurrent)
        container.addView(etNew)
        container.addView(etConfirm)

        MaterialAlertDialogBuilder(ctx)
            .setTitle("Alterar Master Password")
            .setView(container)
            .setPositiveButton("Atualizar") { _, _ ->
                val cur = etCurrent.text.toString()
                val nw = etNew.text.toString()
                val conf = etConfirm.text.toString()
                if (nw.length < 8) {
                    Toast.makeText(ctx, "A nova password deve ter pelo menos 8 caracteres.", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                if (nw != conf) {
                    Toast.makeText(ctx, "As passwords não coincidem.", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                viewLifecycleOwner.lifecycleScope.launch {
                    try {
                        withContext(Dispatchers.IO) { syncManager.changeMasterPassword(cur, nw) }
                        if (!isAdded) return@launch
                        Toast.makeText(requireContext(), "Master Password atualizada!", Toast.LENGTH_SHORT).show()
                    } catch (e: Exception) {
                        if (isAdded) Toast.makeText(requireContext(), "Erro: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showDevicesDialog() {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val devices = withContext(Dispatchers.IO) { syncManager.getDevices() }
                if (!isAdded) return@launch
                if (devices.isEmpty()) {
                    Toast.makeText(requireContext(), "Sem dispositivos ativos.", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                val dateFmt = java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.getDefault())
                val labels = devices.map { d ->
                    "${d.deviceName} (${dateFmt.format(java.util.Date(d.createdAt))})"
                }.toTypedArray()

                MaterialAlertDialogBuilder(requireContext())
                    .setTitle("Dispositivos Ligados (toca para revogar)")
                    .setItems(labels) { _, idx ->
                        val chosen = devices[idx]
                        MaterialAlertDialogBuilder(requireContext())
                            .setTitle("Revogar ${chosen.deviceName}?")
                            .setMessage("Este dispositivo terá de voltar a iniciar sessão.")
                            .setPositiveButton("Revogar") { _, _ ->
                                viewLifecycleOwner.lifecycleScope.launch {
                                    try {
                                        withContext(Dispatchers.IO) { syncManager.revokeDevice(chosen.id) }
                                        if (!isAdded) return@launch
                                        Toast.makeText(requireContext(), "Dispositivo revogado.", Toast.LENGTH_SHORT).show()
                                    } catch (e: Exception) {
                                        if (isAdded) Toast.makeText(requireContext(), "Erro: ${e.message}", Toast.LENGTH_LONG).show()
                                    }
                                }
                            }
                            .setNegativeButton(R.string.cancel, null)
                            .show()
                    }
                    .setNegativeButton(R.string.ok, null)
                    .show()
            } catch (e: Exception) {
                if (isAdded) Toast.makeText(requireContext(), "Erro: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showServerBackupsDialog() {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val slots = withContext(Dispatchers.IO) { syncManager.getBackupStatus() }
                if (!isAdded) return@launch
                val items = slots.map { s ->
                    val state = when {
                        !s.exists -> "Vazio"
                        s.sha256Valid -> "SHA-256 OK (${(s.sizeBytes / 1024).coerceAtLeast(1)} KB) — tocar p/ restaurar"
                        else -> "SHA-256 Inválido"
                    }
                    "Backup #${s.slot}: $state"
                }.toTypedArray()

                MaterialAlertDialogBuilder(requireContext())
                    .setTitle("Backups no Servidor CasaOS")
                    .setItems(items) { _, idx ->
                        val slot = slots.getOrNull(idx) ?: return@setItems
                        if (!slot.exists || !slot.sha256Valid || !syncManager.store.isVaultUnlocked()) {
                            Toast.makeText(requireContext(), "Slot indisponível ou cofre bloqueado.", Toast.LENGTH_SHORT).show()
                            return@setItems
                        }
                        MaterialAlertDialogBuilder(requireContext())
                            .setTitle("Restaurar Backup #${slot.slot}?")
                            .setMessage("Isto irá restaurar os registos encriptados deste backup para o teu telemóvel.")
                            .setPositiveButton("Restaurar") { _, _ ->
                                viewLifecycleOwner.lifecycleScope.launch {
                                    try {
                                        val count = withContext(Dispatchers.IO) {
                                            syncManager.restoreFromServerBackupSlot(slot.slot)
                                        }
                                        if (!isAdded) return@launch
                                        Toast.makeText(requireContext(), "$count registo(s) restaurado(s)!", Toast.LENGTH_LONG).show()
                                    } catch (e: Exception) {
                                        if (isAdded) Toast.makeText(requireContext(), "Erro: ${e.message}", Toast.LENGTH_LONG).show()
                                    }
                                }
                            }
                            .setNegativeButton(R.string.cancel, null)
                            .show()
                    }
                    .setPositiveButton(R.string.sync_backups_run) { _, _ ->
                        viewLifecycleOwner.lifecycleScope.launch {
                            try {
                                withContext(Dispatchers.IO) { syncManager.triggerServerBackup() }
                                if (!isAdded) return@launch
                                Toast.makeText(requireContext(), "Backup rotativo SHA-256 executado!", Toast.LENGTH_SHORT).show()
                            } catch (e: Exception) {
                                if (isAdded) Toast.makeText(requireContext(), "Erro: ${e.message}", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                    .setNegativeButton(R.string.ok, null)
                    .show()
            } catch (e: Exception) {
                if (isAdded) Toast.makeText(requireContext(), "Erro: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showDeleteAccountDialog() {
        val ctx = requireContext()
        MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.sync_delete_account_title)
            .setMessage(R.string.sync_delete_account_msg)
            .setPositiveButton(R.string.delete) { _, _ ->
                // Double confirmation
                val etConfirm = EditText(ctx).apply {
                    hint = "ELIMINAR"
                }
                val wrap = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(48, 16, 48, 8)
                    addView(etConfirm)
                }
                MaterialAlertDialogBuilder(ctx)
                    .setTitle(R.string.sync_delete_account_confirm_title)
                    .setMessage(R.string.sync_delete_account_confirm_msg)
                    .setView(wrap)
                    .setPositiveButton(R.string.sync_delete_account) { _, _ ->
                        if (etConfirm.text.toString().trim().uppercase() != "ELIMINAR" &&
                            etConfirm.text.toString().trim().uppercase() != "DELETE"
                        ) {
                            Toast.makeText(ctx, R.string.sync_delete_account_mismatch, Toast.LENGTH_SHORT).show()
                            return@setPositiveButton
                        }
                        viewLifecycleOwner.lifecycleScope.launch {
                            try {
                                withContext(Dispatchers.IO) { syncManager.deleteAccountFromServer() }
                                if (!isAdded) return@launch
                                refreshSyncUI()
                                Toast.makeText(requireContext(), R.string.sync_delete_account_done, Toast.LENGTH_LONG).show()
                                (activity as? MainActivity)?.launchWelcomeLogin()
                            } catch (e: Exception) {
                                if (isAdded) {
                                    Toast.makeText(requireContext(), "Erro: ${e.message}", Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showTrashDialog() {
        data class TrashItem(val type: String, val label: String, val intId: Int? = null, val strId: String? = null)
        viewLifecycleOwner.lifecycleScope.launch {
            val items = withContext(Dispatchers.IO) {
                val list = mutableListOf<TrashItem>()
                database.streakDao().getDeletedStreaksSync().forEach {
                    list.add(TrashItem("streak", "🔥 ${it.name}", intId = it.id))
                }
                database.taskDao().getDeletedTasksSync().forEach {
                    list.add(TrashItem("task", "✅ ${it.name}", intId = it.id))
                }
                database.myListDao().getDeletedListsSync().forEach {
                    list.add(TrashItem("list", "📋 ${it.name}", intId = it.id))
                }
                database.tagDao().getDeletedTagsSync().forEach {
                    list.add(TrashItem("tag", "🏷️ ${it.name}", intId = it.id))
                }
                database.diaryDao().getDeletedEntriesSync().forEach {
                    list.add(TrashItem("diary", "📖 ${it.dateIso}", strId = it.dateIso))
                }
                list
            }
            if (!isAdded) return@launch
            if (items.isEmpty()) {
                Toast.makeText(requireContext(), R.string.trash_empty, Toast.LENGTH_SHORT).show()
                return@launch
            }
            val labels = items.map { it.label }.toTypedArray()
            val appCtx = requireContext().applicationContext
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.trash_title)
                .setItems(labels) { _, idx ->
                    val chosen = items[idx]
                    MaterialAlertDialogBuilder(requireContext())
                        .setTitle(chosen.label)
                        .setMessage(R.string.trash_item_prompt)
                        .setPositiveButton(R.string.trash_restore) { _, _ ->
                            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                                val now = System.currentTimeMillis()
                                when (chosen.type) {
                                    "streak" -> chosen.intId?.let { database.streakDao().restoreDeleted(it, now) }
                                    "task" -> chosen.intId?.let { database.taskDao().restoreDeleted(it, now) }
                                    "list" -> chosen.intId?.let { database.myListDao().restoreDeleted(it, now) }
                                    "tag" -> chosen.intId?.let { database.tagDao().restoreDeleted(it, now) }
                                    "diary" -> chosen.strId?.let { database.diaryDao().restoreDeleted(it, now) }
                                }
                                runCatching { AlarmScheduler.rescheduleAllAlarms(appCtx, database) }
                                DiaryWidgetProvider.triggerUpdate(appCtx)
                                StreakWidgetProvider.triggerUpdate(appCtx)
                                SyncManager.notifyLocalMutation()
                                withContext(Dispatchers.Main) {
                                    if (isAdded) Toast.makeText(requireContext(), R.string.trash_restored, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                        .setNegativeButton(R.string.trash_purge_one) { _, _ ->
                            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                                when (chosen.type) {
                                    "streak" -> chosen.intId?.let { database.streakDao().purgeById(it) }
                                    "task" -> chosen.intId?.let { database.taskDao().purgeById(it) }
                                    "list" -> chosen.intId?.let { database.myListDao().purgeById(it) }
                                    "tag" -> chosen.intId?.let { database.tagDao().purgeById(it) }
                                    "diary" -> chosen.strId?.let { database.diaryDao().purgeByDateIso(it) }
                                }
                                withContext(Dispatchers.Main) {
                                    if (isAdded) Toast.makeText(requireContext(), R.string.trash_purged, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                        .setNeutralButton(R.string.cancel, null)
                        .show()
                }
                .setPositiveButton(R.string.trash_empty_all) { _, _ ->
                    MaterialAlertDialogBuilder(requireContext())
                        .setTitle(R.string.trash_empty_all)
                        .setMessage(R.string.trash_empty_confirm)
                        .setPositiveButton(R.string.delete) { _, _ ->
                            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                                items.forEach { item ->
                                    when (item.type) {
                                        "streak" -> item.intId?.let { database.streakDao().purgeById(it) }
                                        "task" -> item.intId?.let { database.taskDao().purgeById(it) }
                                        "list" -> item.intId?.let { database.myListDao().purgeById(it) }
                                        "tag" -> item.intId?.let { database.tagDao().purgeById(it) }
                                        "diary" -> item.strId?.let { database.diaryDao().purgeByDateIso(it) }
                                    }
                                }
                                withContext(Dispatchers.Main) {
                                    if (isAdded) Toast.makeText(requireContext(), R.string.trash_purged, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                        .setNegativeButton(R.string.cancel, null)
                        .show()
                }
                .setNegativeButton(R.string.ok, null)
                .show()
        }
    }

    private fun showLanguageSelectorDialog() {
        val languages = AppPreferences.SUPPORTED_LANGUAGES
        val labels = languages.map { it.displayName }.toTypedArray()
        val currentCode = AppPreferences.getLanguage(requireContext())
        val checkedIndex = languages.indexOfFirst { it.code == currentCode }.coerceAtLeast(0)

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.select_language)
            .setSingleChoiceItems(labels, checkedIndex) { dialog, which ->
                val chosen = languages[which]
                binding.tvCurrentLanguage.text = chosen.displayName
                AppPreferences.setLanguage(requireContext(), chosen.code)
                Toast.makeText(requireContext(), R.string.language_changed, Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showManageTagsDialog(type: String) {
        val dialogView = layoutInflater.inflate(R.layout.dialog_manage_tags, null)
        val title = when (type) {
            "S" -> "Categorias de Streaks 🔥"
            "T" -> "Categorias de Tarefas 📝"
            else -> "Categorias de Listas 📋"
        }

        val dialog = AlertDialog.Builder(requireContext())
            .setTitle(title).setView(dialogView).create()

        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()

        var editingTag: Tag? = null
        var selectedColor = "#448AFF"

        val et = dialogView.findViewById<EditText>(R.id.etNewTagName)
        val btn = dialogView.findViewById<MaterialButton>(R.id.btnSaveTag)

        val colorCustom = dialogView.findViewById<MaterialCardView>(R.id.colorCustom)
        val colorPink = dialogView.findViewById<MaterialCardView>(R.id.colorPink)
        val colorPurple = dialogView.findViewById<MaterialCardView>(R.id.colorPurple)
        val colorBlue = dialogView.findViewById<MaterialCardView>(R.id.colorBlue)
        val colorGreen = dialogView.findViewById<MaterialCardView>(R.id.colorGreen)
        val colorOrange = dialogView.findViewById<MaterialCardView>(R.id.colorOrange)

        colorPink.setOnClickListener { selectedColor = "#FF4081"; Toast.makeText(context, "Rosa", Toast.LENGTH_SHORT).show() }
        colorPurple.setOnClickListener { selectedColor = "#7C4DFF"; Toast.makeText(context, "Roxo", Toast.LENGTH_SHORT).show() }
        colorBlue.setOnClickListener { selectedColor = "#448AFF"; Toast.makeText(context, "Azul", Toast.LENGTH_SHORT).show() }
        colorGreen.setOnClickListener { selectedColor = "#4CAF50"; Toast.makeText(context, "Verde", Toast.LENGTH_SHORT).show() }
        colorOrange.setOnClickListener { selectedColor = "#FFAB40"; Toast.makeText(context, "Laranja", Toast.LENGTH_SHORT).show() }

        colorCustom.setOnClickListener {
            val pickerDialogView = layoutInflater.inflate(R.layout.dialog_color_picker, null)
            val colorPicker = pickerDialogView.findViewById<HexagonColorPickerView>(R.id.hexagonPicker)
            val cardPreview = pickerDialogView.findViewById<MaterialCardView>(R.id.cardColorPreview)
            val tvHex = pickerDialogView.findViewById<TextView>(R.id.tvHexPreview)

            colorPicker.onColorChangeListener = { hex ->
                cardPreview.setCardBackgroundColor(safeParseColor(hex, Color.GRAY))
                tvHex.text = hex
            }

            MaterialAlertDialogBuilder(requireContext())
                .setView(pickerDialogView)
                .setPositiveButton("OK") { _, _ ->
                    selectedColor = colorPicker.currentColorHex
                    colorCustom.setCardBackgroundColor(safeParseColor(selectedColor, Color.GRAY))
                }.show()
        }

        val rv = dialogView.findViewById<RecyclerView>(R.id.rvExistingTags)
        rv.layoutManager = LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)

        val tagAdapter = TagAdapter(
            onDeleteClick = { tagViewModel.delete(it) },
            onTagClick = { tag ->
                editingTag = tag
                et.setText(tag.name)
                selectedColor = tag.color
                colorCustom.setCardBackgroundColor(safeParseColor(selectedColor, Color.GRAY))
                btn.text = "Atualizar"
            }
        )
        rv.adapter = tagAdapter

        val tagsObserver = Observer<List<Tag>> { tags ->
            tagAdapter.submitList(tags.filter { it.type == type })
        }
        tagViewModel.allTags.observe(viewLifecycleOwner, tagsObserver)
        dialog.setOnDismissListener {
            tagViewModel.allTags.removeObserver(tagsObserver)
        }

        btn.setOnClickListener {
            val name = et.text.toString().trim()
            if (name.isNotEmpty()) {
                tagViewModel.saveTag(editingTag, name, selectedColor, type)
                et.text.clear()
                editingTag = null
                btn.text = "Guardar"

                selectedColor = "#448AFF"
                colorCustom.setCardBackgroundColor(safeParseColor("#E0E0E0", Color.LTGRAY))
            }
        }
    }

    private fun safeParseColor(hex: String, fallback: Int): Int =
        runCatching { Color.parseColor(hex) }.getOrDefault(fallback)

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
