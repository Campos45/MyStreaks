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
import pt.ipt.mystreaks.data.model.Streak
import pt.ipt.mystreaks.data.model.Task
import pt.ipt.mystreaks.data.repository.LogRepository
import pt.ipt.mystreaks.data.repository.StreakRepository
import pt.ipt.mystreaks.data.repository.TaskRepository
import pt.ipt.mystreaks.databinding.DialogWeekActivityBinding
import pt.ipt.mystreaks.databinding.FragmentWeekBinding
import pt.ipt.mystreaks.ui.logs.LogViewModel
import pt.ipt.mystreaks.ui.logs.LogViewModelFactory
import pt.ipt.mystreaks.ui.streak.StreakViewModel
import pt.ipt.mystreaks.ui.streak.StreakViewModelFactory
import pt.ipt.mystreaks.ui.tasks.TaskDialogs
import pt.ipt.mystreaks.ui.tasks.TaskViewModel
import pt.ipt.mystreaks.ui.tasks.TaskViewModelFactory
import pt.ipt.mystreaks.utils.AlarmScheduler
import pt.ipt.mystreaks.utils.DateHelper
import pt.ipt.mystreaks.utils.StreakScheduleHelper
import pt.ipt.mystreaks.utils.WeekRecurrenceHelper
import pt.ipt.mystreaks.utils.setInfoTooltip
import pt.ipt.mystreaks.widget.DiaryWidgetProvider
import pt.ipt.mystreaks.widget.StreakWidgetProvider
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
    private val streakRepository by lazy { StreakRepository(database.streakDao()) }
    private val streakViewModel: StreakViewModel by activityViewModels { StreakViewModelFactory(streakRepository) }
    private val logRepository by lazy { LogRepository(database.appLogDao()) }
    private val logViewModel: LogViewModel by activityViewModels { LogViewModelFactory(logRepository) }

    private var currentWeekStart: LocalDate = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    private var allScheduledTasks: List<Task> = emptyList()
    private var allActiveStreaks: List<Streak> = emptyList()
    private var lastRenderedWeekStart: LocalDate? = null
    private var lastRenderedToday: LocalDate? = null
    private var lastRenderedWeekTasks: List<Task>? = null
    private var lastRenderedStreaks: List<Streak>? = null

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
        streakViewModel.activeStreaks.observe(viewLifecycleOwner) { streaks ->
            allActiveStreaks = streaks ?: emptyList()
            renderWeek()
        }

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
            .filter {
                val effectiveMillis = it.endDate ?: it.dueDate
                effectiveMillis != null && effectiveMillis in weekStartMillis..weekEndMillis
            }
            .sortedWith(
                compareByDescending<Task> { it.isAllDay }
                    .thenBy { it.dueDate }
                    .thenBy { it.id }
            )

        val today = LocalDate.now()
        if (lastRenderedWeekStart == currentWeekStart &&
            lastRenderedToday == today &&
            lastRenderedWeekTasks == visibleWeekTasks &&
            lastRenderedStreaks == allActiveStreaks
        ) {
            return
        }
        lastRenderedWeekStart = currentWeekStart
        lastRenderedToday = today
        lastRenderedWeekTasks = visibleWeekTasks
        lastRenderedStreaks = allActiveStreaks

        val locale = Locale.getDefault()
        val rangeFmt = DateTimeFormatter.ofPattern("dd MMM", locale)
        binding.tvWeekRange.text = "${currentWeekStart.format(rangeFmt)} - ${weekEnd.format(rangeFmt)}"

        val ctx = requireContext()
        val dp = resources.displayMetrics.density
        val primaryColor = ContextCompat.getColor(ctx, R.color.primary)
        val secondaryColor = ContextCompat.getColor(ctx, R.color.text_secondary)
        val primaryTextColor = ContextCompat.getColor(ctx, R.color.text_primary)
        val surfaceColor = ContextCompat.getColor(ctx, R.color.surface)
        val bgColorNeutral = ContextCompat.getColor(ctx, R.color.background)
        val zone = ZoneId.systemDefault()

        val tasksByDay = visibleWeekTasks.groupBy {
            Instant.ofEpochMilli(it.endDate ?: it.dueDate!!).atZone(zone).toLocalDate()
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
            val pendingUntimedTasks = dayTasks.filter { it.isAllDay && !it.isCompleted }
            val completedUntimedTasks = dayTasks.filter { it.isAllDay && it.isCompleted }
            val timedTasks = dayTasks.filter { !it.isAllDay }
            val pendingStreaks = allActiveStreaks.filter {
                StreakScheduleHelper.isStreakPendingOnDay(it, dayDate, today)
            }
            val pendingTotal = pendingUntimedTasks.size + pendingStreaks.size

            if (pendingTotal > 0) {
                holder.tasksContainer.addView(
                    createAllDayHeader(dayDate, pendingTotal, dp, primaryColor, primaryTextColor, bgColorNeutral) {
                        showPendingDayPopup(dayDate, today)
                    }
                )
            }

            for (task in completedUntimedTasks) {
                holder.tasksContainer.addView(
                    createActivityCard(dayDate, task, dp, primaryColor, secondaryColor, bgColorNeutral)
                )
            }

            for (task in timedTasks) {
                holder.tasksContainer.addView(
                    createActivityCard(dayDate, task, dp, primaryColor, secondaryColor, bgColorNeutral)
                )
            }
        }
    }

    private fun createAllDayHeader(
        dayDate: LocalDate,
        count: Int,
        dp: Float,
        primaryColor: Int,
        primaryTextColor: Int,
        bgColorNeutral: Int,
        onClick: () -> Unit
    ): View {
        val ctx = requireContext()
        return TextView(ctx).apply {
            text = "Por fazer ($count) ▾"
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            setTextColor(primaryTextColor)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding((6 * dp).toInt(), (5 * dp).toInt(), (6 * dp).toInt(), (5 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (4 * dp).toInt() }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 6 * dp
                setColor(bgColorNeutral)
                setStroke((1 * dp).toInt(), Color.argb(140, Color.red(primaryColor), Color.green(primaryColor), Color.blue(primaryColor)))
            }
            setOnClickListener { onClick() }
        }
    }

    private fun showPendingDayPopup(dayDate: LocalDate, today: LocalDate) {
        val ctx = requireContext()
        val dp = resources.displayMetrics.density
        val zone = ZoneId.systemDefault()
        val dayStart = DateHelper.startOfDayMillis(dayDate)
        val dayEnd = DateHelper.endOfDayMillis(dayDate)

        val pendingUntimed = allScheduledTasks.filter { task ->
            val eff = task.endDate ?: task.dueDate
            task.isAllDay && !task.isCompleted && eff != null && eff in dayStart..dayEnd
        }
        val pendingStreaks = allActiveStreaks.filter {
            StreakScheduleHelper.isStreakPendingOnDay(it, dayDate, today)
        }

        val primaryColor = ContextCompat.getColor(ctx, R.color.primary)
        val surfaceColor = ContextCompat.getColor(ctx, R.color.surface)
        val bgColor = ContextCompat.getColor(ctx, R.color.background)
        val textPrimary = ContextCompat.getColor(ctx, R.color.text_primary)
        val textSecondary = ContextCompat.getColor(ctx, R.color.text_secondary)

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(surfaceColor)
            setPadding((18 * dp).toInt(), (14 * dp).toInt(), (18 * dp).toInt(), (14 * dp).toInt())
        }

        val scroll = android.widget.ScrollView(ctx).apply {
            addView(root)
        }

        lateinit var dialog: androidx.appcompat.app.AlertDialog

        if (pendingStreaks.isNotEmpty()) {
            val header = TextView(ctx).apply {
                text = "🔥 Streaks por fazer (${pendingStreaks.size})"
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(primaryColor)
                setPadding(0, 0, 0, (8 * dp).toInt())
            }
            root.addView(header)

            for (streak in pendingStreaks) {
                val card = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding((12 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt(), (10 * dp).toInt())
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = (8 * dp).toInt() }
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = 10 * dp
                        setColor(bgColor)
                        setStroke((1 * dp).toInt(), Color.argb(90, Color.red(primaryColor), Color.green(primaryColor), Color.blue(primaryColor)))
                    }
                }

                val textCol = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                val tvName = TextView(ctx).apply {
                    text = streak.name
                    textSize = 14f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(textPrimary)
                }
                val period = when (streak.type) {
                    "S" -> "Semanal"
                    "M" -> "Mensal"
                    else -> "Diária"
                }
                val tvMeta = TextView(ctx).apply {
                    text = "$period • 🔥 ${streak.count}"
                    textSize = 12f
                    setTextColor(textSecondary)
                }
                textCol.addView(tvName)
                textCol.addView(tvMeta)
                card.addView(textCol)

                if (dayDate == today) {
                    val btnDone = com.google.android.material.button.MaterialButton(ctx).apply {
                        text = "Concluir"
                        textSize = 12f
                        setTextColor(Color.WHITE)
                        setBackgroundColor(Color.parseColor("#16A34A"))
                        setOnClickListener {
                            val todayMidnight = today.atStartOfDay(zone).toInstant().toEpochMilli()
                            val updatedDates = streak.completedDates.toMutableList()
                            if (!updatedDates.contains(todayMidnight)) {
                                updatedDates.add(todayMidnight)
                            }
                            val updated = streak.copy(completedDates = updatedDates).withSyncedDynamicState()
                            streakViewModel.update(updated)
                            logViewModel.registrarAcao("STREAK_CONCLUIDA", "Atividade '${streak.name}' concluída (${updated.count}).")
                            StreakWidgetProvider.triggerUpdate(ctx)
                            Toast.makeText(ctx, "🔥 '${streak.name}' concluída!", Toast.LENGTH_SHORT).show()
                            dialog.dismiss()
                        }
                    }
                    card.addView(btnDone)
                }
                root.addView(card)
            }
        }

        if (pendingUntimed.isNotEmpty()) {
            val header = TextView(ctx).apply {
                text = "🕒 Tarefas sem hora marcada (${pendingUntimed.size})"
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(primaryColor)
                setPadding(0, if (pendingStreaks.isNotEmpty()) (8 * dp).toInt() else 0, 0, (8 * dp).toInt())
            }
            root.addView(header)

            for (task in pendingUntimed) {
                val card = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding((12 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt(), (10 * dp).toInt())
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = (8 * dp).toInt() }
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = 10 * dp
                        setColor(bgColor)
                        setStroke((1 * dp).toInt(), Color.argb(90, Color.red(textSecondary), Color.green(textSecondary), Color.blue(textSecondary)))
                    }
                }

                val tvName = TextView(ctx).apply {
                    text = task.name
                    textSize = 14f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(textPrimary)
                }
                card.addView(tvName)

                if (!task.notes.isNullOrBlank()) {
                    val tvNotes = TextView(ctx).apply {
                        text = task.notes
                        textSize = 12f
                        setTextColor(textSecondary)
                        setPadding(0, (2 * dp).toInt(), 0, 0)
                    }
                    card.addView(tvNotes)
                }

                val actions = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.END
                    setPadding(0, (6 * dp).toInt(), 0, 0)
                }
                val btnTime = com.google.android.material.button.MaterialButton(
                    ctx,
                    null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle
                ).apply {
                    text = "🕒 Associar hora"
                    textSize = 11.5f
                    setTextColor(primaryColor)
                    setOnClickListener {
                        dialog.dismiss()
                        showAddOrEditWeekActivityDialog(dayDate, task, forceTimed = true)
                    }
                }
                val btnDetails = com.google.android.material.button.MaterialButton(
                    ctx,
                    null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle
                ).apply {
                    text = "Abrir"
                    textSize = 11.5f
                    setTextColor(textPrimary)
                    setOnClickListener {
                        dialog.dismiss()
                        showActivityDetailsDialog(dayDate, task)
                    }
                }
                actions.addView(btnTime)
                actions.addView(btnDetails)
                card.addView(actions)
                root.addView(card)
            }
        }

        if (pendingStreaks.isEmpty() && pendingUntimed.isEmpty()) {
            val empty = TextView(ctx).apply {
                text = "Tudo concluído neste dia!"
                textSize = 14f
                setTextColor(textSecondary)
                gravity = Gravity.CENTER
                setPadding(0, (16 * dp).toInt(), 0, (16 * dp).toInt())
            }
            root.addView(empty)
        }

        val dayTitle = dayDate.format(DateTimeFormatter.ofPattern("EEEE, dd/MM/yyyy", Locale.getDefault()))
            .replaceFirstChar { it.titlecase(Locale.getDefault()) }

        dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle("Por fazer — $dayTitle")
            .setView(scroll)
            .setNegativeButton(R.string.cancel, null)
            .create()
        dialog.show()
    }

    private fun createActivityCard(
        dayDate: LocalDate,
        task: Task,
        dp: Float,
        primaryColor: Int,
        secondaryColor: Int,
        bgColorNeutral: Int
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

            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 8 * dp
                if (task.isCompleted) {
                    setColor(bgColorNeutral)
                    setStroke((1 * dp).toInt(), Color.argb(90, Color.red(secondaryColor), Color.green(secondaryColor), Color.blue(secondaryColor)))
                } else {
                    setColor(primaryColor)
                }
            }
            setOnClickListener { showActivityDetailsDialog(dayDate, task) }
        }

        val zone = ZoneId.systemDefault()
        val startZdt = Instant.ofEpochMilli(task.dueDate!!).atZone(zone).toLocalTime()
        val timeText = if (task.isAllDay) {
            "Dia todo"
        } else if (task.endDate != null) {
            val endZdt = Instant.ofEpochMilli(task.endDate!!).atZone(zone).toLocalTime()
            "${startZdt.format(TIME_FMT)}-${endZdt.format(TIME_FMT)}"
        } else {
            startZdt.format(TIME_FMT)
        }

        val activeTextColor = if (androidx.core.graphics.ColorUtils.calculateLuminance(primaryColor) > 0.45) {
            Color.parseColor("#111827")
        } else {
            Color.WHITE
        }
        val textColor = if (task.isCompleted) secondaryColor else activeTextColor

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
        val timeRange = if (task.isAllDay) {
            "Dia todo (sem hora definida)"
        } else {
            val startTime = Instant.ofEpochMilli(task.dueDate!!).atZone(zone).toLocalTime().format(TIME_FMT)
            val endTime = task.endDate?.let {
                Instant.ofEpochMilli(it).atZone(zone).toLocalTime().format(TIME_FMT)
            }
            if (endTime != null) "$startTime - $endTime" else startTime
        }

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
                    val reopened = task.copy(
                        isCompleted = false,
                        completionDate = null,
                        completionNote = null
                    )
                    taskViewModel.update(reopened)
                    AlarmScheduler.scheduleTaskAlarms(requireContext(), reopened)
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

    private fun showAddOrEditWeekActivityDialog(dayDate: LocalDate, taskToEdit: Task?, forceTimed: Boolean = false) {
        val dialogBinding = DialogWeekActivityBinding.inflate(layoutInflater)
        val isEditing = taskToEdit != null

        var hasTime = when {
            forceTimed -> true
            isEditing -> !(taskToEdit?.isAllDay ?: false)
            else -> true
        }

        var startTime = if (taskToEdit?.dueDate != null && !(taskToEdit.isAllDay)) {
            Instant.ofEpochMilli(taskToEdit.dueDate!!).atZone(ZoneId.systemDefault()).toLocalTime()
        } else {
            LocalTime.of(9, 0)
        }

        var endTime = if (taskToEdit?.endDate != null && !(taskToEdit.isAllDay)) {
            Instant.ofEpochMilli(taskToEdit.endDate!!).atZone(ZoneId.systemDefault()).toLocalTime()
        } else {
            startTime.plusHours(1)
        }

        var reminderMinutes: Int? = if (isEditing && !(taskToEdit?.isAllDay ?: false)) {
            taskToEdit?.reminderMinutesBefore
        } else {
            15
        }

        val dateFmt = DateTimeFormatter.ofPattern("EEEE, dd/MM/yyyy", Locale.getDefault())
        val timeFmt = DateTimeFormatter.ofPattern("HH:mm")

        dialogBinding.tvDialogWeekTitle.text = if (isEditing) getString(R.string.edit_task_title) else getString(R.string.new_task_title)
        dialogBinding.tvDialogWeekDate.text = dayDate.format(dateFmt).replaceFirstChar { it.titlecase(Locale.getDefault()) }
        dialogBinding.switchWeekHasTime.isChecked = hasTime
        dialogBinding.layoutWeekTimeSection.visibility = if (hasTime) View.VISIBLE else View.GONE
        dialogBinding.switchWeekHasTime.setOnCheckedChangeListener { _, checked ->
            hasTime = checked
            dialogBinding.layoutWeekTimeSection.visibility = if (checked) View.VISIBLE else View.GONE
        }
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
                val isAllDay = !hasTime
                if (isEditing) {
                    val startMillis = if (isAllDay) {
                        DateHelper.endOfDayMillis(dayDate)
                    } else {
                        dayDate.atTime(startTime).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    }
                    val endMillis = if (isAllDay) {
                        null
                    } else {
                        dayDate.atTime(endTime).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    }
                    val updatedTask = taskToEdit!!.copy(
                        name = name,
                        notes = desc,
                        dueDate = startMillis,
                        endDate = endMillis,
                        isAllDay = isAllDay,
                        reminderMinutesBefore = if (isAllDay) null else reminderMinutes
                    )
                    taskViewModel.update(updatedTask)
                    AlarmScheduler.cancelAllTaskAlarms(appContext, taskToEdit.id, taskToEdit.name)
                    if (!updatedTask.isCompleted && !updatedTask.isArchived) {
                        AlarmScheduler.scheduleTaskAlarms(appContext, updatedTask)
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
                        val startMillis = if (isAllDay) {
                            DateHelper.endOfDayMillis(date)
                        } else {
                            date.atTime(startTime).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                        }
                        val endMillis = if (isAllDay) {
                            null
                        } else {
                            date.atTime(endTime).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                        }
                        Task(
                            name = name,
                            notes = desc,
                            dueDate = startMillis,
                            endDate = endMillis,
                            isAllDay = isAllDay,
                            reminderMinutesBefore = if (isAllDay) null else reminderMinutes,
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
    }
}
