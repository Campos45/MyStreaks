package pt.ipt.mystreaks.ui.main

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.google.android.material.tabs.TabLayoutMediator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pt.ipt.mystreaks.R
import pt.ipt.mystreaks.databinding.ActivityMainBinding
import pt.ipt.mystreaks.services.DiaryAlarmReceiver
import pt.ipt.mystreaks.services.StreakWorker
import pt.ipt.mystreaks.sync.RealtimeSyncClient
import pt.ipt.mystreaks.sync.SyncManager
import pt.ipt.mystreaks.sync.SyncSafetyBrakeException
import pt.ipt.mystreaks.ui.auth.WelcomeAuthActivity
import pt.ipt.mystreaks.ui.diary.DiaryFragment
import pt.ipt.mystreaks.ui.lists.ListsFragment
import pt.ipt.mystreaks.ui.settings.SettingsFragment
import pt.ipt.mystreaks.ui.settings.SyncPreviewDialog
import pt.ipt.mystreaks.ui.streak.StreaksFragment
import pt.ipt.mystreaks.ui.tasks.TasksFragment
import pt.ipt.mystreaks.ui.week.WeekFragment
import pt.ipt.mystreaks.utils.AppPreferences
import pt.ipt.mystreaks.utils.setInfoTooltip
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var syncManager: SyncManager
    private lateinit var realtimeSyncClient: RealtimeSyncClient
    private var initialPreviewOpen = false
    private var startupPreviewPending = false

    private val welcomeAuthLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val isAuthed = result.data?.getBooleanExtra(WelcomeAuthActivity.EXTRA_AUTHENTICATED, false) == true
            if (isAuthed && syncManager.store.isAuthenticated() && syncManager.store.isVaultUnlocked()) {
                SyncManager.enqueuePeriodicSync(this)
                openSyncPreviewPrompt()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Aplicar modo escuro e idioma guardados antes de inflar a UI
        AppPreferences.applyDarkMode(AppPreferences.isDarkMode(this))
        AppPreferences.applyLanguage(AppPreferences.getLanguage(this))

        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Liga o Trabalhador de Fundo para verificar os Resets todos os dias à meia-noite
        val now = java.util.Calendar.getInstance()
        val nextMidnight = java.util.Calendar.getInstance().apply {
            add(java.util.Calendar.DAY_OF_YEAR, 1)
            set(java.util.Calendar.HOUR_OF_DAY, 0)
            set(java.util.Calendar.MINUTE, 2)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val initialDelay = (nextMidnight.timeInMillis - now.timeInMillis).coerceAtLeast(0L)

        val streakWorkRequest = PeriodicWorkRequestBuilder<StreakWorker>(1, TimeUnit.DAYS)
            .setInitialDelay(initialDelay, TimeUnit.MILLISECONDS)
            .build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            "StreakResetWork",
            ExistingPeriodicWorkPolicy.KEEP,
            streakWorkRequest
        )

        // Agendar lembrete diário do Diário
        DiaryAlarmReceiver.scheduleDailyReminder(this)

        // Agendar sincronização E2EE periódica (se autenticado e desbloqueado)
        syncManager = SyncManager(this)
        SyncManager.registerAppContext(this)
        SyncManager.setSafetyBrakeListener {
            runOnUiThread {
                if (!isFinishing && !isDestroyed && !initialPreviewOpen) {
                    openSyncPreviewPrompt()
                }
            }
        }
        realtimeSyncClient = RealtimeSyncClient(syncManager) {
            runOnUiThread {
                if (!isFinishing && !isDestroyed && !initialPreviewOpen) {
                    openSyncPreviewPrompt()
                }
            }
        }

        val wantsPreviewFromNotif = intent?.getBooleanExtra(EXTRA_SHOW_SYNC_PREVIEW, false) == true
        if (!syncManager.store.isAuthenticated() && !syncManager.store.isOfflineModeChosen()) {
            welcomeAuthLauncher.launch(Intent(this, WelcomeAuthActivity::class.java))
        } else if (syncManager.store.isAuthenticated() && syncManager.store.isVaultUnlocked()) {
            SyncManager.enqueuePeriodicSync(this)
            if (wantsPreviewFromNotif) {
                openSyncPreviewPrompt()
            } else {
                checkStartupSyncPreview()
            }
        }

        // Configurar ViewPager2 para swipe horizontal entre os 6 separadores
        binding.viewPager.adapter = MainPagerAdapter(this)
        binding.viewPager.offscreenPageLimit = 1

        TabLayoutMediator(binding.bottomTabLayout, binding.viewPager) { tab, position ->
            when (position) {
                TAB_STREAKS -> {
                    tab.setText(R.string.nav_streaks)
                    tab.setIcon(android.R.drawable.ic_menu_my_calendar)
                    tab.view.setInfoTooltip(R.string.tooltip_nav_streaks)
                }
                TAB_TASKS -> {
                    tab.setText(R.string.nav_tasks)
                    tab.setIcon(android.R.drawable.ic_menu_agenda)
                    tab.view.setInfoTooltip(R.string.tooltip_nav_tasks)
                }
                TAB_WEEK -> {
                    tab.setText(R.string.nav_week)
                    tab.setIcon(R.drawable.ic_week)
                    tab.view.setInfoTooltip(R.string.nav_week)
                }
                TAB_DIARY -> {
                    tab.setText(R.string.nav_diary)
                    tab.setIcon(R.drawable.ic_diary)
                    tab.view.setInfoTooltip(R.string.tooltip_nav_diary)
                }
                TAB_LISTS -> {
                    tab.setText(R.string.nav_lists)
                    tab.setIcon(android.R.drawable.ic_menu_sort_by_size)
                    tab.view.setInfoTooltip(R.string.tooltip_nav_lists)
                }
                TAB_SETTINGS -> {
                    tab.setText(R.string.nav_settings)
                    tab.setIcon(android.R.drawable.ic_menu_manage)
                    tab.view.setInfoTooltip(R.string.tooltip_nav_settings)
                }
            }
        }.attach()

        handleOpenTabIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleOpenTabIntent(intent)
    }

    private fun handleOpenTabIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.getBooleanExtra(EXTRA_SHOW_SYNC_PREVIEW, false) &&
            syncManager.store.isAuthenticated() &&
            syncManager.store.isVaultUnlocked()
        ) {
            openSyncPreviewPrompt()
        }
        val tab = intent.getIntExtra(EXTRA_OPEN_TAB, -1).let {
            if (it != -1) it else intent.getStringExtra(EXTRA_OPEN_TAB)?.toIntOrNull() ?: -1
        }
        if (tab in TAB_STREAKS..TAB_SETTINGS) {
            binding.viewPager.setCurrentItem(tab, false)
        }

        val action = intent.getStringExtra(EXTRA_ACTION)
        if (action != null) {
            when (action) {
                ACTION_NEW_STREAK -> {
                    binding.viewPager.setCurrentItem(TAB_STREAKS, false)
                    binding.viewPager.postDelayed({
                        val fragment = supportFragmentManager.findFragmentByTag("f$TAB_STREAKS")
                        (fragment as? StreaksFragment)?.showAddStreakDialog()
                    }, 300)
                }
                ACTION_NEW_TASK -> {
                    binding.viewPager.setCurrentItem(TAB_TASKS, false)
                    binding.viewPager.postDelayed({
                        val fragment = supportFragmentManager.findFragmentByTag("f$TAB_TASKS")
                        (fragment as? TasksFragment)?.showAddTaskDialog()
                    }, 300)
                }
                ACTION_NEW_LIST -> {
                    binding.viewPager.setCurrentItem(TAB_LISTS, false)
                    startActivity(Intent(this, pt.ipt.mystreaks.ui.lists.EditListActivity::class.java))
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        realtimeSyncClient.start(lifecycleScope)
        if (!initialPreviewOpen &&
            !startupPreviewPending &&
            !syncManager.store.isAutoSyncPaused() &&
            syncManager.store.isAuthenticated() &&
            syncManager.store.isVaultUnlocked()
        ) {
            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val res = syncManager.syncNow(isBackground = true)
                    if (res.conflictsCreated > 0) {
                        withContext(Dispatchers.Main) {
                            if (!isFinishing && !isDestroyed) {
                                Toast.makeText(
                                    this@MainActivity,
                                    "${res.conflictsCreated} conflito(s) detetado(s) — revê em Definições > Conflitos.",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }
                } catch (_: SyncSafetyBrakeException) {
                    withContext(Dispatchers.Main) {
                        if (!isFinishing && !isDestroyed && !initialPreviewOpen) {
                            openSyncPreviewPrompt()
                        }
                    }
                } catch (_: Exception) {
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        realtimeSyncClient.stop()
    }

    override fun onDestroy() {
        SyncManager.setSafetyBrakeListener(null)
        super.onDestroy()
    }

    fun launchWelcomeLogin() {
        welcomeAuthLauncher.launch(Intent(this, WelcomeAuthActivity::class.java))
    }

    fun openSyncPreviewPrompt() {
        initialPreviewOpen = true
        SyncPreviewDialog.show(
            context = this,
            scope = lifecycleScope,
            syncManager = syncManager,
            onSynced = { res ->
                initialPreviewOpen = false
                Toast.makeText(
                    this,
                    "Sync: ${res.pushed} enviados, ${res.pulled} recebidos, ${res.conflictsCreated} conflito(s).",
                    Toast.LENGTH_LONG
                ).show()
            },
            onDismissedWithoutSync = {
                initialPreviewOpen = false
            }
        )
    }

    private fun checkStartupSyncPreview() {
        startupPreviewPending = true
        lifecycleScope.launch {
            try {
                val preview = runCatching {
                    withContext(Dispatchers.IO) { syncManager.previewSync() }
                }.getOrNull() ?: return@launch
                if (!isFinishing && !isDestroyed) {
                    if (preview.requiresExplicitRiskConfirmation() || syncManager.store.isAutoSyncPaused()) {
                        openSyncPreviewPrompt()
                    } else if (preview.hasPendingChanges()) {
                        val res = runCatching {
                            withContext(Dispatchers.IO) { syncManager.syncNow(isBackground = true) }
                        }.getOrNull()
                        if (res != null && res.conflictsCreated > 0 && !isFinishing && !isDestroyed) {
                            Toast.makeText(
                                this@MainActivity,
                                "${res.conflictsCreated} conflito(s) detetado(s) — revê em Definições > Conflitos.",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
            } finally {
                startupPreviewPending = false
            }
        }
    }

    private class MainPagerAdapter(activity: FragmentActivity) : FragmentStateAdapter(activity) {
        override fun getItemCount(): Int = 6

        override fun createFragment(position: Int): Fragment {
            return when (position) {
                TAB_STREAKS -> StreaksFragment()
                TAB_TASKS -> TasksFragment()
                TAB_WEEK -> WeekFragment()
                TAB_DIARY -> DiaryFragment()
                TAB_LISTS -> ListsFragment()
                TAB_SETTINGS -> SettingsFragment()
                else -> StreaksFragment()
            }
        }
    }

    companion object {
        const val EXTRA_OPEN_TAB = "EXTRA_OPEN_TAB"
        const val EXTRA_ACTION = "EXTRA_ACTION"
        const val EXTRA_SHOW_SYNC_PREVIEW = "EXTRA_SHOW_SYNC_PREVIEW"
        const val ACTION_NEW_STREAK = "ACTION_NEW_STREAK"
        const val ACTION_NEW_TASK = "ACTION_NEW_TASK"
        const val ACTION_NEW_LIST = "ACTION_NEW_LIST"
        const val TAB_STREAKS = 0
        const val TAB_TASKS = 1
        const val TAB_WEEK = 2
        const val TAB_DIARY = 3
        const val TAB_LISTS = 4
        const val TAB_SETTINGS = 5
    }
}
