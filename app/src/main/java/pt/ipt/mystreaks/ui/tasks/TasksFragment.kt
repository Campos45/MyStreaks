package pt.ipt.mystreaks.ui.tasks

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import pt.ipt.mystreaks.ui.logs.LogViewModel
import pt.ipt.mystreaks.ui.logs.LogViewModelFactory
import pt.ipt.mystreaks.R
import pt.ipt.mystreaks.ui.settings.TagViewModel
import pt.ipt.mystreaks.data.AppDatabase
import pt.ipt.mystreaks.data.model.Tag
import pt.ipt.mystreaks.data.model.Task
import pt.ipt.mystreaks.data.repository.LogRepository
import pt.ipt.mystreaks.data.repository.TaskRepository
import pt.ipt.mystreaks.databinding.FragmentTasksBinding
import pt.ipt.mystreaks.utils.AlarmScheduler
import pt.ipt.mystreaks.utils.setInfoTooltip
import pt.ipt.mystreaks.widget.DiaryWidgetProvider

class TasksFragment : Fragment(R.layout.fragment_tasks) {

    private var _binding: FragmentTasksBinding? = null
    private val binding get() = _binding!!

    private val database by lazy { AppDatabase.getDatabase(requireContext().applicationContext) }
    private val repository by lazy { TaskRepository(database.taskDao()) }
    private val viewModel: TaskViewModel by activityViewModels { TaskViewModelFactory(repository) }
    private val logRepository by lazy { LogRepository(database.appLogDao()) }
    private val logViewModel: LogViewModel by activityViewModels { LogViewModelFactory(logRepository) }
    private val tagViewModel: TagViewModel by activityViewModels()

    private var isShowingCompleted = false
    private var isShowingArchive = false
    private var pendingList = emptyList<Task>()
    private var completedList = emptyList<Task>()
    private lateinit var adapter: TaskAdapter

    // Controlo de Filtros e Ordenação
    private var currentTagFilter: String = "ALL" // "ALL", "NONE" ou "NomeDaTag"
    private var currentPriorityFilter: Int? = null // 1 a 5, ou null para mostrar todas
    private var currentSortOrder: String? = null // "ASC", "DESC" ou null
    private var currentSearchQuery: String = ""

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        _binding = FragmentTasksBinding.bind(view)

        adapter = TaskAdapter(
            onTaskUpdate = { updatedTask ->
                handleTaskUpdated(updatedTask)
            },
            onEditClicked = { task -> showAddTaskDialog(task) },
            onArchiveClicked = { task ->
                if (!isShowingArchive) {
                    viewModel.update(task.copy(isArchived = true))
                    AlarmScheduler.cancelAllTaskAlarms(requireContext(), task.id, task.name)
                    DiaryWidgetProvider.triggerUpdate(requireContext())
                    logViewModel.registrarAcao("TAREFA", "Arquivou a tarefa '${task.name}'")
                    Snackbar.make(binding.root, "Tarefa arquivada 📁", Snackbar.LENGTH_LONG)
                        .setAction(getString(R.string.undo)) {
                            viewModel.update(task.copy(isArchived = false))
                            if (!task.isCompleted && task.dueDate != null) {
                                AlarmScheduler.scheduleTaskDueAlarm(requireContext(), task.id, task.name, task.dueDate)
                                AlarmScheduler.scheduleTaskWeekReminder(requireContext(), task.id, task.name, task.dueDate, task.reminderMinutesBefore)
                            }
                            DiaryWidgetProvider.triggerUpdate(requireContext())
                        }
                        .show()
                } else {
                    viewModel.update(task.copy(isArchived = false))
                    if (task.dueDate != null && !task.isCompleted) {
                        AlarmScheduler.scheduleTaskDueAlarm(requireContext(), task.id, task.name, task.dueDate)
                        AlarmScheduler.scheduleTaskWeekReminder(requireContext(), task.id, task.name, task.dueDate, task.reminderMinutesBefore)
                    }
                    DiaryWidgetProvider.triggerUpdate(requireContext())
                    logViewModel.registrarAcao("TAREFA", "Restaurou a tarefa '${task.name}'")
                    Snackbar.make(binding.root, "Tarefa restaurada 📝", Snackbar.LENGTH_LONG)
                        .setAction(getString(R.string.undo)) {
                            viewModel.update(task.copy(isArchived = true))
                            AlarmScheduler.cancelAllTaskAlarms(requireContext(), task.id, task.name)
                            DiaryWidgetProvider.triggerUpdate(requireContext())
                        }
                        .show()
                }
            },
            onDeleteClicked = { task ->
                viewModel.delete(task)
                AlarmScheduler.cancelAllTaskAlarms(requireContext(), task.id, task.name)
                DiaryWidgetProvider.triggerUpdate(requireContext())
                logViewModel.registrarAcao("TAREFA", "Eliminou '${task.name}'")
                Snackbar.make(binding.root, "Tarefa eliminada 🗑️", Snackbar.LENGTH_LONG)
                    .setAction(getString(R.string.undo)) {
                        viewModel.restore(task)
                        if (task.dueDate != null && !task.isCompleted && !task.isArchived) {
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
                    onComplete = { completedTask -> handleTaskUpdated(completedTask) },
                    onCancel = onCancel
                )
            }
        )

        binding.recyclerViewTasks.adapter = adapter
        binding.recyclerViewTasks.layoutManager = LinearLayoutManager(requireContext())

        tagViewModel.allTags.observe(viewLifecycleOwner) { allTags ->
            val taskTags = allTags.filter { it.type == "T" }
            adapter.setTags(taskTags)
        }

        binding.ivFilter.setOnClickListener {
            val filterTypes = arrayOf("🏷️ Filtrar por Categoria", "⭐ Ordenar ou Filtrar por Prioridade", "❌ Limpar Todos os Filtros")

            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Filtros")
                .setItems(filterTypes) { _, which ->
                    when (which) {
                        0 -> { // Por Categoria
                            val taskTags = tagViewModel.allTags.value?.filter { it.type == "T" } ?: emptyList()
                            val options = arrayOf("🌟 Todas as Categorias", "🚫 Sem Categoria") + taskTags.map { it.name }.toTypedArray()

                            MaterialAlertDialogBuilder(requireContext())
                                .setTitle("Escolher Categoria")
                                .setItems(options) { _, tagIndex ->
                                    currentTagFilter = when (tagIndex) {
                                        0 -> "ALL"
                                        1 -> "NONE"
                                        else -> options[tagIndex]
                                    }
                                    refreshUI()
                                }.show()
                        }
                        1 -> { // Ordenação e Filtro por Prioridade
                            val prioOptions = arrayOf(
                                "⬆️ Ordenar: Menor Prioridade Primeiro",
                                "⬇️ Ordenar: Maior Prioridade Primeiro",
                                "--- Mostrar Apenas: ---",
                                "⭐ 1 (Muito Baixa)",
                                "⭐⭐ 2 (Baixa)",
                                "⭐⭐⭐ 3 (Média)",
                                "⭐⭐⭐⭐ 4 (Alta)",
                                "⭐⭐⭐⭐⭐ 5 (Urgente)"
                            )
                            MaterialAlertDialogBuilder(requireContext())
                                .setTitle("Prioridade")
                                .setItems(prioOptions) { _, prioIndex ->
                                    when (prioIndex) {
                                        0 -> { currentSortOrder = "ASC"; currentPriorityFilter = null }
                                        1 -> { currentSortOrder = "DESC"; currentPriorityFilter = null }
                                        2 -> { /* Separador, ignorar */ }
                                        else -> {
                                            // Como temos 3 opções antes (0, 1 e 2), subtraímos 2 para bater certo com a prioridade (1 a 5)
                                            currentPriorityFilter = prioIndex - 2
                                            currentSortOrder = null // Limpa a ordenação se o utilizador quiser ver só uma específica
                                        }
                                    }
                                    refreshUI()
                                }.show()
                        }
                        2 -> { // Limpar Filtros
                            currentTagFilter = "ALL"
                            currentPriorityFilter = null
                            currentSortOrder = null
                            refreshUI()
                            Toast.makeText(requireContext(), "Filtros limpos!", Toast.LENGTH_SHORT).show()
                        }
                    }
                }.show()
        }

        binding.ivSearch.setOnClickListener {
            binding.etSearch.visibility = if (binding.etSearch.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }

        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                currentSearchQuery = s.toString()
                refreshUI()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        viewModel.pendingTasks.observe(viewLifecycleOwner) { tasks ->
            pendingList = tasks ?: emptyList()
            if (!isShowingCompleted || isShowingArchive) refreshUI()
        }

        viewModel.completedTasks.observe(viewLifecycleOwner) { tasks ->
            completedList = tasks ?: emptyList()
            if (isShowingCompleted || isShowingArchive) refreshUI()
        }

        binding.lottieConfetti.addAnimatorListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                _binding?.lottieConfetti?.visibility = View.GONE
            }

            override fun onAnimationCancel(animation: Animator) {
                _binding?.lottieConfetti?.visibility = View.GONE
            }
        })

        binding.toggleGroupTasks.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                when (checkedId) {
                    R.id.btnPendingTasks -> { isShowingCompleted = false; isShowingArchive = false }
                    R.id.btnCompletedTasks -> { isShowingCompleted = true; isShowingArchive = false }
                    R.id.btnArchivedTasks -> { isShowingCompleted = false; isShowingArchive = true }
                }
                refreshUI()
            }
        }

        binding.fabAddTask.setOnClickListener { showAddTaskDialog() }

        // Tooltips informativos nos botões
        binding.ivFilter.setInfoTooltip(R.string.tooltip_filter)
        binding.ivSearch.setInfoTooltip(R.string.tooltip_search)
        binding.fabAddTask.setInfoTooltip(R.string.tooltip_add_task)
        binding.btnPendingTasks.setInfoTooltip(R.string.tooltip_tab_pending)
        binding.btnCompletedTasks.setInfoTooltip(R.string.tooltip_tab_completed)
        binding.btnArchivedTasks.setInfoTooltip(R.string.tooltip_tab_archived)
    }

    private fun handleTaskUpdated(updatedTask: Task) {
        viewModel.update(updatedTask)
        DiaryWidgetProvider.triggerUpdate(requireContext())
        if (updatedTask.isCompleted) {
            AlarmScheduler.cancelAllTaskAlarms(requireContext(), updatedTask.id, updatedTask.name)
            if (!updatedTask.isArchived) {
                playConfettiAnimation()
            }
        } else if (!updatedTask.isArchived) {
            AlarmScheduler.cancelAllTaskAlarms(requireContext(), updatedTask.id, updatedTask.name)
            if (updatedTask.dueDate != null) {
                AlarmScheduler.scheduleTaskDueAlarm(requireContext(), updatedTask.id, updatedTask.name, updatedTask.dueDate)
                AlarmScheduler.scheduleTaskWeekReminder(requireContext(), updatedTask.id, updatedTask.name, updatedTask.dueDate, updatedTask.reminderMinutesBefore)
            }
        }
        val estado = if (updatedTask.isCompleted) "concluída" else "atualizada/pendente"
        logViewModel.registrarAcao("TAREFA", "A tarefa '${updatedTask.name}' ficou $estado")
    }

    private fun refreshUI() {
        val baseList = if (isShowingArchive) {
            (pendingList + completedList).filter { it.isArchived }
        } else if (isShowingCompleted) {
            completedList.filter { !it.isArchived }
        } else {
            pendingList.filter { !it.isArchived }
        }

        // 1. LÓGICA DE FILTRAGEM TRIPLA
        val filteredList = baseList.filter { task ->
            val matchesTag = when (currentTagFilter) {
                "ALL" -> true
                "NONE" -> task.tag.isNullOrBlank()
                else -> task.tag == currentTagFilter
            }
            val matchesPriority = currentPriorityFilter == null || task.priority == currentPriorityFilter
            val matchesSearch = currentSearchQuery.isEmpty() || task.name.contains(currentSearchQuery, ignoreCase = true)

            matchesTag && matchesPriority && matchesSearch
        }

        // 2. ORDENAÇÃO
        val finalList = when (currentSortOrder) {
            "ASC" -> filteredList.sortedBy { it.priority }
            "DESC" -> filteredList.sortedByDescending { it.priority }
            else -> filteredList
        }

        adapter.submitList(finalList)

        if (finalList.isEmpty()) {
            binding.recyclerViewTasks.visibility = View.GONE
            binding.layoutEmptyState.visibility = View.VISIBLE
            if (isShowingArchive) {
                binding.tvEmptyEmoji.text = "🗃️"
                binding.tvEmptyTitle.text = "Arquivo Vazio"
                binding.tvEmptyDesc.text = "As tarefas que apagares vêm parar aqui."
            } else if (isShowingCompleted) {
                binding.tvEmptyEmoji.text = "🏆"
                binding.tvEmptyTitle.text = "Sem tarefas concluídas"
                binding.tvEmptyDesc.text = "As tuas vitórias vão aparecer aqui."
            } else {
                binding.tvEmptyEmoji.text = "📋"
                binding.tvEmptyTitle.text = "Nenhum Resultado"
                binding.tvEmptyDesc.text = "Não encontrámos tarefas com estes filtros."
            }
        } else {
            binding.recyclerViewTasks.visibility = View.VISIBLE
            binding.layoutEmptyState.visibility = View.GONE
        }
    }

    fun showAddTaskDialog(taskToEdit: Task? = null) {
        val taskTags = tagViewModel.allTags.value?.filter { it.type == "T" } ?: emptyList()
        val isEditing = taskToEdit != null
        val appContext = requireContext().applicationContext

        TaskFormDialog.show(
            context = requireContext(),
            layoutInflater = layoutInflater,
            taskTags = taskTags,
            taskToEdit = taskToEdit
        ) { result ->
            if (result.tag != null) {
                val exists = taskTags.any { it.name.trim().equals(result.tag, true) }
                if (!exists) {
                    tagViewModel.insert(Tag(name = result.tag, color = "#757575", type = "T"))
                }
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
                    reminderMinutesBefore = if (result.isAllDay) null else (taskToEdit.reminderMinutesBefore ?: 15),
                    priority = result.priority
                )
                viewModel.update(updated)
                logViewModel.registrarAcao("TAREFA_EDIT", "Editou a tarefa '${result.name}'")
                AlarmScheduler.cancelAllTaskAlarms(appContext, taskToEdit.id, taskToEdit.name)
                if (!updated.isCompleted && !updated.isArchived && !updated.isAllDay && result.dueDate != null) {
                    AlarmScheduler.scheduleTaskDueAlarm(appContext, taskToEdit.id, result.name, result.dueDate)
                    AlarmScheduler.scheduleTaskWeekReminder(appContext, taskToEdit.id, result.name, result.dueDate, updated.reminderMinutesBefore)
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
                    reminderMinutesBefore = if (result.isAllDay || result.dueDate == null) null else 15,
                    priority = result.priority
                )
                viewLifecycleOwner.lifecycleScope.launch {
                    val newId = withContext(Dispatchers.IO) {
                        viewModel.insertAndGetId(newTask)
                    }
                    logViewModel.registrarAcao("TAREFA_NOVA", "Criou a tarefa '${result.name}'")
                    if (!newTask.isAllDay && result.dueDate != null) {
                        AlarmScheduler.scheduleTaskAlarms(appContext, newTask.copy(id = newId.toInt()))
                    }
                    DiaryWidgetProvider.triggerUpdate(appContext)
                }
            }
        }
    }

    private fun playConfettiAnimation() {
        val lottie = _binding?.lottieConfetti ?: return
        lottie.visibility = View.VISIBLE
        lottie.playAnimation()
    }

    override fun onDestroyView() {
        _binding?.lottieConfetti?.cancelAnimation()
        _binding?.lottieConfetti?.removeAllAnimatorListeners()
        super.onDestroyView()
        _binding = null
    }
}