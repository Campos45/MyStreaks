package pt.ipt.mystreaks.ui.settings

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.asLiveData
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.room.withTransaction
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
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
import pt.ipt.mystreaks.sync.CryptoManager
import pt.ipt.mystreaks.sync.KeyBundleCheckResult
import pt.ipt.mystreaks.sync.SyncManager
import pt.ipt.mystreaks.ui.logs.LogsActivity
import pt.ipt.mystreaks.ui.medals.MedalsActivity
import pt.ipt.mystreaks.utils.AppPreferences
import pt.ipt.mystreaks.utils.DateHelper
import pt.ipt.mystreaks.utils.HexagonColorPickerView
import pt.ipt.mystreaks.utils.setInfoTooltip
import java.io.InputStreamReader
import java.io.OutputStreamWriter

class SettingsFragment : Fragment(R.layout.fragment_settings) {

    private var _binding: FragmentSettingsBinding? = null
    private val binding get() = _binding!!

    private lateinit var tagViewModel: TagViewModel
    private val database by lazy { AppDatabase.getDatabase(requireContext()) }
    private val syncManager by lazy { SyncManager(requireContext()) }
    private val gson = Gson()

    private val exportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri?.let {
            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val streaks = database.streakDao().getAllStreaksSync()
                    val tasks = database.taskDao().getAllTasksSync()
                    val lists = database.myListDao().getAllListsSync()
                    val tags = database.tagDao().getAllTagsSyncList()
                    val diaryEntries = database.diaryDao().getAllEntriesSync()

                    val backup = MyFullBackup(streaks, tasks, lists, tags, diaryEntries)
                    val json = gson.toJson(backup)

                    requireContext().contentResolver.openOutputStream(it)?.use { os ->
                        OutputStreamWriter(os).use { writer -> writer.write(json) }
                    }
                    withContext(Dispatchers.Main) {
                        Toast.makeText(requireContext(), "Backup exportado! 📤", Toast.LENGTH_SHORT).show()
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(requireContext(), "Erro: ${e.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private val importLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let {
            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val input = requireContext().contentResolver.openInputStream(it)
                        ?: throw IllegalStateException("Não foi possível abrir o ficheiro.")
                    val json = InputStreamReader(input).use { reader -> reader.readText() }
                    val backup = pt.ipt.mystreaks.data.BackupJsonParser.parse(json, gson)
                    val now = System.currentTimeMillis()

                    // 1. INSERE/ATUALIZA NA BASE DE DADOS COM SYNC_ID DETERMINÍSTICO
                    database.withTransaction {
                        backup.tags?.forEach { tag ->
                            val types = if (tag.type.isBlank()) listOf("S", "T", "L") else listOf(tag.type)
                            val multiType = types.size > 1
                            for (t in types) {
                                val sid = if (!multiType && tag.syncId.isNotBlank()) {
                                    tag.syncId
                                } else {
                                    CryptoManager.deterministicSyncId("tag", "$t:${tag.name}")
                                }
                                val existing = database.tagDao().getTagBySyncId(sid)
                                database.tagDao().upsert(
                                    tag.copy(
                                        id = existing?.id ?: 0,
                                        type = t,
                                        syncId = sid,
                                        updatedAt = now,
                                        deletedAt = null,
                                        baseRevision = existing?.baseRevision ?: 0L,
                                        isDirty = true
                                    )
                                )
                            }
                        }

                        backup.tasks?.forEach { task ->
                            val existing = database.taskDao().getTaskBySyncId(task.syncId)
                            database.taskDao().upsert(
                                task.copy(
                                    id = existing?.id ?: 0,
                                    updatedAt = now,
                                    deletedAt = null,
                                    baseRevision = existing?.baseRevision ?: 0L,
                                    isDirty = true
                                )
                            )
                        }

                        backup.streaks?.forEach { streak ->
                            val existing = database.streakDao().getStreakBySyncId(streak.syncId)
                            database.streakDao().upsert(
                                streak.copy(
                                    id = existing?.id ?: 0,
                                    updatedAt = now,
                                    deletedAt = null,
                                    baseRevision = existing?.baseRevision ?: 0L,
                                    isDirty = true
                                )
                            )
                        }

                        backup.lists?.forEach { list ->
                            val existing = database.myListDao().getListBySyncId(list.syncId)
                            database.myListDao().upsert(
                                list.copy(
                                    id = existing?.id ?: 0,
                                    updatedAt = now,
                                    deletedAt = null,
                                    baseRevision = existing?.baseRevision ?: 0L,
                                    isDirty = true
                                )
                            )
                        }

                        backup.diaryEntries?.forEach { entry ->
                            val existingByDate = database.diaryDao().getEntryByDateIncludingDeleted(entry.dateMillis)
                            val existingBySync = database.diaryDao().getEntryBySyncId(entry.syncId)
                            val resolvedSyncId = when {
                                existingByDate != null -> existingByDate.syncId
                                existingBySync != null && existingBySync.dateMillis != entry.dateMillis ->
                                    java.util.UUID.randomUUID().toString()
                                else -> entry.syncId
                            }
                            database.diaryDao().upsert(
                                entry.copy(
                                    syncId = resolvedSyncId,
                                    updatedAt = now,
                                    deletedAt = null,
                                    baseRevision = existingByDate?.baseRevision ?: 0L,
                                    isDirty = true
                                )
                            )
                        }
                    }

                    // 2. RECONSTRUIR OS ALARMES NO ANDROID USANDO OS IDs REAIS DA BD
                    val alarmManager = requireContext().getSystemService(android.content.Context.ALARM_SERVICE) as android.app.AlarmManager

                    database.taskDao().getAllTasksSync().forEach { task ->
                        val safeDueDate = task.dueDate
                        if (!task.isCompleted && !task.isArchived && safeDueDate != null && safeDueDate > System.currentTimeMillis()) {
                            val intent = Intent(requireContext(), pt.ipt.mystreaks.services.TaskAlarmReceiver::class.java).apply {
                                putExtra("TASK_ID", task.id)
                                putExtra("TASK_NAME", task.name)
                            }
                            val pendingIntent = android.app.PendingIntent.getBroadcast(
                                requireContext(), task.id, intent, android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
                            )
                            try {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                                    alarmManager.setExactAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, safeDueDate, pendingIntent)
                                } else {
                                    alarmManager.setExact(android.app.AlarmManager.RTC_WAKEUP, safeDueDate, pendingIntent)
                                }
                            } catch (e: SecurityException) {
                                alarmManager.set(android.app.AlarmManager.RTC_WAKEUP, safeDueDate, pendingIntent)
                            }
                        }
                    }

                    database.streakDao().getAllStreaksSync().forEach { streak ->
                        val safeHour = streak.remindHour
                        val safeMinute = streak.remindMinute
                        if (!streak.isArchived && safeHour != null && safeMinute != null) {
                            val intent = Intent(requireContext(), pt.ipt.mystreaks.services.StreakAlarmReceiver::class.java).apply {
                                putExtra("STREAK_ID", streak.id)
                            }
                            val pendingIntent = android.app.PendingIntent.getBroadcast(
                                requireContext(), streak.id, intent, android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
                            )

                            val cal = java.util.Calendar.getInstance().apply {
                                set(java.util.Calendar.HOUR_OF_DAY, safeHour)
                                set(java.util.Calendar.MINUTE, safeMinute)
                                set(java.util.Calendar.SECOND, 0)
                                if (before(java.util.Calendar.getInstance())) add(java.util.Calendar.DATE, 1)
                            }

                            try {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                                    alarmManager.setExactAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, cal.timeInMillis, pendingIntent)
                                } else {
                                    alarmManager.setExact(android.app.AlarmManager.RTC_WAKEUP, cal.timeInMillis, pendingIntent)
                                }
                            } catch (e: SecurityException) {
                                alarmManager.set(android.app.AlarmManager.RTC_WAKEUP, cal.timeInMillis, pendingIntent)
                            }
                        }
                    }

                    withContext(Dispatchers.Main) {
                        pt.ipt.mystreaks.widget.DiaryWidgetProvider.triggerUpdate(requireContext())
                        requireContext().sendBroadcast(Intent(android.appwidget.AppWidgetManager.ACTION_APPWIDGET_UPDATE).apply {
                            setPackage(requireContext().packageName)
                        })
                        Toast.makeText(requireContext(), "Importado com sucesso e Alarmes reativados! 📥⏰", Toast.LENGTH_LONG).show()
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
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
        tagViewModel = ViewModelProvider(this)[TagViewModel::class.java]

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

        binding.btnExportData.setOnClickListener {
            val options = arrayOf("📤 Exportar Backup", "📥 Importar Backup")
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Backup")
                .setItems(options) { _, which ->
                    if (which == 0) exportLauncher.launch("MyStreaks_Backup.json")
                    else importLauncher.launch("application/json")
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

        binding.btnToggleAdvancedOAuth.setOnClickListener {
            val isVis = binding.tilServerUrl.visibility == View.VISIBLE
            binding.tilServerUrl.visibility = if (isVis) View.GONE else View.VISIBLE
            binding.tilGoogleClientId.visibility = if (isVis) View.GONE else View.VISIBLE
        }

        binding.btnUnlockVault.setOnClickListener {
            showUnlockVaultDialog()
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

        binding.btnLockVault.setOnClickListener {
            store.lockVault()
            SyncManager.cancelPeriodicSync(requireContext())
            refreshSyncUI()
            Toast.makeText(requireContext(), "Cofre bloqueado.", Toast.LENGTH_SHORT).show()
        }

        binding.btnLogoutSync.setOnClickListener {
            viewLifecycleOwner.lifecycleScope.launch {
                withContext(Dispatchers.IO) { syncManager.logoutFromServer() }
                SyncManager.cancelPeriodicSync(requireContext())
                refreshSyncUI()
                Toast.makeText(requireContext(), "Conta desligada.", Toast.LENGTH_SHORT).show()
            }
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
            binding.btnToggleAdvancedOAuth.visibility = View.VISIBLE
            binding.layoutSyncAuthedActions.visibility = View.GONE
        } else {
            val email = store.getEmail() ?: "Google"
            val rev = store.getLastRevision()
            val vaultState = if (unlocked) "Cofre desbloqueado" else "Cofre bloqueado"
            val tlsWarn = if (store.getServerUrl().startsWith("http://")) " (HTTP)" else ""
            binding.tvSyncStatus.text = "$email • rev $rev • $vaultState$tlsWarn"
            binding.btnGoogleSignIn.visibility = View.GONE
            binding.tilServerUrl.visibility = View.GONE
            binding.tilGoogleClientId.visibility = View.GONE
            binding.btnToggleAdvancedOAuth.visibility = View.GONE
            binding.layoutSyncAuthedActions.visibility = View.VISIBLE
            binding.btnUnlockVault.visibility = if (unlocked) View.GONE else View.VISIBLE
            binding.btnSyncNow.visibility = if (unlocked) View.VISIBLE else View.GONE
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
                val authIds = withContext(Dispatchers.IO) {
                    syncManager.resolveAuthClientIds(serverUrl, manualClientId)
                }
                val deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
                val credStartMs = System.currentTimeMillis()
                val keyBundleState = try {
                    val idToken = requestGoogleIdToken(authIds.webClientId)
                    withContext(Dispatchers.IO) {
                        syncManager.authenticateWithGoogle(serverUrl, idToken, deviceName)
                    }
                } catch (credErr: GetCredentialException) {
                    val elapsedMs = System.currentTimeMillis() - credStartMs
                    if (credErr is GetCredentialCancellationException && elapsedMs > 1200L) {
                        throw credErr
                    }
                    // Fallback automático via Browser PKCE (quando OneTap/SHA-1 não está disponível ou falha rápido)
                    val pkce = pt.ipt.mystreaks.sync.LoopbackOAuthHelper.authorizeViaBrowser(
                        requireContext(),
                        authIds.desktopClientId
                    )
                    withContext(Dispatchers.IO) {
                        syncManager.authenticateWithGoogleCode(
                            serverUrl = serverUrl,
                            code = pkce.code,
                            codeVerifier = pkce.codeVerifier,
                            redirectUri = pkce.redirectUri,
                            deviceName = deviceName
                        )
                    }
                }
                refreshSyncUI()
                when (keyBundleState) {
                    is KeyBundleCheckResult.ExistingVault -> showUnlockVaultDialog()
                    KeyBundleCheckResult.NoVaultOnServer -> showCreateVaultDialog()
                }
            } catch (e: GetCredentialCancellationException) {
                Toast.makeText(requireContext(), "Login cancelado.", Toast.LENGTH_SHORT).show()
            } catch (e: pt.ipt.mystreaks.sync.ServerTlsException) {
                showLoginErrorDialog(serverUrl, e.message ?: "Erro HTTPS/TLS", allowHttpSwitch = true)
            } catch (e: Exception) {
                showLoginErrorDialog(serverUrl, e.message ?: e.javaClass.simpleName, allowHttpSwitch = serverUrl.startsWith("https://"))
            } finally {
                if (_binding != null) binding.btnGoogleSignIn.isEnabled = true
            }
        }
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

    private suspend fun requestGoogleIdToken(webClientId: String): String {
        val credentialManager = CredentialManager.create(requireContext())
        val googleIdOption = GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(false)
            .setServerClientId(webClientId)
            .setAutoSelectEnabled(false)
            .build()

        val request = GetCredentialRequest.Builder()
            .addCredentialOption(googleIdOption)
            .build()

        val result = try {
            credentialManager.getCredential(requireActivity(), request)
        } catch (e: NoCredentialException) {
            val signInOption = GetSignInWithGoogleOption.Builder(webClientId).build()
            val fallbackReq = GetCredentialRequest.Builder()
                .addCredentialOption(signInOption)
                .build()
            credentialManager.getCredential(requireActivity(), fallbackReq)
        }

        val credential = result.credential
        if (credential is CustomCredential &&
            credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
        ) {
            return GoogleIdTokenCredential.createFrom(credential.data).idToken
        }
        throw IllegalStateException("Credencial Google inesperada.")
    }

    private fun showUnlockVaultDialog() {
        val ctx = requireContext()
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }
        val etSecret = EditText(ctx).apply {
            hint = "Master Password"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val cbRecovery = CheckBox(ctx).apply {
            text = "Usar Recovery Key em vez da Master Password"
        }
        val etNewPw = EditText(ctx).apply {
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

        MaterialAlertDialogBuilder(ctx)
            .setTitle("Desbloquear Cofre E2EE")
            .setMessage("Introduz a mesma Master Password (ou Recovery Key) usada na app Desktop para obter a DEK.")
            .setView(container)
            .setPositiveButton("Desbloquear") { _, _ ->
                val secret = etSecret.text.toString()
                val useRecovery = cbRecovery.isChecked
                val newPw = etNewPw.text.toString().takeIf { useRecovery && it.isNotBlank() }

                viewLifecycleOwner.lifecycleScope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            if (useRecovery) {
                                syncManager.unlockWithRecoveryKey(secret, newPw)
                            } else {
                                syncManager.unlockWithMasterPassword(secret)
                            }
                        }
                        refreshSyncUI()
                        Toast.makeText(ctx, "Cofre desbloqueado! A sincronizar...", Toast.LENGTH_SHORT).show()
                        performSyncNow()
                    } catch (e: Exception) {
                        Toast.makeText(ctx, "Erro: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showCreateVaultDialog() {
        val ctx = requireContext()
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }
        val etPw = EditText(ctx).apply {
            hint = "Master Password (mínimo 8 caracteres)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val etConfirm = EditText(ctx).apply {
            hint = "Confirmar Master Password"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        container.addView(etPw)
        container.addView(etConfirm)

        MaterialAlertDialogBuilder(ctx)
            .setTitle("Criar Cofre E2EE")
            .setMessage("Ainda não existe cofre no servidor para esta conta. Cria a tua Master Password Zero-Knowledge.")
            .setView(container)
            .setPositiveButton("Criar") { _, _ ->
                val pw = etPw.text.toString()
                val confirm = etConfirm.text.toString()
                if (pw.length < 8) {
                    Toast.makeText(ctx, "A password deve ter pelo menos 8 caracteres.", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                if (pw != confirm) {
                    Toast.makeText(ctx, "As passwords não coincidem.", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                viewLifecycleOwner.lifecycleScope.launch {
                    try {
                        val rk = withContext(Dispatchers.IO) {
                            syncManager.setupNewVault(pw)
                        }
                        refreshSyncUI()
                        MaterialAlertDialogBuilder(ctx)
                            .setTitle("Guarda a tua Recovery Key")
                            .setMessage("Se perderes a Master Password, esta chave é a única forma de recuperar os teus dados:\n\n$rk")
                            .setPositiveButton("Já guardei") { _, _ -> performSyncNow() }
                            .setCancelable(false)
                            .show()
                    } catch (e: Exception) {
                        Toast.makeText(ctx, "Erro: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun performSyncNow() {
        if (_binding != null) binding.btnSyncNow.isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val res = withContext(Dispatchers.IO) { syncManager.syncNow() }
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
                Toast.makeText(requireContext(), "Erro no sync: ${e.message}", Toast.LENGTH_LONG).show()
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
            if (conflicts.isEmpty()) {
                Toast.makeText(requireContext(), "Sem conflitos pendentes.", Toast.LENGTH_SHORT).show()
                return@launch
            }
            SyncConflictsDialog.show(requireContext(), conflicts) { accepted, rejected, merged ->
                viewLifecycleOwner.lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        syncManager.resolveConflicts(accepted, rejected, merged)
                    }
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
                        Toast.makeText(ctx, "Master Password atualizada!", Toast.LENGTH_SHORT).show()
                    } catch (e: Exception) {
                        Toast.makeText(ctx, "Erro: ${e.message}", Toast.LENGTH_LONG).show()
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
                                        Toast.makeText(requireContext(), "Dispositivo revogado.", Toast.LENGTH_SHORT).show()
                                    } catch (e: Exception) {
                                        Toast.makeText(requireContext(), "Erro: ${e.message}", Toast.LENGTH_LONG).show()
                                    }
                                }
                            }
                            .setNegativeButton(R.string.cancel, null)
                            .show()
                    }
                    .setNegativeButton(R.string.ok, null)
                    .show()
            } catch (e: Exception) {
                Toast.makeText(requireContext(), "Erro: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showServerBackupsDialog() {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val slots = withContext(Dispatchers.IO) { syncManager.getBackupStatus() }
                val validSlots = slots.filter { it.exists && it.sha256Valid }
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
                                        Toast.makeText(requireContext(), "$count registo(s) restaurado(s)!", Toast.LENGTH_LONG).show()
                                    } catch (e: Exception) {
                                        Toast.makeText(requireContext(), "Erro: ${e.message}", Toast.LENGTH_LONG).show()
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
                                Toast.makeText(requireContext(), "Backup rotativo SHA-256 executado!", Toast.LENGTH_SHORT).show()
                            } catch (e: Exception) {
                                Toast.makeText(requireContext(), "Erro: ${e.message}", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                    .setNegativeButton(R.string.ok, null)
                    .show()
            } catch (e: Exception) {
                Toast.makeText(requireContext(), "Erro: ${e.message}", Toast.LENGTH_LONG).show()
            }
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
                cardPreview.setCardBackgroundColor(Color.parseColor(hex))
                tvHex.text = hex
            }

            MaterialAlertDialogBuilder(requireContext())
                .setView(pickerDialogView)
                .setPositiveButton("OK") { _, _ ->
                    selectedColor = colorPicker.currentColorHex
                    colorCustom.setCardBackgroundColor(Color.parseColor(selectedColor))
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
                colorCustom.setCardBackgroundColor(Color.parseColor(selectedColor))
                btn.text = "Atualizar"
            }
        )
        rv.adapter = tagAdapter

        tagViewModel.allTags.observe(viewLifecycleOwner) { tags ->
            tagAdapter.submitList(tags.filter { it.type == type })
        }

        btn.setOnClickListener {
            val name = et.text.toString().trim()
            if (name.isNotEmpty()) {
                val updatedTag = editingTag?.copy(
                    name = name,
                    color = selectedColor,
                    type = type
                ) ?: Tag(
                    name = name,
                    color = selectedColor,
                    type = type
                )
                tagViewModel.insert(updatedTag)
                et.text.clear()
                editingTag = null
                btn.text = "Guardar"

                selectedColor = "#448AFF"
                colorCustom.setCardBackgroundColor(Color.parseColor("#E0E0E0"))
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
