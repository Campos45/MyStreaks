package pt.ipt.mystreaks.ui.streak

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import pt.ipt.mystreaks.ui.logs.LogViewModel
import pt.ipt.mystreaks.ui.logs.LogViewModelFactory
import pt.ipt.mystreaks.R
import pt.ipt.mystreaks.ui.settings.TagDropdownAdapter
import pt.ipt.mystreaks.ui.settings.TagViewModel
import pt.ipt.mystreaks.data.AppDatabase
import pt.ipt.mystreaks.data.model.AppLog
import pt.ipt.mystreaks.data.model.Streak
import pt.ipt.mystreaks.data.model.Tag
import pt.ipt.mystreaks.data.repository.LogRepository
import pt.ipt.mystreaks.data.repository.StreakRepository
import pt.ipt.mystreaks.databinding.FragmentStreaksBinding
import pt.ipt.mystreaks.sync.SyncManager
import pt.ipt.mystreaks.utils.AlarmScheduler
import pt.ipt.mystreaks.utils.setInfoTooltip
import pt.ipt.mystreaks.widget.StreakWidgetProvider
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit

class StreaksFragment : Fragment(R.layout.fragment_streaks) {

    private var _binding: FragmentStreaksBinding? = null
    private val binding get() = _binding!!

    private val database by lazy { AppDatabase.getDatabase(requireContext().applicationContext) }
    private val repository by lazy { StreakRepository(database.streakDao()) }
    private val viewModel: StreakViewModel by activityViewModels { StreakViewModelFactory(repository) }
    private val logRepository by lazy { LogRepository(database.appLogDao()) }
    private val logViewModel: LogViewModel by activityViewModels { LogViewModelFactory(logRepository) }
    private val tagViewModel: TagViewModel by activityViewModels()

    private var isShowingArchive = false
    private var activeList = emptyList<Streak>()
    private var archivedList = emptyList<Streak>()
    private lateinit var adapter: StreakAdapter
    private var currentTagFilter: String? = null
    private var currentSearchQuery: String = ""
    private var hasCheckedAutoReset = false

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        _binding = FragmentStreaksBinding.bind(view)

        binding.tvAppTitle.text = getString(R.string.streaks_title)
        binding.ivSearch.setOnClickListener {
            binding.etSearch.visibility = if (binding.etSearch.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }

        // Tooltips informativos nos botões das Streaks
        binding.ivFilter.setInfoTooltip(R.string.tooltip_filter)
        binding.ivSearch.setInfoTooltip(R.string.tooltip_search)
        binding.fabAddStreak.setInfoTooltip(R.string.tooltip_add_streak)
        binding.btnActiveStreaks.setInfoTooltip(R.string.tooltip_tab_active)
        binding.btnArchivedStreaks.setInfoTooltip(R.string.tooltip_tab_archived)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(requireActivity(), arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
            }
        }

        adapter = StreakAdapter(
            onStreakCheckChanged = { streak, isChecked ->
                if (isShowingArchive) {
                    Toast.makeText(
                        requireContext(),
                        "Restaura a atividade primeiro!",
                        Toast.LENGTH_SHORT
                    ).show()
                    adapter.notifyDataSetChanged()
                    return@StreakAdapter
                }

                val zone = ZoneId.systemDefault()
                val todayLd = LocalDate.now()
                val todayMidnight = todayLd.atStartOfDay(zone).toInstant().toEpochMilli()
                val updatedDates = streak.completedDates.toMutableList()

                if (isChecked) {
                    if (!updatedDates.contains(todayMidnight)) {
                        updatedDates.add(todayMidnight)
                    }
                } else {
                    updatedDates.removeAll { millis ->
                        val date = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
                        when (streak.type) {
                            "S" -> date.with(DayOfWeek.MONDAY) == todayLd.with(DayOfWeek.MONDAY)
                            "M" -> date.withDayOfMonth(1) == todayLd.withDayOfMonth(1)
                            else -> date == todayLd
                        }
                    }
                }

                val updatedStreak = streak.copy(completedDates = updatedDates).withSyncedDynamicState()
                viewModel.update(updatedStreak)
                logViewModel.registrarAcao(
                    if (isChecked) "STREAK_CONCLUIDA" else "STREAK_DESMARCADA",
                    if (isChecked) {
                        "Atividade '${streak.name}' concluída (${updatedStreak.count})."
                    } else {
                        "Atividade '${streak.name}' desmarcada."
                    }
                )

                StreakWidgetProvider.triggerUpdate(requireContext())
            },
            onHistoryClicked = { showStreakHistoryDialog(it) },
            onEditClicked = { showAddStreakDialog(it) },
            onArchiveClicked = { streak ->
                val targetArchived = !isShowingArchive
                viewModel.update(streak.copy(isArchived = targetArchived))
                logViewModel.registrarAcao(
                    if (targetArchived) "STREAK_ARQUIVADA" else "STREAK_RESTAURADA",
                    if (targetArchived) "Atividade '${streak.name}' arquivada." else "Atividade '${streak.name}' restaurada."
                )
                if (targetArchived) {
                    AlarmScheduler.cancelStreakAlarm(requireContext(), streak.id)
                } else if (streak.remindHour != null && streak.remindMinute != null) {
                    AlarmScheduler.scheduleStreakAlarm(requireContext(), streak.id, streak.remindHour!!, streak.remindMinute!!)
                }
                StreakWidgetProvider.triggerUpdate(requireContext())
            },
            onDeleteClicked = { streak ->
                viewModel.delete(streak)
                logViewModel.registrarAcao("STREAK_APAGADA", "Atividade '${streak.name}' eliminada.")
                AlarmScheduler.cancelStreakAlarm(requireContext(), streak.id)
                StreakWidgetProvider.triggerUpdate(requireContext())
                com.google.android.material.snackbar.Snackbar.make(
                    binding.root,
                    "Atividade '${streak.name}' eliminada",
                    com.google.android.material.snackbar.Snackbar.LENGTH_LONG
                ).setAction("Desfazer") {
                    viewModel.restore(streak)
                    if (!streak.isArchived && streak.remindHour != null && streak.remindMinute != null) {
                        AlarmScheduler.scheduleStreakAlarm(requireContext(), streak.id, streak.remindHour!!, streak.remindMinute!!)
                    }
                    StreakWidgetProvider.triggerUpdate(requireContext())
                }.show()
            }
        )

        binding.recyclerViewStreaks.adapter = adapter
        binding.recyclerViewStreaks.layoutManager = LinearLayoutManager(requireContext())

        tagViewModel.allTags.observe(viewLifecycleOwner) { allTags ->
            adapter.setTags(allTags.filter { it.type == "S" })
        }

        // --- INÍCIO DO GUARDA-COSTAS (AUTO-RESET NA BD REAL) ---
        if (!hasCheckedAutoReset) {
            hasCheckedAutoReset = true
            val appContext = requireContext().applicationContext
            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                val rawStreaks = database.streakDao().getActiveStreaksList()
                val now = System.currentTimeMillis()
                val expiredStreaksToUpdate = mutableListOf<Streak>()
                val brokenLogs = mutableListOf<AppLog>()

                for (streak in rawStreaks) {
                    val reset = streak.withBrokenResetIfNeeded(now)
                    if (reset != null) {
                        expiredStreaksToUpdate.add(reset)
                        brokenLogs.add(
                            AppLog(
                                type = "STREAK_QUEBRADA",
                                message = "A atividade '${streak.name}' quebrou!"
                            )
                        )
                    }
                }

                if (expiredStreaksToUpdate.isNotEmpty()) {
                    database.withTransaction {
                        database.streakDao().updateAll(expiredStreaksToUpdate)
                        for (log in brokenLogs) {
                            database.appLogDao().insertLog(log)
                        }
                    }
                    SyncManager.notifyLocalMutation()
                    StreakWidgetProvider.triggerUpdate(appContext)
                }
            }
        }
        // --- FIM DO GUARDA-COSTAS ---

        viewModel.activeStreaks.observe(viewLifecycleOwner) { streaks ->
            activeList = streaks ?: emptyList()
            if (!isShowingArchive) refreshUI()
        }
        viewModel.archivedStreaks.observe(viewLifecycleOwner) { archivedList = it ?: emptyList(); if (isShowingArchive) refreshUI() }

        binding.toggleGroupStreaks.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) { isShowingArchive = checkedId == R.id.btnArchivedStreaks; refreshUI() }
        }

        binding.fabAddStreak.setOnClickListener { showAddStreakDialog() }

        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { currentSearchQuery = s.toString(); refreshUI() }
            override fun afterTextChanged(s: Editable?) {}
        })

        binding.ivFilter.setOnClickListener {
            val tagsS = tagViewModel.allTags.value?.filter { it.type == "S" } ?: emptyList()
            val options = arrayOf("🌟 Todas", "🚫 Sem Categoria") + tagsS.map { it.name }.toTypedArray()
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Filtrar Categoria")
                .setItems(options) { _, which ->
                    currentTagFilter = when(which){
                        0 -> null
                        1 -> "NONE"
                        else -> options[which]
                    }
                    refreshUI()
                }.show()
        }
    }

    private fun refreshUI() {
        val baseList = if (isShowingArchive) archivedList else activeList
        val filtered = baseList.filter {
            val matchesSearch = currentSearchQuery.isEmpty() || it.name.contains(currentSearchQuery, ignoreCase = true)
            val matchesTag = when(currentTagFilter){
                null -> true
                "NONE" -> it.tag.isNullOrBlank()
                else -> it.tag == currentTagFilter
            }
            matchesSearch && matchesTag
        }
        adapter.submitList(filtered)
        binding.layoutEmptyState.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
    }

    fun showAddStreakDialog(streakToEdit: Streak? = null) {
        val dialogBinding = pt.ipt.mystreaks.databinding.DialogAddStreakBinding.inflate(layoutInflater)
        val isEditing = streakToEdit != null

        val streakTags = tagViewModel.allTags.value?.filter { it.type == "S" } ?: emptyList()
        dialogBinding.etTag.setAdapter(TagDropdownAdapter(requireContext(), streakTags))
        dialogBinding.etTag.setOnClickListener { dialogBinding.etTag.showDropDown() }
        dialogBinding.etTag.setOnItemClickListener { parent, _, position, _ -> dialogBinding.etTag.setText((parent.getItemAtPosition(position) as Tag).name, false) }

        val selectedNotifyDays = streakToEdit?.notifyDays?.toMutableSet() ?: mutableSetOf()
        val weekDayLabels = (1..7).map { d ->
            DayOfWeek.of(d).getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault()).take(2)
        }
        fun buildNotifyGrid(type: String) {
            dialogBinding.gridWeekly.removeAllViews()
            dialogBinding.gridMonthly.removeAllViews()
            when (type) {
                "S" -> {
                    dialogBinding.layoutSpecificDays.visibility = View.VISIBLE
                    dialogBinding.gridWeekly.visibility = View.VISIBLE
                    dialogBinding.gridMonthly.visibility = View.GONE
                    dialogBinding.tvDaysHint.text = getString(R.string.nav_streaks) + " (dias da semana)"
                    for (day in 1..7) {
                        val chip = android.widget.ToggleButton(requireContext()).apply {
                            textOn = weekDayLabels[day - 1]
                            textOff = weekDayLabels[day - 1]
                            isChecked = day in selectedNotifyDays
                            textSize = 11f
                            minWidth = 0
                            minimumWidth = 0
                            setPadding(8, 4, 8, 4)
                            setOnCheckedChangeListener { _, checked ->
                                if (checked) selectedNotifyDays.add(day) else selectedNotifyDays.remove(day)
                            }
                        }
                        dialogBinding.gridWeekly.addView(chip)
                    }
                }
                "M" -> {
                    dialogBinding.layoutSpecificDays.visibility = View.VISIBLE
                    dialogBinding.gridWeekly.visibility = View.GONE
                    dialogBinding.gridMonthly.visibility = View.VISIBLE
                    dialogBinding.tvDaysHint.text = getString(R.string.nav_streaks) + " (dias do mês)"
                    for (day in 1..31) {
                        val chip = android.widget.ToggleButton(requireContext()).apply {
                            textOn = day.toString()
                            textOff = day.toString()
                            isChecked = day in selectedNotifyDays
                            textSize = 11f
                            minWidth = 0
                            minimumWidth = 0
                            setPadding(6, 2, 6, 2)
                            setOnCheckedChangeListener { _, checked ->
                                if (checked) selectedNotifyDays.add(day) else selectedNotifyDays.remove(day)
                            }
                        }
                        dialogBinding.gridMonthly.addView(chip)
                    }
                }
                else -> {
                    dialogBinding.layoutSpecificDays.visibility = View.GONE
                    dialogBinding.gridWeekly.visibility = View.GONE
                    dialogBinding.gridMonthly.visibility = View.GONE
                }
            }
        }

        // --- 1. LER AS HORAS GRAVADAS (Se existirem) ---
        var selectedHour = streakToEdit?.remindHour ?: 9
        var selectedMinute = streakToEdit?.remindMinute ?: 0

        // Se já havia alarme, liga o Toggle e escreve as horas!
        if (streakToEdit?.remindHour != null && streakToEdit.remindMinute != null) {
            dialogBinding.switchReminder.isChecked = true
            dialogBinding.switchReminder.text = String.format("Aviso às %02d:%02d ⏰", selectedHour, selectedMinute)
        } else {
            dialogBinding.switchReminder.isChecked = false
            dialogBinding.switchReminder.text = "Notificação Personalizada ⏰"
        }

        // --- 2. GESTÃO DO CLIQUE NO TOGGLE ---
        dialogBinding.switchReminder.setOnCheckedChangeListener { buttonView, isChecked ->
            if (isChecked) {
                val timePicker = android.app.TimePickerDialog(requireContext(), { _, hourOfDay, minute ->
                    selectedHour = hourOfDay
                    selectedMinute = minute
                    buttonView.text = String.format("Aviso às %02d:%02d ⏰", hourOfDay, minute)
                }, selectedHour, selectedMinute, true)

                timePicker.setOnCancelListener { buttonView.isChecked = false }
                timePicker.show()
            } else {
                buttonView.text = "Notificação Personalizada ⏰"
            }
        }

        if (isEditing) {
            dialogBinding.etActivityName.setText(streakToEdit!!.name)
            dialogBinding.etTag.setText(streakToEdit.tag ?: "", false)
            when (streakToEdit.type) {
                "S" -> dialogBinding.rbWeekly.isChecked = true
                "M" -> dialogBinding.rbMonthly.isChecked = true
                else -> dialogBinding.rbDaily.isChecked = true
            }
            buildNotifyGrid(streakToEdit.type)
        }
        dialogBinding.rgFrequency.setOnCheckedChangeListener { _, checkedId ->
            val t = when (checkedId) {
                R.id.rbWeekly -> "S"
                R.id.rbMonthly -> "M"
                else -> "D"
            }
            if (streakToEdit == null || streakToEdit.type != t) {
                selectedNotifyDays.clear()
            }
            buildNotifyGrid(t)
        }

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(if (isEditing) "Editar" else "Nova Atividade")
            .setView(dialogBinding.root)
            .setPositiveButton("Guardar") { _, _ ->
                val name = dialogBinding.etActivityName.text.toString().trim()
                val tagName = dialogBinding.etTag.text.toString().trim()
                val finalTag = if (tagName.isNotEmpty()) tagName else null

                // Só guarda as horas se o Toggle ficou ativado!
                val finalHour = if (dialogBinding.switchReminder.isChecked) selectedHour else null
                val finalMinute = if (dialogBinding.switchReminder.isChecked) selectedMinute else null

                val selectedType = when {
                    dialogBinding.rbWeekly.isChecked -> "S"
                    dialogBinding.rbMonthly.isChecked -> "M"
                    else -> "D"
                }
                val finalNotifyDays = if (selectedType == "D") emptyList() else selectedNotifyDays.sorted()

                if (name.isNotBlank()) {
                    if (finalTag != null) {
                        val exists = tagViewModel.allTags.value?.any { it.name.trim().equals(finalTag, true) && it.type == "S" } ?: false
                        if (!exists) tagViewModel.insert(Tag(name = finalTag, color = "#757575", type = "S"))
                    }

                    if (isEditing) {
                        viewModel.update(streakToEdit!!.copy(name = name, tag = finalTag, type = selectedType, remindHour = finalHour, remindMinute = finalMinute, notifyDays = finalNotifyDays))
                        logViewModel.registrarAcao("STREAK_EDITADA", "Atividade '$name' atualizada.")
                        Toast.makeText(requireContext(), "Atualizado com sucesso!", Toast.LENGTH_SHORT).show()
                        AlarmScheduler.cancelStreakAlarm(requireContext(), streakToEdit.id)
                        if (finalHour != null && finalMinute != null) {
                            AlarmScheduler.scheduleStreakAlarm(requireContext(), streakToEdit.id, finalHour, finalMinute)
                        }
                        StreakWidgetProvider.triggerUpdate(requireContext())
                    } else {
                        val appContext = requireContext().applicationContext
                        val newStreak = Streak(name = name, tag = finalTag, type = selectedType, remindHour = finalHour, remindMinute = finalMinute, notifyDays = finalNotifyDays)
                        viewLifecycleOwner.lifecycleScope.launch {
                            val newId = withContext(Dispatchers.IO) {
                                viewModel.insertAndGetId(newStreak)
                            }
                            logViewModel.registrarAcao("STREAK_CRIADA", "Atividade '$name' criada.")
                            if (finalHour != null && finalMinute != null) {
                                AlarmScheduler.scheduleStreakAlarm(appContext, newId.toInt(), finalHour, finalMinute)
                            }
                            StreakWidgetProvider.triggerUpdate(appContext)
                        }
                    }
                }
            }.show()
    }

    private fun showStreakHistoryDialog(streak: Streak) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_calendar, null)

        val tvMonthName = dialogView.findViewById<TextView>(R.id.tvMonthName)
        val rvCalendar = dialogView.findViewById<RecyclerView>(R.id.rvCalendar)
        val btnPrev = dialogView.findViewById<ImageView>(R.id.btnPrevMonth)
        val btnNext = dialogView.findViewById<ImageView>(R.id.btnNextMonth)
        val tvRecordsList = dialogView.findViewById<TextView>(R.id.tvRecordsList)

        rvCalendar.layoutManager = GridLayoutManager(requireContext(), 7)

        // API MODERNA: Usa YearMonth em vez de Calendar
        var currentMonth = YearMonth.now()
        val monthNames = arrayOf("Janeiro", "Fevereiro", "Março", "Abril", "Maio", "Junho", "Julho", "Agosto", "Setembro", "Outubro", "Novembro", "Dezembro")
        val zone = ZoneId.systemDefault()
        val completedLocalDates: Set<LocalDate> = streak.completedDates.mapTo(HashSet(streak.completedDates.size)) {
            Instant.ofEpochMilli(it).atZone(zone).toLocalDate()
        }

        fun updateCalendar() {
            tvMonthName.text = "${monthNames[currentMonth.monthValue - 1]} ${currentMonth.year}"

            val daysList = mutableListOf<CalendarDay>()
            // Alinhamento do dia da semana: Segunda-feira = 1, Domingo = 7
            val firstDayOfMonth = currentMonth.atDay(1)
            val leadingBlanks = firstDayOfMonth.dayOfWeek.value - 1
            for (b in 0 until leadingBlanks) {
                daysList.add(CalendarDay("", isCompleted = false, isCurrentMonth = false))
            }

            val daysInMonth = currentMonth.lengthOfMonth()

            for (i in 1..daysInMonth) {
                val date = currentMonth.atDay(i)
                daysList.add(
                    CalendarDay(
                        i.toString(),
                        completedLocalDates.contains(date),
                        true
                    )
                )
            }
            rvCalendar.adapter = CalendarAdapter(daysList)
        }

        btnPrev.setOnClickListener { currentMonth = currentMonth.minusMonths(1); updateCalendar() }
        btnNext.setOnClickListener { currentMonth = currentMonth.plusMonths(1); updateCalendar() }
        updateCalendar()

        // 2. Cálculo dos Recordes Ultra Seguro (deduplicado por período)
        var maxStreak = 0
        var currentStreakCalc = 0
        var previousPeriodLd: LocalDate? = null

        val distinctPeriods = streak.completedDates.map { dateMillis ->
            val ld = Instant.ofEpochMilli(dateMillis).atZone(ZoneId.systemDefault()).toLocalDate()
            when (streak.type) {
                "S" -> ld.with(DayOfWeek.MONDAY)
                "M" -> ld.withDayOfMonth(1)
                else -> ld
            }
        }.distinct().sorted()

        for (periodLd in distinctPeriods) {
            if (previousPeriodLd == null) {
                currentStreakCalc = 1
            } else {
                val prev = previousPeriodLd
                val diff = when (streak.type) {
                    "S" -> ChronoUnit.WEEKS.between(prev, periodLd)
                    "M" -> ChronoUnit.MONTHS.between(prev, periodLd)
                    else -> ChronoUnit.DAYS.between(prev, periodLd)
                }
                if (diff == 1L) currentStreakCalc++ else currentStreakCalc = 1
            }
            if (currentStreakCalc > maxStreak) maxStreak = currentStreakCalc
            previousPeriodLd = periodLd
        }

        val typeText = when(streak.type) {
            "S" -> "semanas"
            "M" -> "meses"
            else -> "dias"
        }

        tvRecordsList.text = "🔥 Maior sequência: $maxStreak $typeText\n⚡ Sequência atual: ${streak.count} $typeText"

        MaterialAlertDialogBuilder(requireContext())
            .setView(dialogView)
            .setPositiveButton("Fechar", null)
            .show()
    }

    override fun onDestroyView() { super.onDestroyView(); _binding = null }
}