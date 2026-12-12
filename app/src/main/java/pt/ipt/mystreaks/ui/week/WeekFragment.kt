package pt.ipt.mystreaks.ui.week

import android.app.AlertDialog
import android.app.TimePickerDialog
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import pt.ipt.mystreaks.R
import pt.ipt.mystreaks.data.AppDatabase
import pt.ipt.mystreaks.data.model.Task
import pt.ipt.mystreaks.data.repository.LogRepository
import pt.ipt.mystreaks.data.repository.TaskRepository
import pt.ipt.mystreaks.databinding.DialogWeekActivityBinding
import pt.ipt.mystreaks.databinding.FragmentWeekBinding
import pt.ipt.mystreaks.ui.logs.LogViewModel
import pt.ipt.mystreaks.ui.logs.LogViewModelFactory
import pt.ipt.mystreaks.ui.tasks.TaskDialogs
import pt.ipt.mystreaks.ui.tasks.TaskViewModel
import pt.ipt.mystreaks.ui.tasks.TaskViewModelFactory
import pt.ipt.mystreaks.utils.AlarmScheduler
import pt.ipt.mystreaks.utils.DateHelper
import pt.ipt.mystreaks.utils.WeekRecurrenceHelper
import pt.ipt.mystreaks.utils.setInfoTooltip
import pt.ipt.mystreaks.widget.DiaryWidgetProvider
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

class WeekFragment : Fragment(R.layout.fragment_week) {

    private var _binding: FragmentWeekBinding? = null
    private val binding get() = _binding!!

    private val database by lazy { AppDatabase.getDatabase(requireContext().applicationContext) }
    private val taskRepository by lazy { TaskRepository(database.taskDao()) }
    private val taskViewModel: TaskViewModel by activityViewModels { TaskViewModelFactory(taskRepository) }
    private val logRepository by lazy { LogRepository(database.appLogDao()) }
    private val logViewModel: LogViewModel by activityViewModels { LogViewModelFactory(logRepository) }

    private var currentWeekStart: LocalDate = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    private var allScheduledTasks: List<Task> = emptyList()
    private var lastRenderedWeekStart: LocalDate? = null
    private var lastRenderedToday: LocalDate? = null
    private var lastRenderedWeekTasks: List<Task>? = null

    private class DayColumnHolder(
        var dayDate: LocalDate,
        val tvDom: TextView,
        val tvDow: TextView,
        val tasksContainer: LinearLayout
    )

    private val dayHolders = ArrayList<DayColumnHolder>(7)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        _binding = FragmentWeekBinding.bind(view)

        initWeekColumns()

        binding.btnPrevWeek.setOnClickListener {
            currentWeekStart = currentWeekStart.minusWeeks(1)
            renderWeek()
        }
        binding.btnNextWeek.setOnClickListener {
            currentWeekStart = currentWeekStart.plusWeeks(1)
            renderWeek()
        }
        binding.btnWeekToday.setOnClickListener {
            currentWeekStart = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            renderWeek()
        }

        binding.btnPrevWeek.setInfoTooltip(R.string.tooltip_prev_month)
        binding.btnNextWeek.setInfoTooltip(R.string.tooltip_next_month)
        binding.btnWeekToday.setInfoTooltip(R.string.tooltip_today)

        taskViewModel.pendingTasks.observe(viewLifecycleOwner) { refreshFromCombined() }
        taskViewModel.completedTasks.observe(viewLifecycleOwner) { refreshFromCombined() }

        renderWeek()
    }

    private fun initWeekColumns() {
        dayHolders.clear()
        binding.weekHeaderRow.removeAllViews()
        binding.weekColumnsContainer.removeAllViews()

        val dayNames = listOf(
            getString(R.string.diary_day_mon),
            getString(R.string.diary_day_tue),
            getString(R.string.diary_day_wed),
            getString(R.string.diary_day_thu),
            getString(R.string.diary_day_fri),
            getString(R.string.diary_day_sat),
            getString(R.string.diary_day_sun)
        )
        val dp = resources.displayMetrics.density
        val ctx = requireContext()

        for (i in 0 until 7) {
            val initialDate = currentWeekStart.plusDays(i.toLong())
            lateinit var holder: DayColumnHolder

            val headerCell = LinearLayout(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(2, (6 * dp).toInt(), 2, (6 * dp).toInt())
                setOnClickListener { showAddOrEditWeekActivityDialog(holder.dayDate, null) }
            }

            val tvDow = TextView(ctx).apply {
                text = dayNames[i]
                textSize = 11f
                gravity = Gravity.CENTER
                setTypeface(null, Typeface.BOLD)
            }

            val tvDom = TextView(ctx).apply {
                textSize = 14f
                gravity = Gravity.CENTER
                setTypeface(null, Typeface.BOLD)
                val size = (28 * dp).toInt()
                layoutParams = LinearLayout.LayoutParams(size, size).apply {
                    topMargin = (2 * dp).toInt()
                }
            }

            headerCell.addView(tvDow)
            headerCell.addView(tvDom)
            binding.weekHeaderRow.addView(headerCell)

            val dayColumn = LinearLayout(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins((2 * dp).toInt(), 0, (2 * dp).toInt(), 0)
                }
                orientation = LinearLayout.VERTICAL
                minimumHeight = (360 * dp).toInt()
                setPadding((2 * dp).toInt(), (4 * dp).toInt(), (2 * dp).toInt(), (16 * dp).toInt())
                setOnClickListener { showAddOrEditWeekActivityDialog(holder.dayDate, null) }
            }

            val tasksContainer = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }

            val addHint = TextView(ctx).apply {
                text = "+"
                textSize = 16f
                gravity = Gravity.CENTER
                setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
                alpha = 0.5f
                setPadding(0, (8 * dp).toInt(), 0, (8 * dp).toInt())
                setOnClickListener { showAddOrEditWeekActivityDialog(holder.dayDate, null) }
            }

            dayColumn.addView(tasksContainer)
            dayColumn.addView(addHint)
            binding.weekColumnsContainer.addView(dayColumn)

            holder = DayColumnHolder(initialDate, tvDom, tvDow, tasksContainer)
            dayHolders.add(holder)
        }
    }

    private fun refreshFromCombined() {
        val pending = taskViewModel.pendingTasks.value ?: emptyList()
        val completed = taskViewModel.completedTasks.value ?: emptyList()
        allScheduledTasks = (pending + completed).filter { !it.isArchived && it.dueDate != null }
        renderWeek()
    }

    private fun renderWeek() {
        if (_binding == null || dayHolders.size != 7) return
        val weekEnd = currentWeekStart.plusDays(6)
        val weekStartMillis = DateHelper.startOfDayMillis(currentWeekStart)
        val weekEndMillis = DateHelper.endOfDayMillis(weekEnd)

        val visibleWeekTasks = allScheduledTasks
            .filter { it.dueDate != null && it.dueDate!! in weekStartMillis..weekEndMillis }
            .sortedWith(compareBy<Task> { it.dueDate }.thenBy { it.id })

        val today = LocalDate.now()
        if (lastRenderedWeekStart == currentWeekStart &&
            lastRenderedToday == today &&
            lastRenderedWeekTasks == visibleWeekTasks
        ) {
            return
        }
        lastRenderedWeekStart = currentWeekStart
        lastRenderedToday = today
        lastRenderedWeekTasks = visibleWeekTasks

        val locale = Locale.getDefault()
        val rangeFmt = DateTimeFormatter.ofPattern("dd MMM", locale)
        binding.tvWeekRange.text = "${currentWeekStart.format(rangeFmt)} - ${weekEnd.format(rangeFmt)}"

        val ctx = requireContext()
        val dp = resources.displayMetrics.density
        val primaryColor = ContextCompat.getColor(ctx, R.color.primary)
        val secondaryColor = ContextCompat.getColor(ctx, R.color.text_secondary)
        val primaryTextColor = ContextCompat.getColor(ctx, R.color.text_primary)
        val zone = ZoneId.systemDefault()

        val tasksByDay = visibleWeekTasks.groupBy {
            Instant.ofEpochMilli(it.dueDate!!).atZone(zone).toLocalDate()
        }

        for (i in 0 until 7) {
            val holder = dayHolders[i]
            val dayDate = currentWeekStart.plusDays(i.toLong())
            holder.dayDate = dayDate
            val isToday = dayDate == today

            holder.tvDow.setTextColor(if (isToday) primaryColor else secondaryColor)
            holder.tvDom.text = dayDate.dayOfMonth.toString()
            if (isToday) {
                holder.tvDom.setBackgroundResource(R.drawable.bg_diary_day_selected)
                holder.tvDom.setTextColor(Color.WHITE)
            } else {
                holder.tvDom.background = null
                holder.tvDom.setTextColor(primaryTextColor)
            }

            holder.tasksContainer.removeAllViews()
            val dayTasks = tasksByDay[dayDate].orEmpty()
            for (task in dayTasks) {
                holder.tasksContainer.addView(
                    createActivityCard(dayDate, task, dp, primaryColor, secondaryColor)
                )
            }
        }
    }

    private fun createActivityCard(
        dayDate: LocalDate,
        task: Task,
        dp: Float,
        primaryColor: Int,
        secondaryColor: Int
    ): View {
        val ctx = requireContext()
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = (6 * dp).toInt()
            }
            setPadding((5 * dp).toInt(), (6 * dp).toInt(), (5 * dp).toInt(), (6 * dp).toInt())

            val bgColor = if (task.isCompleted) COMPLETED_CARD_BG else primaryColor
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 8 * dp
                setColor(bgColor)
            }
            setOnClickListener { showActivityDetailsDialog(dayDate, task) }
        }

        val zone = ZoneId.systemDefault()
        val startZdt = Instant.ofEpochMilli(task.dueDate!!).atZone(zone).toLocalTime()
        val timeText = if (task.endDate != null) {
            val endZdt = Instant.ofEpochMilli(task.endDate!!).atZone(zone).toLocalTime()
            "${startZdt.format(TIME_FMT)}-${endZdt.format(TIME_FMT)}"
        } else {
            startZdt.format(TIME_FMT)
        }

        val textColor = if (task.isCompleted) secondaryColor else Color.WHITE

        val tvTime = TextView(ctx).apply {
            text = timeText
            textSize = 9.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(textColor)
            maxLines = 1
        }

        val tvName = TextView(ctx).apply {
            text = task.name
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(textColor)
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            if (task.isCompleted) {
                paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
            }
        }

        card.addView(tvTime)
        card.addView(tvName)
        return card
    }

    private fun showActivityDetailsDialog(dayDate: LocalDate, task: Task) {
        val zone = ZoneId.systemDefault()
        val startTime = Instant.ofEpochMilli(task.dueDate!!).atZone(zone).toLocalTime().format(TIME_FMT)
        val endTime = task.endDate?.let {
            Instant.ofEpochMilli(it).atZone(zone).toLocalTime().format(TIME_FMT)
        }
        val timeRange = if (endTime != null) "$startTime - $endTime" else startTime

        val details = buildString {
            append("📅 ${dayDate.format(DATE_FMT)}\n")
            append("⏰ $timeRange\n")
            if (!task.notes.isNullOrBlank()) {
                append("\n📝 ${task.notes}")
            }
            if (task.isCompleted && !task.completionNote.isNullOrBlank()) {
                append("\n\n✅ ${task.completionNote}")
            }
        }

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(task.name)
            .setMessage(details)
            .setPositiveButton(if (task.isCompleted) "Reabrir" else getString(R.string.btn_complete_with_note)) { _, _ ->
                if (!task.isCompleted) {
                    TaskDialogs.showCompletionNoteDialog(
                        context = requireContext(),
                        task = task,
                        onComplete = { completedTask ->
                            taskViewModel.update(completedTask)
                            AlarmScheduler.cancelAllTaskAlarms(requireContext(), completedTask.id, completedTask.name)
                            DiaryWidgetProvider.triggerUpdate(requireContext())
                            logViewModel.registrarAcao("SEMANA", "Concluiu atividade '${completedTask.name}'")
                        },
                        onCancel = {}
                    )
                } else {
                    taskViewModel.update(
                        task.copy(
                            isCompleted = false,
                            completionDate = null,
                            completionNote = null
                        )
                    )
                    AlarmScheduler.scheduleTaskDueAlarm(requireContext(), task.id, task.name, task.dueDate)
                    AlarmScheduler.scheduleTaskWeekReminder(requireContext(), task.id, task.name, task.dueDate, task.reminderMinutesBefore)
                    DiaryWidgetProvider.triggerUpdate(requireContext())
                    logViewModel.registrarAcao("SEMANA", "Reabriu atividade '${task.name}'")
                }
            }
            .setNeutralButton(R.string.action_edit) { _, _ ->
                showAddOrEditWeekActivityDialog(dayDate, task)
            }
            .setNegativeButton(R.string.delete) { _, _ ->
                val recId = task.recurrenceId
                if (recId != null) {
                    MaterialAlertDialogBuilder(requireContext())
                        .setTitle(R.string.delete)
                        .setMessage(getString(R.string.week_delete_series_prompt))
                        .setPositiveButton(R.string.week_delete_single) { _, _ ->
                            AlarmScheduler.cancelAllTaskAlarms(requireContext(), task.id, task.name)
                            taskViewModel.delete(task)
                            DiaryWidgetProvider.triggerUpdate(requireContext())
                        }
                        .setNegativeButton(R.string.week_delete_series) { _, _ ->
                            val appCtx = requireContext().applicationContext
                            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                                val deleted = taskRepository.deleteByRecurrenceId(recId)
                                for (t in deleted) {
                                    AlarmScheduler.cancelAllTaskAlarms(appCtx, t.id, t.name)
                                }
                                DiaryWidgetProvider.triggerUpdate(appCtx)
                            }
                            logViewModel.registrarAcao("SEMANA", "Eliminou série '${task.name}'")
                        }
                        .setNeutralButton(R.string.cancel, null)
                        .show()
                } else {
                    AlarmScheduler.cancelAllTaskAlarms(requireContext(), task.id, task.name)
                    taskViewModel.delete(task)
                    DiaryWidgetProvider.triggerUpdate(requireContext())
                    Toast.makeText(requireContext(), R.string.delete, Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }

    private fun showAddOrEditWeekActivityDialog(dayDate: LocalDate, taskToEdit: Task?) {
        val dialogBinding = DialogWeekActivityBinding.inflate(layoutInflater)
        val isEditing = taskToEdit != null

        var startTime = if (taskToEdit?.dueDate != null) {
            Instant.ofEpochMilli(taskToEdit.dueDate!!).atZone(ZoneId.systemDefault()).toLocalTime()
        } else {
            LocalTime.of(9, 0)
        }

        var endTime = if (taskToEdit?.endDate != null) {
            Instant.ofEpochMilli(taskToEdit.endDate!!).atZone(ZoneId.systemDefault()).toLocalTime()
        } else {
            startTime.plusHours(1)
        }

        var reminderMinutes: Int? = if (isEditing) taskToEdit?.reminderMinutesBefore else 15

        val dateFmt = DateTimeFormatter.ofPattern("EEEE, dd/MM/yyyy", Locale.getDefault())
        val timeFmt = DateTimeFormatter.ofPattern("HH:mm")

        dialogBinding.tvDialogWeekTitle.text = if (isEditing) getString(R.string.edit_task_title) else getString(R.string.new_task_title)
        dialogBinding.tvDialogWeekDate.text = dayDate.format(dateFmt).replaceFirstChar { it.titlecase(Locale.getDefault()) }
        dialogBinding.btnStartTime.text = "Início: ${startTime.format(timeFmt)}"
        dialogBinding.btnEndTime.text = "Fim: ${endTime.format(timeFmt)}"

        fun updateReminderText() {
            dialogBinding.btnReminderBefore.text = if (reminderMinutes == null) {
                "🔕 Sem notificação"
            } else {
                "🔔 Avisar antes: ${reminderMinutes} min"
            }
        }
        updateReminderText()

        dialogBinding.btnReminderBefore.setOnClickListener {
            val labels = arrayOf("🔕 Sem notificação", "5 minutos", "10 minutos", "15 minutos (padrão)", "30 minutos", "60 minutos")
            val values = arrayOf<Int?>(null, 5, 10, 15, 30, 60)
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Notificar antes do início")
                .setItems(labels) { _, which ->
                    reminderMinutes = values[which]
                    updateReminderText()
                }
                .show()
        }

        // Recurrence setup (only when creating a new task)
        val selectedDays = mutableSetOf(dayDate.dayOfWeek)
        if (isEditing) {
            dialogBinding.layoutRecurrenceSection.visibility = View.GONE
        } else {
            dialogBinding.layoutRecurrenceSection.visibility = View.VISIBLE
            val locale = Locale.getDefault()
            val shortDays = DayOfWeek.values().map { dow ->
                dow to dow.getDisplayName(java.time.format.TextStyle.NARROW, locale).uppercase(locale)
            }
            shortDays.forEach { (dow, label) ->
                val cb = CheckBox(requireContext()).apply {
                    text = label
                    isChecked = selectedDays.contains(dow)
                    setOnCheckedChangeListener { _, checked ->
                        if (checked) selectedDays.add(dow) else selectedDays.remove(dow)
                    }
                }
                dialogBinding.layoutWeekdayCheckboxes.addView(cb)
            }

            dialogBinding.rgRecurrenceMode.setOnCheckedChangeListener { _, checkedId ->
                dialogBinding.layoutWeeklyOptions.visibility = if (checkedId == R.id.rbWeeklyDays) View.VISIBLE else View.GONE
                dialogBinding.layoutIntervalOptions.visibility = if (checkedId == R.id.rbEveryXDays) View.VISIBLE else View.GONE
            }

            dialogBinding.cbWeeklyInfinite.setOnCheckedChangeListener { _, isChecked ->
                dialogBinding.etWeeksCount.isEnabled = !isChecked
            }
            dialogBinding.cbIntervalInfinite.setOnCheckedChangeListener { _, isChecked ->
                dialogBinding.etIntervalDurationDays.isEnabled = !isChecked
            }
        }

        if (isEditing) {
            dialogBinding.etWeekTaskName.setText(taskToEdit?.name)
            dialogBinding.etWeekTaskDesc.setText(taskToEdit?.notes ?: "")
        }

        dialogBinding.btnStartTime.setOnClickListener {
            TimePickerDialog(requireContext(), { _, hour, minute ->
                startTime = LocalTime.of(hour, minute)
                if (!endTime.isAfter(startTime)) {
                    endTime = startTime.plusHours(1)
                    dialogBinding.btnEndTime.text = "Fim: ${endTime.format(timeFmt)}"
                }
                dialogBinding.btnStartTime.text = "Início: ${startTime.format(timeFmt)}"
            }, startTime.hour, startTime.minute, true).show()
        }

        dialogBinding.btnEndTime.setOnClickListener {
            TimePickerDialog(requireContext(), { _, hour, minute ->
                val picked = LocalTime.of(hour, minute)
                if (picked.isBefore(startTime)) {
                    Toast.makeText(requireContext(), "A hora de fim não pode ser anterior ao início", Toast.LENGTH_SHORT).show()
                    endTime = startTime.plusHours(1)
                } else {
                    endTime = picked
                }
                dialogBinding.btnEndTime.text = "Fim: ${endTime.format(timeFmt)}"
            }, endTime.hour, endTime.minute, true).show()
        }

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setView(dialogBinding.root)
            .setPositiveButton(R.string.save, null)
            .setNegativeButton(R.string.cancel, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = dialogBinding.etWeekTaskName.text.toString().trim()
                val desc = dialogBinding.etWeekTaskDesc.text.toString().trim().ifEmpty { null }

                if (name.isBlank()) {
                    val err = "O nome da tarefa não pode estar vazio"
                    dialogBinding.etWeekTaskName.error = err
                    Toast.makeText(requireContext(), err, Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }

                val appContext = requireContext().applicationContext
                if (isEditing) {
                    val startMillis = dayDate.atTime(startTime).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    val endMillis = dayDate.atTime(endTime).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    taskViewModel.update(
                        taskToEdit!!.copy(
                            name = name,
                            notes = desc,
                            dueDate = startMillis,
                            endDate = endMillis,
                            reminderMinutesBefore = reminderMinutes
                        )
                    )
                    AlarmScheduler.cancelAllTaskAlarms(appContext, taskToEdit.id, taskToEdit.name)
                    if (!taskToEdit.isCompleted && !taskToEdit.isArchived) {
                        AlarmScheduler.scheduleTaskDueAlarm(appContext, taskToEdit.id, name, startMillis)
                        AlarmScheduler.scheduleTaskWeekReminder(appContext, taskToEdit.id, name, startMillis, reminderMinutes)
                    }
                    logViewModel.registrarAcao("SEMANA", "Editou atividade '$name' ($dayDate)")
                } else {
                    val targetDates = when (dialogBinding.rgRecurrenceMode.checkedRadioButtonId) {
                        R.id.rbWeeklyDays -> {
                            val weeks = dialogBinding.etWeeksCount.text.toString().toIntOrNull() ?: 4
                            val isInf = dialogBinding.cbWeeklyInfinite.isChecked
                            WeekRecurrenceHelper.generateWeeklyDates(dayDate, selectedDays, weeks, isInf)
                        }
                        R.id.rbEveryXDays -> {
                            val interval = dialogBinding.etIntervalDays.text.toString().toIntOrNull() ?: 2
                            val duration = dialogBinding.etIntervalDurationDays.text.toString().toIntOrNull() ?: 30
                            val isInf = dialogBinding.cbIntervalInfinite.isChecked
                            WeekRecurrenceHelper.generateIntervalDates(dayDate, interval, duration, isInf)
                        }
                        else -> listOf(dayDate)
                    }

                    val sharedRecurrenceId = if (targetDates.size > 1) java.util.UUID.randomUUID().toString() else null
                    val tasksToInsert = targetDates.map { date ->
                        val startMillis = date.atTime(startTime).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                        val endMillis = date.atTime(endTime).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                        Task(
                            name = name,
                            notes = desc,
                            dueDate = startMillis,
                            endDate = endMillis,
                            reminderMinutesBefore = reminderMinutes,
                            priority = 3,
                            recurrenceId = sharedRecurrenceId
                        )
                    }

                    viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                        val ids = taskRepository.insertAll(tasksToInsert)
                        tasksToInsert.forEachIndexed { idx, task ->
                            val id = ids.getOrNull(idx)?.toInt() ?: return@forEachIndexed
                            AlarmScheduler.scheduleTaskAlarms(appContext, task.copy(id = id))
                        }
                        DiaryWidgetProvider.triggerUpdate(appContext)
                    }
                    logViewModel.registrarAcao("SEMANA", "Adicionou atividade '$name' (${tasksToInsert.size} dia(s))")
                }
                DiaryWidgetProvider.triggerUpdate(appContext)
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private val TIME_FMT = DateTimeFormatter.ofPattern("HH:mm")
        private val DATE_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy")
        private val COMPLETED_CARD_BG = Color.parseColor("#30808080")
    }
}
