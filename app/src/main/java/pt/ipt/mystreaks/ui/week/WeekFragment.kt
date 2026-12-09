package pt.ipt.mystreaks.ui.week

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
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
import androidx.fragment.app.viewModels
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
import pt.ipt.mystreaks.services.TaskAlarmReceiver
import pt.ipt.mystreaks.ui.logs.LogViewModel
import pt.ipt.mystreaks.ui.logs.LogViewModelFactory
import pt.ipt.mystreaks.ui.tasks.TaskViewModel
import pt.ipt.mystreaks.ui.tasks.TaskViewModelFactory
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

    private val database by lazy { AppDatabase.getDatabase(requireContext()) }
    private val taskRepository by lazy { TaskRepository(database.taskDao()) }
    private val taskViewModel: TaskViewModel by viewModels { TaskViewModelFactory(taskRepository) }
    private val logRepository by lazy { LogRepository(database.appLogDao()) }
    private val logViewModel: LogViewModel by viewModels { LogViewModelFactory(logRepository) }

    private var currentWeekStart: LocalDate = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    private var allScheduledTasks: List<Task> = emptyList()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        _binding = FragmentWeekBinding.bind(view)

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

    private fun refreshFromCombined() {
        val pending = taskViewModel.pendingTasks.value ?: emptyList()
        val completed = taskViewModel.completedTasks.value ?: emptyList()
        allScheduledTasks = (pending + completed).filter { !it.isArchived && it.dueDate != null }
        renderWeek()
    }

    private fun renderWeek() {
        if (_binding == null) return
        val locale = Locale.getDefault()
        val rangeFmt = DateTimeFormatter.ofPattern("dd MMM", locale)
        val weekEnd = currentWeekStart.plusDays(6)
        binding.tvWeekRange.text = "${currentWeekStart.format(rangeFmt)} - ${weekEnd.format(rangeFmt)}"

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

        val today = LocalDate.now()
        val dp = resources.displayMetrics.density

        for (i in 0 until 7) {
            val dayDate = currentWeekStart.plusDays(i.toLong())
            val isToday = dayDate == today

            // Header cell: Day of week + Day of month
            val headerCell = LinearLayout(requireContext()).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(2, (6 * dp).toInt(), 2, (6 * dp).toInt())
                setOnClickListener { showAddOrEditWeekActivityDialog(dayDate, null) }
            }

            val tvDow = TextView(requireContext()).apply {
                text = dayNames[i]
                textSize = 11f
                gravity = Gravity.CENTER
                setTypeface(null, Typeface.BOLD)
                setTextColor(
                    if (isToday) ContextCompat.getColor(requireContext(), R.color.primary)
                    else ContextCompat.getColor(requireContext(), R.color.text_secondary)
                )
            }

            val tvDom = TextView(requireContext()).apply {
                text = dayDate.dayOfMonth.toString()
                textSize = 14f
                gravity = Gravity.CENTER
                setTypeface(null, Typeface.BOLD)
                val size = (28 * dp).toInt()
                layoutParams = LinearLayout.LayoutParams(size, size).apply {
                    topMargin = (2 * dp).toInt()
                }
                if (isToday) {
                    setBackgroundResource(R.drawable.bg_diary_day_selected)
                    setTextColor(Color.WHITE)
                } else {
                    setTextColor(ContextCompat.getColor(requireContext(), R.color.text_primary))
                }
            }

            headerCell.addView(tvDow)
            headerCell.addView(tvDom)
            binding.weekHeaderRow.addView(headerCell)

            // Column body for this day
            val dayColumn = LinearLayout(requireContext()).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins((2 * dp).toInt(), 0, (2 * dp).toInt(), 0)
                }
                orientation = LinearLayout.VERTICAL
                minimumHeight = (360 * dp).toInt()
                setPadding((2 * dp).toInt(), (4 * dp).toInt(), (2 * dp).toInt(), (16 * dp).toInt())
                setOnClickListener { showAddOrEditWeekActivityDialog(dayDate, null) }
            }

            val startMillis = DateHelper.startOfDayMillis(dayDate)
            val endMillis = DateHelper.endOfDayMillis(dayDate)
            val dayTasks = allScheduledTasks
                .filter { it.dueDate != null && it.dueDate!! in startMillis..endMillis }
                .sortedBy { it.dueDate }

            for (task in dayTasks) {
                dayColumn.addView(createActivityCard(dayDate, task, dp))
            }

            // Subtle "+ Add" hint at bottom of column
            val addHint = TextView(requireContext()).apply {
                text = "+"
                textSize = 16f
                gravity = Gravity.CENTER
                setTextColor(ContextCompat.getColor(requireContext(), R.color.text_secondary))
                alpha = 0.5f
                setPadding(0, (8 * dp).toInt(), 0, (8 * dp).toInt())
                setOnClickListener { showAddOrEditWeekActivityDialog(dayDate, null) }
            }
            dayColumn.addView(addHint)

            binding.weekColumnsContainer.addView(dayColumn)
        }
    }

    private fun createActivityCard(dayDate: LocalDate, task: Task, dp: Float): View {
        val card = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = (6 * dp).toInt()
            }
            setPadding((5 * dp).toInt(), (6 * dp).toInt(), (5 * dp).toInt(), (6 * dp).toInt())

            val bgColor = if (task.isCompleted) {
                Color.parseColor("#30808080")
            } else {
                ContextCompat.getColor(requireContext(), R.color.primary)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 8 * dp
                setColor(bgColor)
            }
            setOnClickListener { showActivityDetailsDialog(dayDate, task) }
        }

        val timeFmt = DateTimeFormatter.ofPattern("HH:mm")
        val startZdt = Instant.ofEpochMilli(task.dueDate!!).atZone(ZoneId.systemDefault()).toLocalTime()
        val timeText = if (task.endDate != null) {
            val endZdt = Instant.ofEpochMilli(task.endDate!!).atZone(ZoneId.systemDefault()).toLocalTime()
            "${startZdt.format(timeFmt)}-${endZdt.format(timeFmt)}"
        } else {
            startZdt.format(timeFmt)
        }

        val tvTime = TextView(requireContext()).apply {
            text = timeText
            textSize = 9.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(if (task.isCompleted) ContextCompat.getColor(requireContext(), R.color.text_secondary) else Color.WHITE)
            maxLines = 1
        }

        val tvName = TextView(requireContext()).apply {
            text = task.name
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(if (task.isCompleted) ContextCompat.getColor(requireContext(), R.color.text_secondary) else Color.WHITE)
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
        val timeFmt = DateTimeFormatter.ofPattern("HH:mm")
        val dateFmt = DateTimeFormatter.ofPattern("dd/MM/yyyy")
        val startTime = Instant.ofEpochMilli(task.dueDate!!).atZone(ZoneId.systemDefault()).toLocalTime().format(timeFmt)
        val endTime = task.endDate?.let {
            Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalTime().format(timeFmt)
        }
        val timeRange = if (endTime != null) "$startTime - $endTime" else startTime

        val details = buildString {
            append("📅 ${dayDate.format(dateFmt)}\n")
            append("⏰ $timeRange\n")
            if (!task.notes.isNullOrBlank()) {
                append("\n📝 ${task.notes}")
            }
        }

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(task.name)
            .setMessage(details)
            .setPositiveButton(if (task.isCompleted) "Reabrir" else getString(R.string.btn_complete_with_note)) { _, _ ->
                val newState = !task.isCompleted
                taskViewModel.update(
                    task.copy(
                        isCompleted = newState,
                        completionDate = if (newState) System.currentTimeMillis() else null
                    )
                )
                if (newState) {
                    cancelWeekReminder(task.id, task.name)
                } else {
                    scheduleWeekReminder(task.id, task.name, task.dueDate, task.reminderMinutesBefore)
                }
                DiaryWidgetProvider.triggerUpdate(requireContext())
            }
            .setNeutralButton(getString(R.string.tooltip_edit).substringBefore(" ")) { _, _ ->
                showAddOrEditWeekActivityDialog(dayDate, task)
            }
            .setNegativeButton(R.string.delete) { _, _ ->
                cancelWeekReminder(task.id, task.name)
                taskViewModel.delete(task)
                DiaryWidgetProvider.triggerUpdate(requireContext())
                Toast.makeText(requireContext(), R.string.delete, Toast.LENGTH_SHORT).show()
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
            val shortDays = listOf(
                DayOfWeek.MONDAY to "S",
                DayOfWeek.TUESDAY to "T",
                DayOfWeek.WEDNESDAY to "Q",
                DayOfWeek.THURSDAY to "Q",
                DayOfWeek.FRIDAY to "S",
                DayOfWeek.SATURDAY to "S",
                DayOfWeek.SUNDAY to "D"
            )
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

        MaterialAlertDialogBuilder(requireContext())
            .setView(dialogBinding.root)
            .setPositiveButton(R.string.save) { dialog, _ ->
                val name = dialogBinding.etWeekTaskName.text.toString().trim()
                val desc = dialogBinding.etWeekTaskDesc.text.toString().trim().ifEmpty { null }

                if (name.isBlank()) {
                    Toast.makeText(requireContext(), "O nome da tarefa não pode estar vazio", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }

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
                    scheduleWeekReminder(taskToEdit.id, name, startMillis, reminderMinutes)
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
                            scheduleWeekReminder(id, task.name, task.dueDate, reminderMinutes)
                        }
                    }
                    logViewModel.registrarAcao("SEMANA", "Adicionou atividade '$name' (${tasksToInsert.size} dia(s))")
                }
                DiaryWidgetProvider.triggerUpdate(requireContext())
                dialog.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun scheduleWeekReminder(taskId: Int, taskName: String, startMillis: Long?, minutesBefore: Int?) {
        if (startMillis == null || minutesBefore == null) return
        val triggerAt = startMillis - minutesBefore * 60_000L
        if (triggerAt <= System.currentTimeMillis()) return

        val alarmManager = requireContext().getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(requireContext(), TaskAlarmReceiver::class.java).apply {
            putExtra("TASK_NAME", taskName)
            putExtra("TASK_ID", taskId + 50_000)
            putExtra("IS_WEEK_REMINDER", true)
            putExtra("MINUTES_BEFORE", minutesBefore)
        }
        val pendingIntent = PendingIntent.getBroadcast(
            requireContext(),
            taskId + 50_000,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            } else {
                alarmManager.setExact(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            }
        } catch (e: SecurityException) {
            alarmManager.set(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
        }
    }

    private fun cancelWeekReminder(taskId: Int, taskName: String) {
        val alarmManager = requireContext().getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(requireContext(), TaskAlarmReceiver::class.java).apply {
            putExtra("TASK_NAME", taskName)
            putExtra("TASK_ID", taskId + 50_000)
        }
        val pendingIntent = PendingIntent.getBroadcast(
            requireContext(),
            taskId + 50_000,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        alarmManager.cancel(pendingIntent)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
