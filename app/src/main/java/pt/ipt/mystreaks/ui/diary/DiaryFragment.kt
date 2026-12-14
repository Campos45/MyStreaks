package pt.ipt.mystreaks.ui.diary

import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pt.ipt.mystreaks.R
import pt.ipt.mystreaks.data.AppDatabase
import pt.ipt.mystreaks.data.model.Streak
import pt.ipt.mystreaks.data.model.Tag
import pt.ipt.mystreaks.data.model.Task
import pt.ipt.mystreaks.data.repository.DiaryRepository
import pt.ipt.mystreaks.data.repository.LogRepository
import pt.ipt.mystreaks.data.repository.StreakRepository
import pt.ipt.mystreaks.data.repository.TaskRepository
import pt.ipt.mystreaks.databinding.FragmentDiaryBinding
import pt.ipt.mystreaks.services.DiaryAlarmReceiver
import pt.ipt.mystreaks.ui.logs.LogViewModel
import pt.ipt.mystreaks.ui.logs.LogViewModelFactory
import pt.ipt.mystreaks.ui.settings.TagViewModel
import pt.ipt.mystreaks.ui.tasks.TaskAdapter
import pt.ipt.mystreaks.ui.tasks.TaskDialogs
import pt.ipt.mystreaks.ui.tasks.TaskFormDialog
import pt.ipt.mystreaks.utils.AlarmScheduler
import pt.ipt.mystreaks.utils.DateHelper
import pt.ipt.mystreaks.utils.setInfoTooltip
import pt.ipt.mystreaks.widget.DiaryWidgetProvider
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

class DiaryFragment : Fragment(R.layout.fragment_diary) {

    private var _binding: FragmentDiaryBinding? = null
    private val binding get() = _binding!!

    private val database by lazy { AppDatabase.getDatabase(requireContext().applicationContext) }
    private val diaryRepository by lazy { DiaryRepository(database.diaryDao()) }
    private val taskRepository by lazy { TaskRepository(database.taskDao()) }
    private val streakRepository by lazy { StreakRepository(database.streakDao()) }
    private val viewModel: DiaryViewModel by activityViewModels {
        DiaryViewModelFactory(diaryRepository, taskRepository, streakRepository)
    }
    private val tagViewModel: TagViewModel by activityViewModels()
    private val logRepository by lazy { LogRepository(database.appLogDao()) }
    private val logViewModel: LogViewModel by activityViewModels { LogViewModelFactory(logRepository) }

    private var currentMonth: YearMonth = YearMonth.now()
    private var selectedDate: LocalDate = LocalDate.now()
    private var lastLoadedContent: String = ""
    private var lastObservedDateMillis: Long? = null
    private var selectedMood: String? = null
    private var lastLoadedMood: String? = null
    private var cachedNotesDates: Set<LocalDate> = emptySet()
    private var cachedTasksDates: Set<LocalDate> = emptySet()
    private var cachedStreakDates: Set<LocalDate> = emptySet()

    private val moodOptions = listOf("😄", "🙂", "😐", "😔", "😤", "😴")
    private val moodViews = mutableListOf<android.widget.TextView>()

    private lateinit var calendarAdapter: DiaryCalendarAdapter
    private lateinit var taskAdapter: TaskAdapter

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        _binding = FragmentDiaryBinding.bind(view)

        setupCalendar()
        setupMoodPicker()
        setupTasksList()
        setupListeners()
        setupObservers()
        setupTooltips()
    }

    private fun setupMoodPicker() {
        binding.layoutMoodButtons.removeAllViews()
        moodViews.clear()
        val dp = resources.displayMetrics.density
        for (emoji in moodOptions) {
            val tv = android.widget.TextView(requireContext()).apply {
                text = emoji
                textSize = 20f
                setPadding((8 * dp).toInt(), (4 * dp).toInt(), (8 * dp).toInt(), (4 * dp).toInt())
                tag = emoji
                setOnClickListener {
                    selectedMood = if (selectedMood == emoji) null else emoji
                    updateMoodSelectionUI()
                }
            }
            moodViews.add(tv)
            binding.layoutMoodButtons.addView(tv)
        }
        updateMoodSelectionUI()
    }

    private fun updateMoodSelectionUI() {
        val selectedBg = androidx.core.content.ContextCompat.getColor(requireContext(), R.color.primary)
        for (tv in moodViews) {
            val isSel = (tv.tag as? String) == selectedMood
            tv.alpha = if (isSel || selectedMood == null) 1.0f else 0.45f
            tv.setBackgroundColor(if (isSel) android.graphics.Color.argb(45, android.graphics.Color.red(selectedBg), android.graphics.Color.green(selectedBg), android.graphics.Color.blue(selectedBg)) else android.graphics.Color.TRANSPARENT)
        }
    }

    private fun setupCalendar() {
        calendarAdapter = DiaryCalendarAdapter { pickedDate ->
            autoSaveCurrentNoteIfChanged()
            selectedDate = pickedDate
            viewModel.selectDate(pickedDate)
            calendarAdapter.setSelectedDate(pickedDate)
            updateSelectedDateHeader(pickedDate)
        }
        binding.rvCalendar.layoutManager = GridLayoutManager(requireContext(), 7)
        binding.rvCalendar.adapter = calendarAdapter
        updateMonthView()
        updateSelectedDateHeader(selectedDate)
    }

    private fun setupTasksList() {
        taskAdapter = TaskAdapter(
            onTaskUpdate = { updatedTask ->
                viewModel.updateTask(updatedTask)
                if (updatedTask.isCompleted) {
                    AlarmScheduler.cancelAllTaskAlarms(requireContext(), updatedTask.id, updatedTask.name)
                } else {
                    AlarmScheduler.scheduleTaskAlarms(requireContext(), updatedTask)
                }
                DiaryWidgetProvider.triggerUpdate(requireContext())
            },
            onEditClicked = { task -> showAddTaskForDayDialog(task) },
            onArchiveClicked = { task ->
                viewModel.updateTask(task.copy(isArchived = true))
                AlarmScheduler.cancelAllTaskAlarms(requireContext(), task.id, task.name)
                DiaryWidgetProvider.triggerUpdate(requireContext())
                Snackbar.make(binding.root, getString(R.string.archive), Snackbar.LENGTH_LONG)
                    .setAction(getString(R.string.undo)) {
                        viewModel.updateTask(task.copy(isArchived = false))
                        if (!task.isCompleted && task.dueDate != null) {
                            AlarmScheduler.scheduleTaskDueAlarm(requireContext(), task.id, task.name, task.dueDate)
                            AlarmScheduler.scheduleTaskWeekReminder(requireContext(), task.id, task.name, task.dueDate, task.reminderMinutesBefore)
                        }
                        DiaryWidgetProvider.triggerUpdate(requireContext())
                    }.show()
            },
            onDeleteClicked = { task ->
                viewModel.deleteTask(task)
                AlarmScheduler.cancelAllTaskAlarms(requireContext(), task.id, task.name)
                DiaryWidgetProvider.triggerUpdate(requireContext())
                Snackbar.make(binding.root, getString(R.string.delete), Snackbar.LENGTH_LONG)
                    .setAction(getString(R.string.undo)) {
                        viewModel.restoreTask(task)
                        if (!task.isCompleted && !task.isArchived && task.dueDate != null) {
                            AlarmScheduler.scheduleTaskDueAlarm(requireContext(), task.id, task.name, task.dueDate)
                            AlarmScheduler.scheduleTaskWeekReminder(requireContext(), task.id, task.name, task.dueDate, task.reminderMinutesBefore)
                        }
                        DiaryWidgetProvider.triggerUpdate(requireContext())
                    }.show()
            },
            onCompleteRequested = { candidateTask, onCancel ->
                TaskDialogs.showCompletionNoteDialog(
                    context = requireContext(),
                    task = candidateTask,
                    onComplete = { completedTask ->
                        viewModel.updateTask(completedTask)
                        AlarmScheduler.cancelAllTaskAlarms(requireContext(), completedTask.id, completedTask.name)
                        DiaryWidgetProvider.triggerUpdate(requireContext())
                        logViewModel.registrarAcao("DIARIO_TAREFA", "Concluiu '${completedTask.name}' no Diário")
                    },
                    onCancel = onCancel
                )
            }
        )
        binding.rvDiaryTasks.layoutManager = LinearLayoutManager(requireContext())
        binding.rvDiaryTasks.adapter = taskAdapter
    }

    private fun setupListeners() {
        binding.btnPrevMonth.setOnClickListener {
            currentMonth = currentMonth.minusMonths(1)
            updateMonthView()
        }

        binding.btnNextMonth.setOnClickListener {
            currentMonth = currentMonth.plusMonths(1)
            updateMonthView()
        }

        binding.btnToday.setOnClickListener {
            autoSaveCurrentNoteIfChanged()
            val today = LocalDate.now()
            currentMonth = YearMonth.from(today)
            selectedDate = today
            viewModel.selectDate(today)
            updateMonthView()
            calendarAdapter.setSelectedDate(today)
            updateSelectedDateHeader(today)
        }

        binding.btnSaveDiaryNote.setOnClickListener {
            val content = binding.etDiaryContent.text.toString()
            viewModel.saveNote(selectedDate, content, selectedMood)
            lastLoadedContent = content.trim()
            lastLoadedMood = selectedMood
            DiaryAlarmReceiver.scheduleDailyReminder(requireContext())
            pt.ipt.mystreaks.widget.DiaryWidgetProvider.triggerUpdate(requireContext())
            Toast.makeText(requireContext(), R.string.diary_note_saved, Toast.LENGTH_SHORT).show()
            logViewModel.registrarAcao("DIARIO", "Guardou nota do diário para $selectedDate")
        }

        binding.btnAddDiaryTask.setOnClickListener {
            showAddTaskForDayDialog(null)
        }
    }

    private fun setupObservers() {
        viewModel.currentDayEntry.observe(viewLifecycleOwner) { entry ->
            val targetDateMillis = DateHelper.startOfDayMillis(selectedDate)
            val dateChanged = lastObservedDateMillis != targetDateMillis
            lastObservedDateMillis = targetDateMillis

            val text = entry?.content ?: ""
            lastLoadedContent = text
            lastLoadedMood = entry?.mood

            if (dateChanged || !binding.etDiaryContent.hasFocus()) {
                selectedMood = entry?.mood
                updateMoodSelectionUI()
                val currentText = binding.etDiaryContent.text.toString()
                if (dateChanged || currentText.trim() != text.trim()) {
                    binding.etDiaryContent.setText(text)
                }
            }
        }

        viewModel.currentDayTasks.observe(viewLifecycleOwner) { tasks ->
            taskAdapter.submitList(tasks)
            if (tasks.isNullOrEmpty()) {
                binding.tvNoDiaryTasks.visibility = View.VISIBLE
                binding.rvDiaryTasks.visibility = View.GONE
            } else {
                binding.tvNoDiaryTasks.visibility = View.GONE
                binding.rvDiaryTasks.visibility = View.VISIBLE
            }
        }

        viewModel.datesWithNotes.observe(viewLifecycleOwner) { dates ->
            cachedNotesDates = dates ?: emptySet()
            calendarAdapter.setIndicators(cachedNotesDates, cachedTasksDates, cachedStreakDates)
        }

        viewModel.datesWithTasks.observe(viewLifecycleOwner) { dates ->
            cachedTasksDates = dates ?: emptySet()
            calendarAdapter.setIndicators(cachedNotesDates, cachedTasksDates, cachedStreakDates)
        }

        viewModel.datesWithCompletedStreaks.observe(viewLifecycleOwner) { dates ->
            cachedStreakDates = dates ?: emptySet()
            calendarAdapter.setIndicators(cachedNotesDates, cachedTasksDates, cachedStreakDates)
        }

        viewModel.currentDayCompletedStreaks.observe(viewLifecycleOwner) { streaks ->
            renderCompletedStreaks(streaks ?: emptyList())
        }

        tagViewModel.allTags.observe(viewLifecycleOwner) { allTags ->
            taskAdapter.setTags(allTags.filter { it.type == "T" })
        }
    }

    private fun renderCompletedStreaks(streaks: List<Streak>) {
        val container = binding.layoutDiaryStreaks
        container.removeAllViews()
        if (streaks.isEmpty()) {
            binding.tvNoDiaryStreaks.visibility = View.VISIBLE
            container.visibility = View.GONE
            return
        }
        binding.tvNoDiaryStreaks.visibility = View.GONE
        container.visibility = View.VISIBLE

        val ctx = requireContext()
        val dp = resources.displayMetrics.density
        val bgColor = ContextCompat.getColor(ctx, R.color.background)
        val textPrimary = ContextCompat.getColor(ctx, R.color.text_primary)
        val textSecondary = ContextCompat.getColor(ctx, R.color.text_secondary)

        for (streak in streaks) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(bgColor)
                setPadding((12 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt(), (10 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (6 * dp).toInt() }
            }

            val icon = TextView(ctx).apply {
                text = "🔥"
                textSize = 15f
                setPadding(0, 0, (8 * dp).toInt(), 0)
            }
            val title = TextView(ctx).apply {
                text = streak.name
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(textPrimary)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val meta = TextView(ctx).apply {
                val periodLabel = when (streak.type) {
                    "S" -> "Semanal"
                    "M" -> "Mensal"
                    else -> "Diária"
                }
                text = "$periodLabel · ${streak.count}🔥"
                textSize = 12f
                setTextColor(textSecondary)
            }
            row.addView(icon)
            row.addView(title)
            row.addView(meta)
            container.addView(row)
        }
    }

    private fun setupTooltips() {
        binding.btnPrevMonth.setInfoTooltip(R.string.tooltip_prev_month)
        binding.btnNextMonth.setInfoTooltip(R.string.tooltip_next_month)
        binding.btnToday.setInfoTooltip(R.string.tooltip_today)
        binding.btnSaveDiaryNote.setInfoTooltip(R.string.tooltip_save_diary)
        binding.btnAddDiaryTask.setInfoTooltip(R.string.tooltip_diary_add_task)
    }

    private fun updateMonthView() {
        val locale = Locale.getDefault()
        val formatter = DateTimeFormatter.ofPattern("MMMM yyyy", locale)
        val formatted = currentMonth.format(formatter)
        binding.tvCurrentMonth.text = formatted.replaceFirstChar {
            if (it.isLowerCase()) it.titlecase(locale) else it.toString()
        }
        calendarAdapter.setMonth(currentMonth)
        calendarAdapter.setSelectedDate(selectedDate)
        calendarAdapter.setIndicators(cachedNotesDates, cachedTasksDates, cachedStreakDates)
    }

    private fun updateSelectedDateHeader(date: LocalDate) {
        val locale = Locale.getDefault()
        val formatter = DateTimeFormatter.ofPattern("EEEE, dd MMMM yyyy", locale)
        val formatted = date.format(formatter).replaceFirstChar {
            if (it.isLowerCase()) it.titlecase(locale) else it.toString()
        }
        val today = LocalDate.now()
        val suffix = when (date) {
            today -> " (${getString(R.string.today)})"
            today.plusDays(1) -> " (${getString(R.string.tomorrow)})"
            today.minusDays(1) -> " (${getString(R.string.yesterday)})"
            else -> ""
        }
        binding.tvSelectedDateHeader.text = "$formatted$suffix"
    }

    private fun autoSaveCurrentNoteIfChanged() {
        val currentText = binding.etDiaryContent.text.toString().trim()
        if (currentText != lastLoadedContent.trim() || selectedMood != lastLoadedMood) {
            viewModel.saveNote(selectedDate, currentText, selectedMood)
            lastLoadedContent = currentText
            lastLoadedMood = selectedMood
        }
    }

    private fun showAddTaskForDayDialog(taskToEdit: Task?) {
        val taskTags = tagViewModel.allTags.value?.filter { it.type == "T" } ?: emptyList()
        val isEditing = taskToEdit != null
        val defaultDue = DateHelper.endOfDayMillis(selectedDate)
        val appContext = requireContext().applicationContext

        TaskFormDialog.show(
            context = requireContext(),
            layoutInflater = layoutInflater,
            taskTags = taskTags,
            taskToEdit = taskToEdit,
            defaultDueDateMillis = defaultDue,
            customCreateTitle = getString(R.string.diary_add_task)
        ) { result ->
            if (result.tag != null) {
                val exists = taskTags.any { it.name.trim().equals(result.tag, true) }
                if (!exists) tagViewModel.insert(Tag(name = result.tag, color = "#757575", type = "T"))
            }

            if (isEditing) {
                val updated = taskToEdit!!.copy(
                    name = result.name,
                    subTasks = result.subTasks,
                    tag = result.tag,
                    notes = result.notes,
                    dueDate = result.dueDate,
                    endDate = result.endDate,
                    isAllDay = result.isAllDay,
                    priority = result.priority,
                    reminderMinutesBefore = if (result.isAllDay) null else (taskToEdit.reminderMinutesBefore ?: 15)
                )
                viewModel.updateTask(updated)
                AlarmScheduler.cancelAllTaskAlarms(appContext, taskToEdit.id, taskToEdit.name)
                if (!updated.isCompleted && !updated.isArchived && result.dueDate != null) {
                    AlarmScheduler.scheduleTaskAlarms(appContext, updated)
                }
                DiaryWidgetProvider.triggerUpdate(appContext)
            } else {
                val newTask = Task(
                    name = result.name,
                    subTasks = result.subTasks,
                    tag = result.tag,
                    notes = result.notes,
                    dueDate = result.dueDate,
                    endDate = result.endDate,
                    isAllDay = result.isAllDay,
                    priority = result.priority,
                    reminderMinutesBefore = if (result.isAllDay) null else 15
                )
                val day = selectedDate
                viewLifecycleOwner.lifecycleScope.launch {
                    val newId = withContext(Dispatchers.IO) {
                        viewModel.insertTaskAndGetId(newTask)
                    }
                    if (result.dueDate != null) {
                        AlarmScheduler.scheduleTaskAlarms(appContext, newTask.copy(id = newId.toInt()))
                    }
                    DiaryAlarmReceiver.scheduleDailyReminder(appContext)
                    DiaryWidgetProvider.triggerUpdate(appContext)
                    logViewModel.registrarAcao("DIARIO_TAREFA", "Criou tarefa '${result.name}' para $day")
                }
            }
        }
    }

    override fun onPause() {
        super.onPause()
        if (_binding != null) {
            autoSaveCurrentNoteIfChanged()
            DiaryWidgetProvider.triggerUpdate(requireContext())
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
