package pt.ipt.mystreaks.ui.tasks

import androidx.lifecycle.LiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.asLiveData
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import pt.ipt.mystreaks.data.model.Task
import pt.ipt.mystreaks.data.repository.TaskRepository

class TaskViewModel(private val repository: TaskRepository) : ViewModel() {
    val pendingTasks: LiveData<List<Task>> = repository.pendingTasks.asLiveData()
    val completedTasks: LiveData<List<Task>> = repository.completedTasks.asLiveData()

    fun insert(task: Task) = viewModelScope.launch { repository.insert(task) }
    
    suspend fun insertAndGetId(task: Task): Long {
        return repository.insert(task)
    }

    fun update(task: Task) = viewModelScope.launch { repository.update(task) }
    fun delete(task: Task) = viewModelScope.launch { repository.delete(task) }
    fun restore(task: Task) = viewModelScope.launch { repository.restore(task) }
}

class TaskViewModelFactory(private val repository: TaskRepository) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(TaskViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return TaskViewModel(repository) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}