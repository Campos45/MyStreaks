package pt.ipt.mystreaks.ui.tasks

import android.graphics.Color
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.RatingBar
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.zerobranch.layout.SwipeLayout
import pt.ipt.mystreaks.R
import pt.ipt.mystreaks.data.model.Tag
import pt.ipt.mystreaks.data.model.Task
import pt.ipt.mystreaks.databinding.ItemTaskBinding
import pt.ipt.mystreaks.utils.TagBadgeHelper
import pt.ipt.mystreaks.utils.setInfoTooltip
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class TaskAdapter(
    private val onTaskUpdate: (Task) -> Unit,
    private val onEditClicked: (Task) -> Unit,
    private val onArchiveClicked: (Task) -> Unit,
    private val onDeleteClicked: (Task) -> Unit,
    private val onCompleteRequested: ((Task, () -> Unit) -> Unit)? = null
) : ListAdapter<Task, TaskAdapter.TaskViewHolder>(TaskComparator()) {

    private val expandedTasks = mutableSetOf<Int>()
    private val expandedNotes = mutableSetOf<Int>()
    private var currentlyOpenLayout: SwipeLayout? = null

    private var tagColorMap: Map<String, Int> = emptyMap()
    private val dueDateFormatter = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
    private val dayOnlyFormatter = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault())
    private val timeOnlyFormatter = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val completedDateFormatter = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())

    fun setTags(tags: List<Tag>) {
        val newMap = TagBadgeHelper.buildColorMap(tags)
        if (newMap != tagColorMap) {
            tagColorMap = newMap
            if (itemCount > 0) {
                notifyItemRangeChanged(0, itemCount, PAYLOAD_TAGS)
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TaskViewHolder {
        val binding = ItemTaskBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return TaskViewHolder(binding)
    }

    override fun onBindViewHolder(holder: TaskViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    override fun onBindViewHolder(holder: TaskViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isNotEmpty() && payloads.all { it == PAYLOAD_TAGS }) {
            holder.bindTag(getItem(position))
        } else {
            super.onBindViewHolder(holder, position, payloads)
        }
    }

    inner class TaskViewHolder(private val binding: ItemTaskBinding) : RecyclerView.ViewHolder(binding.root) {
        private val ratingPriority: RatingBar = itemView.findViewById(R.id.itemRatingPriority)
        private val swipeLayout: SwipeLayout = itemView.findViewById(R.id.swipe_layout)
        private val btnArchive: ImageView = itemView.findViewById(R.id.btnArchive)
        private val btnDelete: ImageView = itemView.findViewById(R.id.btnDelete)
        private var currentTask: Task? = null

        init {
            binding.ivEdit.setInfoTooltip(R.string.tooltip_edit)
            binding.ivExpandNotes.setInfoTooltip(R.string.tooltip_expand_notes)
            binding.ivExpand.setInfoTooltip(R.string.tooltip_expand_subtasks)
            binding.cbTaskCompleted.setInfoTooltip(R.string.tooltip_complete_task)
            btnArchive.setInfoTooltip(R.string.tooltip_archive)
            btnDelete.setInfoTooltip(R.string.tooltip_delete)

            binding.ivExpandNotes.setOnClickListener {
                val task = currentTask ?: return@setOnClickListener
                val pos = layoutPosition
                if (pos != RecyclerView.NO_POSITION) {
                    if (expandedNotes.contains(task.id)) expandedNotes.remove(task.id) else expandedNotes.add(task.id)
                    notifyItemChanged(pos)
                }
            }

            binding.ivExpand.setOnClickListener {
                val task = currentTask ?: return@setOnClickListener
                val pos = layoutPosition
                if (pos != RecyclerView.NO_POSITION) {
                    if (expandedTasks.contains(task.id)) expandedTasks.remove(task.id) else expandedTasks.add(task.id)
                    notifyItemChanged(pos)
                }
            }

            binding.ivEdit.setOnClickListener {
                val task = currentTask ?: return@setOnClickListener
                currentlyOpenLayout?.close(true)
                onEditClicked(task)
            }

            btnArchive.setOnClickListener {
                val task = currentTask ?: return@setOnClickListener
                swipeLayout.close(true)
                onArchiveClicked(task)
            }

            btnDelete.setOnClickListener {
                val task = currentTask ?: return@setOnClickListener
                swipeLayout.close(true)
                onDeleteClicked(task)
            }

            swipeLayout.setOnActionsListener(object : SwipeLayout.SwipeActionsListener {
                override fun onOpen(direction: Int, isContinuous: Boolean) {
                    itemView.parent?.requestDisallowInterceptTouchEvent(true)
                    if (currentlyOpenLayout != swipeLayout) {
                        currentlyOpenLayout?.close(true)
                        currentlyOpenLayout = swipeLayout
                    }
                }

                override fun onClose() {
                    itemView.parent?.requestDisallowInterceptTouchEvent(false)
                    if (currentlyOpenLayout == swipeLayout) currentlyOpenLayout = null
                }
            })

            swipeLayout.setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_MOVE -> {
                        if (currentlyOpenLayout == swipeLayout) {
                            v.parent?.requestDisallowInterceptTouchEvent(true)
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                    }
                }
                false
            }
        }

        fun bindTag(task: Task) {
            currentTask = task
            TagBadgeHelper.bindTagBadge(binding.tvTag, task.tag, tagColorMap)
        }

        fun bind(task: Task) {
            currentTask = task
            val ctx = binding.root.context
            binding.tvTaskName.text = task.name

            TagBadgeHelper.bindTagBadge(binding.tvTag, task.tag, tagColorMap)

            ratingPriority.rating = task.priority.toFloat()

            // --- Mostrar Data Limite (Prazo) ---
            val due = task.dueDate
            if (due != null && !task.isCompleted) {
                binding.tvDueDate.visibility = View.VISIBLE
                val formatted = if (task.isAllDay) {
                    "${dayOnlyFormatter.format(Date(due))} (Dia todo)"
                } else {
                    val end = task.endDate
                    if (end != null) {
                        "${dueDateFormatter.format(Date(due))} – ${timeOnlyFormatter.format(Date(end))}"
                    } else {
                        dueDateFormatter.format(Date(due))
                    }
                }

                if (System.currentTimeMillis() > due) {
                    binding.tvDueDate.setTextColor(Color.parseColor("#EF4444"))
                    binding.tvDueDate.text = ctx.getString(R.string.task_overdue, formatted)
                } else {
                    binding.tvDueDate.setTextColor(DUE_COLOR_ORANGE)
                    binding.tvDueDate.text = ctx.getString(R.string.task_due, formatted)
                }
            } else {
                binding.tvDueDate.visibility = View.GONE
            }

            binding.cbTaskCompleted.setOnCheckedChangeListener(null)
            binding.cbTaskCompleted.isChecked = task.isCompleted

            val completedAt = task.completionDate
            if (task.isCompleted && completedAt != null) {
                binding.tvCompletionDate.visibility = View.VISIBLE
                binding.tvCompletionDate.text = ctx.getString(R.string.task_completed_at, completedDateFormatter.format(Date(completedAt)))
                binding.ivEdit.visibility = View.GONE
            } else {
                binding.tvCompletionDate.visibility = View.GONE
                binding.ivEdit.visibility = View.VISIBLE
            }

            // --- NOTA DE CONCLUSÃO ---
            if (task.isCompleted && !task.completionNote.isNullOrBlank()) {
                binding.tvCompletionNote.visibility = View.VISIBLE
                binding.tvCompletionNote.text = "${ctx.getString(R.string.completion_note_label)} ${task.completionNote}"
            } else {
                binding.tvCompletionNote.visibility = View.GONE
            }

            // --- NOTAS DETALHADAS EXPANSÍVEIS ---
            if (!task.notes.isNullOrBlank()) {
                binding.ivExpandNotes.visibility = View.VISIBLE
                val isNotesExpanded = expandedNotes.contains(task.id)
                binding.layoutNotes.visibility = if (isNotesExpanded) View.VISIBLE else View.GONE
                binding.ivExpandNotes.rotation = if (isNotesExpanded) 180f else 0f
                binding.tvNotesContent.text = task.notes
            } else {
                binding.ivExpandNotes.visibility = View.GONE
                binding.layoutNotes.visibility = View.GONE
            }

            // --- LÓGICA DAS SUB-TAREFAS OTIMIZADA ---
            if (task.subTasks.isNotEmpty()) {
                binding.ivExpand.visibility = View.VISIBLE
                val isExpanded = expandedTasks.contains(task.id)
                binding.layoutSubTasks.visibility = if (isExpanded) View.VISIBLE else View.GONE
                binding.ivExpand.rotation = if (isExpanded) 180f else 0f

                val currentChildCount = binding.layoutSubTasks.childCount
                val targetChildCount = task.subTasks.size

                if (currentChildCount > targetChildCount) {
                    binding.layoutSubTasks.removeViews(targetChildCount, currentChildCount - targetChildCount)
                }

                val inflater = LayoutInflater.from(ctx)
                task.subTasks.forEachIndexed { index, subTask ->
                    val cbSubTask = if (index < currentChildCount) {
                        binding.layoutSubTasks.getChildAt(index) as CheckBox
                    } else {
                        val newCb = inflater.inflate(R.layout.item_subtask, binding.layoutSubTasks, false) as CheckBox
                        binding.layoutSubTasks.addView(newCb)
                        newCb
                    }

                    cbSubTask.setOnCheckedChangeListener(null)
                    cbSubTask.text = subTask.name
                    cbSubTask.isChecked = subTask.isCompleted

                    cbSubTask.setOnCheckedChangeListener { _, isChecked ->
                        currentlyOpenLayout?.close(true)
                        val updatedSubTasks = task.subTasks.toMutableList()
                        updatedSubTasks[index] = subTask.copy(isCompleted = isChecked)

                        val allCompleted = updatedSubTasks.all { it.isCompleted }
                        if (allCompleted && !task.isCompleted && onCompleteRequested != null) {
                            val candidateTask = task.copy(subTasks = updatedSubTasks)
                            onCompleteRequested.invoke(candidateTask) {
                                val pos = layoutPosition
                                if (pos != RecyclerView.NO_POSITION) notifyItemChanged(pos)
                            }
                        } else {
                            val updatedTask = task.copy(
                                subTasks = updatedSubTasks,
                                isCompleted = allCompleted,
                                completionDate = if (allCompleted) System.currentTimeMillis() else null,
                                completionNote = if (allCompleted) task.completionNote else null
                            )
                            onTaskUpdate(updatedTask)
                        }
                    }
                }
            } else {
                binding.ivExpand.visibility = View.GONE
                binding.layoutSubTasks.visibility = View.GONE
                if (binding.layoutSubTasks.childCount > 0) {
                    binding.layoutSubTasks.removeAllViews()
                }
            }

            binding.cbTaskCompleted.setOnCheckedChangeListener { _, isChecked ->
                currentlyOpenLayout?.close(true)
                if (isChecked && onCompleteRequested != null) {
                    val updatedSubTasks = task.subTasks.map { it.copy(isCompleted = true) }
                    val candidateTask = task.copy(subTasks = updatedSubTasks)
                    onCompleteRequested.invoke(candidateTask) {
                        val pos = layoutPosition
                        if (pos != RecyclerView.NO_POSITION) notifyItemChanged(pos)
                    }
                } else {
                    val updatedSubTasks = task.subTasks.map { it.copy(isCompleted = isChecked) }
                    val updatedTask = task.copy(
                        isCompleted = isChecked,
                        subTasks = updatedSubTasks,
                        completionDate = if (isChecked) System.currentTimeMillis() else null,
                        completionNote = if (isChecked) task.completionNote else null
                    )
                    onTaskUpdate(updatedTask)
                }
            }
        }
    }

    class TaskComparator : DiffUtil.ItemCallback<Task>() {
        override fun areItemsTheSame(oldItem: Task, newItem: Task) = oldItem.id == newItem.id
        override fun areContentsTheSame(oldItem: Task, newItem: Task) = oldItem == newItem
    }

    companion object {
        private const val PAYLOAD_TAGS = "tags"
        private val DUE_COLOR_ORANGE = Color.parseColor("#E65100")
    }
}
