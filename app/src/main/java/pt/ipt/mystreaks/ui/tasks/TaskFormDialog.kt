package pt.ipt.mystreaks.ui.tasks

import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.view.LayoutInflater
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
    val subTasks: List<SubTask>
)

object TaskFormDialog {
    private val DATE_TIME_FORMATTER = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")

    fun show(
        context: Context,
        layoutInflater: LayoutInflater,
        taskTags: List<Tag>,
        taskToEdit: Task? = null,
        defaultDueDateMillis: Long? = null,
        customCreateTitle: String? = null,
        onSave: (TaskFormResult) -> Unit
    ) {
        val dialogBinding = DialogAddTaskBinding.inflate(layoutInflater)
        val isEditing = taskToEdit != null
        var selectedDueDate: Long? = taskToEdit?.dueDate ?: defaultDueDateMillis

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
            if (!customCreateTitle.isNullOrBlank()) {
                dialogBinding.tvDialogTitle.text = customCreateTitle
            } else {
                dialogBinding.tvDialogTitle.text = context.getString(R.string.new_task_title)
            }
            dialogBinding.ratingPriority.rating = 3.0f
        }

        val defaultDateBtnText = dialogBinding.btnDatePicker.text.toString()
        fun updateDueDateButton() {
            val dueMillis = selectedDueDate
            if (dueMillis != null) {
                val zdt = Instant.ofEpochMilli(dueMillis).atZone(ZoneId.systemDefault()).toLocalDateTime()
                dialogBinding.btnDatePicker.text = context.getString(R.string.task_due, zdt.format(DATE_TIME_FORMATTER))
            } else {
                dialogBinding.btnDatePicker.text = defaultDateBtnText
            }
        }
        updateDueDateButton()

        dialogBinding.btnDatePicker.setOnLongClickListener {
            if (selectedDueDate != null) {
                selectedDueDate = null
                updateDueDateButton()
                Toast.makeText(context, R.string.task_due_cleared, Toast.LENGTH_SHORT).show()
                true
            } else {
                false
            }
        }

        dialogBinding.btnDatePicker.setOnClickListener {
            val currentZdt = selectedDueDate?.let {
                Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDateTime()
            }
            val initialDate = currentZdt?.toLocalDate() ?: LocalDate.now()
            val initialTime = currentZdt?.toLocalTime() ?: LocalTime.of(9, 0)

            val datePicker = DatePickerDialog(context, { _, year, month, dayOfMonth ->
                val pickedDate = LocalDate.of(year, month + 1, dayOfMonth)
                TimePickerDialog(context, { _, hourOfDay, minute ->
                    val zdt = pickedDate.atTime(hourOfDay, minute).atZone(ZoneId.systemDefault())
                    selectedDueDate = zdt.toInstant().toEpochMilli()
                    updateDueDateButton()
                }, initialTime.hour, initialTime.minute, true).show()
            }, initialDate.year, initialDate.monthValue - 1, initialDate.dayOfMonth)
            if (selectedDueDate != null) {
                datePicker.setButton(
                    android.content.DialogInterface.BUTTON_NEUTRAL,
                    context.getString(R.string.clear_due_date)
                ) { _, _ ->
                    selectedDueDate = null
                    updateDueDateButton()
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
                        dueDate = selectedDueDate,
                        subTasks = newSubTasksList
                    )
                )
                dialog.dismiss()
            }
        }

        dialog.show()
    }
}
