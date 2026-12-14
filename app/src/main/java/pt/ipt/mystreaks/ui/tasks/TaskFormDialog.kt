package pt.ipt.mystreaks.ui.tasks

import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import pt.ipt.mystreaks.R
import pt.ipt.mystreaks.data.model.SubTask
import pt.ipt.mystreaks.data.model.Tag
import pt.ipt.mystreaks.data.model.Task
import pt.ipt.mystreaks.databinding.DialogAddTaskBinding
import pt.ipt.mystreaks.ui.settings.TagDropdownAdapter
import pt.ipt.mystreaks.utils.DateHelper
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

data class TaskFormResult(
    val name: String,
    val tag: String?,
    val priority: Int,
    val notes: String?,
    val dueDate: Long?,
    val endDate: Long?,
    val isAllDay: Boolean,
    val subTasks: List<SubTask>
)

object TaskFormDialog {
    private val DATE_FORMATTER = DateTimeFormatter.ofPattern("dd/MM/yyyy")
    private val TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm")

    fun show(
        context: Context,
        layoutInflater: LayoutInflater,
        taskTags: List<Tag>,
        taskToEdit: Task? = null,
        defaultDueDateMillis: Long? = null,
        forceTimed: Boolean = false,
        customCreateTitle: String? = null,
        onSave: (TaskFormResult) -> Unit
    ) {
        val dialogBinding = DialogAddTaskBinding.inflate(layoutInflater)
        val isEditing = taskToEdit != null
        val zone = ZoneId.systemDefault()

        val initialTargetMs = taskToEdit?.endDate ?: taskToEdit?.dueDate ?: defaultDueDateMillis
        var selectedDay: LocalDate? = initialTargetMs?.let {
            Instant.ofEpochMilli(it).atZone(zone).toLocalDate()
        }
        var hasTime: Boolean = when {
            forceTimed -> true
            taskToEdit != null -> taskToEdit.dueDate != null && !taskToEdit.isAllDay
            else -> false
        }
        var startTime: LocalTime = when {
            taskToEdit?.dueDate != null && !taskToEdit.isAllDay ->
                Instant.ofEpochMilli(taskToEdit.dueDate!!).atZone(zone).toLocalTime()
            else -> LocalTime.of(9, 0)
        }
        var endTime: LocalTime? = when {
            taskToEdit?.endDate != null && !taskToEdit.isAllDay ->
                Instant.ofEpochMilli(taskToEdit.endDate!!).atZone(zone).toLocalTime()
            else -> null
        }

        val customAdapter = TagDropdownAdapter(context, taskTags)
        dialogBinding.etTag.setAdapter(customAdapter)
        dialogBinding.etTag.setOnClickListener { dialogBinding.etTag.showDropDown() }
        dialogBinding.etTag.setOnItemClickListener { parent, _, position, _ ->
            val selectedTag = parent.getItemAtPosition(position) as Tag
            dialogBinding.etTag.setText(selectedTag.name, false)
        }

        if (isEditing) {
            dialogBinding.tvDialogTitle.text = context.getString(R.string.edit_task_title)
            dialogBinding.etTaskName.setText(taskToEdit?.name)
            dialogBinding.etTag.setText(taskToEdit?.tag ?: "", false)
            dialogBinding.etTaskNotes.setText(taskToEdit?.notes ?: "")
            dialogBinding.ratingPriority.rating = (taskToEdit?.priority ?: 3).toFloat()
        } else {
            dialogBinding.tvDialogTitle.text = if (!customCreateTitle.isNullOrBlank()) {
                customCreateTitle
            } else {
                context.getString(R.string.new_task_title)
            }
            dialogBinding.ratingPriority.rating = 3.0f
        }

        val defaultDateBtnText = dialogBinding.btnDatePicker.text.toString()

        fun updateDateAndTimeUI() {
            val day = selectedDay
            if (day != null) {
                dialogBinding.btnDatePicker.text = "Dia: ${day.format(DATE_FORMATTER)}"
                dialogBinding.layoutTaskTimeOptions.visibility = View.VISIBLE
                dialogBinding.cbTaskHasTime.isChecked = hasTime
                dialogBinding.layoutTaskTimeButtons.visibility = if (hasTime) View.VISIBLE else View.GONE
                dialogBinding.btnTaskStartTime.text = "Início: ${startTime.format(TIME_FORMATTER)}"
                dialogBinding.btnTaskEndTime.text = endTime?.let { "Fim: ${it.format(TIME_FORMATTER)}" } ?: "Fim: Opcional"
            } else {
                dialogBinding.btnDatePicker.text = defaultDateBtnText
                dialogBinding.layoutTaskTimeOptions.visibility = View.GONE
                dialogBinding.cbTaskHasTime.isChecked = false
                dialogBinding.layoutTaskTimeButtons.visibility = View.GONE
            }
        }
        updateDateAndTimeUI()

        dialogBinding.cbTaskHasTime.setOnCheckedChangeListener { _, checked ->
            hasTime = checked
            dialogBinding.layoutTaskTimeButtons.visibility = if (checked) View.VISIBLE else View.GONE
        }

        dialogBinding.btnTaskStartTime.setOnClickListener {
            TimePickerDialog(context, { _, hourOfDay, minute ->
                startTime = LocalTime.of(hourOfDay, minute)
                if (endTime != null && endTime!!.isBefore(startTime)) {
                    endTime = startTime.plusHours(1)
                }
                updateDateAndTimeUI()
            }, startTime.hour, startTime.minute, true).show()
        }

        dialogBinding.btnTaskEndTime.setOnClickListener {
            val baseEnd = endTime ?: startTime.plusHours(1)
            val picker = TimePickerDialog(context, { _, hourOfDay, minute ->
                val picked = LocalTime.of(hourOfDay, minute)
                if (picked.isBefore(startTime)) {
                    Toast.makeText(context, "A hora de fim não pode ser anterior ao início.", Toast.LENGTH_SHORT).show()
                } else {
                    endTime = picked
                    updateDateAndTimeUI()
                }
            }, baseEnd.hour, baseEnd.minute, true)
            if (endTime != null) {
                picker.setButton(
                    android.content.DialogInterface.BUTTON_NEUTRAL,
                    "Limpar fim"
                ) { _, _ ->
                    endTime = null
                    updateDateAndTimeUI()
                }
            }
            picker.show()
        }

        dialogBinding.btnDatePicker.setOnLongClickListener {
            if (selectedDay != null) {
                selectedDay = null
                hasTime = false
                endTime = null
                updateDateAndTimeUI()
                Toast.makeText(context, R.string.task_due_cleared, Toast.LENGTH_SHORT).show()
                true
            } else {
                false
            }
        }

        dialogBinding.btnDatePicker.setOnClickListener {
            val initialDate = selectedDay ?: LocalDate.now()
            val datePicker = DatePickerDialog(context, { _, year, month, dayOfMonth ->
                selectedDay = LocalDate.of(year, month + 1, dayOfMonth)
                updateDateAndTimeUI()
            }, initialDate.year, initialDate.monthValue - 1, initialDate.dayOfMonth)
            if (selectedDay != null) {
                datePicker.setButton(
                    android.content.DialogInterface.BUTTON_NEUTRAL,
                    context.getString(R.string.clear_due_date)
                ) { _, _ ->
                    selectedDay = null
                    hasTime = false
                    endTime = null
                    updateDateAndTimeUI()
                }
            }
            datePicker.show()
        }

        fun addSubtaskField(existingSubTask: SubTask? = null) {
            val fieldView = LayoutInflater.from(context)
                .inflate(R.layout.item_subtask_input, dialogBinding.layoutSubtaskFields, false)
            val editText = fieldView.findViewById<EditText>(R.id.etSubtaskName)
            val btnRemove = fieldView.findViewById<ImageView>(R.id.btnRemoveSubtask)
            val btnUp = fieldView.findViewById<ImageView>(R.id.btnUpSubtask)
            val btnDown = fieldView.findViewById<ImageView>(R.id.btnDownSubtask)

            fieldView.tag = existingSubTask
            editText.setText(existingSubTask?.name ?: "")

            btnRemove.setOnClickListener { dialogBinding.layoutSubtaskFields.removeView(fieldView) }
            btnUp.setOnClickListener {
                val parent = dialogBinding.layoutSubtaskFields
                val idx = parent.indexOfChild(fieldView)
                if (idx > 0) {
                    parent.removeView(fieldView)
                    parent.addView(fieldView, idx - 1)
                }
            }
            btnDown.setOnClickListener {
                val parent = dialogBinding.layoutSubtaskFields
                val idx = parent.indexOfChild(fieldView)
                if (idx < parent.childCount - 1) {
                    parent.removeView(fieldView)
                    parent.addView(fieldView, idx + 1)
                }
            }
            dialogBinding.layoutSubtaskFields.addView(fieldView)
        }

        if (isEditing) {
            taskToEdit?.subTasks?.forEach { addSubtaskField(it) }
        }
        dialogBinding.btnAddSubtask.setOnClickListener { addSubtaskField(null) }

        val dialog = MaterialAlertDialogBuilder(context)
            .setView(dialogBinding.root)
            .setPositiveButton(R.string.save, null)
            .setNegativeButton(R.string.cancel, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val taskName = dialogBinding.etTaskName.text.toString().trim()
                if (taskName.isBlank()) {
                    val errMsg = "O nome da tarefa não pode estar vazio"
                    dialogBinding.etTaskName.error = errMsg
                    Toast.makeText(context, errMsg, Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }

                val day = selectedDay
                if (day != null && hasTime && endTime != null && endTime!!.isBefore(startTime)) {
                    Toast.makeText(context, "A hora de fim não pode ser anterior à hora de início.", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }

                val finalIsAllDay = day != null && !hasTime
                val finalDueDate: Long? = when {
                    day == null -> null
                    hasTime -> day.atTime(startTime).atZone(zone).toInstant().toEpochMilli()
                    else -> DateHelper.endOfDayMillis(day)
                }
                val finalEndDate: Long? = when {
                    day == null || !hasTime -> null
                    else -> endTime?.let { day.atTime(it).atZone(zone).toInstant().toEpochMilli() }
                }

                val tagName = dialogBinding.etTag.text.toString().trim()
                val finalTag = tagName.ifEmpty { null }
                val priorityValue = dialogBinding.ratingPriority.rating.toInt().coerceIn(1, 5)
                val finalNotes = dialogBinding.etTaskNotes.text.toString().trim().ifEmpty { null }

                val newSubTasksList = mutableListOf<SubTask>()
                for (i in 0 until dialogBinding.layoutSubtaskFields.childCount) {
                    val row = dialogBinding.layoutSubtaskFields.getChildAt(i)
                    val text = row.findViewById<EditText>(R.id.etSubtaskName)?.text?.toString()?.trim() ?: ""
                    if (text.isNotBlank()) {
                        val existingSub = row.tag as? SubTask
                        newSubTasksList.add(
                            SubTask(
                                name = text,
                                isCompleted = existingSub?.isCompleted ?: false,
                                syncId = existingSub?.syncId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
                            )
                        )
                    }
                }

                onSave(
                    TaskFormResult(
                        name = taskName,
                        tag = finalTag,
                        priority = priorityValue,
                        notes = finalNotes,
                        dueDate = finalDueDate,
                        endDate = finalEndDate,
                        isAllDay = finalIsAllDay,
                        subTasks = newSubTasksList
                    )
                )
                dialog.dismiss()
            }
        }

        dialog.show()
    }
}
