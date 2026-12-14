package pt.ipt.mystreaks.ui.diary

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.asLiveData
import androidx.lifecycle.switchMap
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import pt.ipt.mystreaks.data.model.DiaryEntry
import pt.ipt.mystreaks.data.model.Streak
import pt.ipt.mystreaks.data.model.Task
import pt.ipt.mystreaks.data.repository.DiaryRepository
import pt.ipt.mystreaks.data.repository.StreakRepository
import pt.ipt.mystreaks.data.repository.TaskRepository
import pt.ipt.mystreaks.utils.DateHelper
import pt.ipt.mystreaks.utils.StreakScheduleHelper
import java.time.LocalDate

class DiaryViewModel(
    private val diaryRepository: DiaryRepository,
    private val taskRepository: TaskRepository,
    private val streakRepository: StreakRepository
) : ViewModel() {

    private val _selectedDate = MutableLiveData<LocalDate>(LocalDate.now())
    val selectedDate: LiveData<LocalDate> = _selectedDate

    val currentDayEntry: LiveData<DiaryEntry?> = _selectedDate.switchMap { date ->
        diaryRepository.getEntryByDateIsoFlow(date.toString()).asLiveData()
    }

    val currentDayTasks: LiveData<List<Task>> = _selectedDate.switchMap { date ->
        val startMillis = DateHelper.startOfDayMillis(date)
        val endMillis = DateHelper.endOfDayMillis(date)
        taskRepository.getTasksByDateRange(startMillis, endMillis).asLiveData()
    }

    val datesWithNotes: LiveData<Set<LocalDate>> = diaryRepository.entryDateIsosWithContent
        .map { dates ->
            dates.mapNotNull { runCatching { LocalDate.parse(it) }.getOrNull() }.toSet()
        }
        .flowOn(Dispatchers.Default)
        .asLiveData()

    val datesWithTasks: LiveData<Set<LocalDate>> = taskRepository.taskDueDates
        .map { dueDates ->
            dueDates.map { DateHelper.toLocalDate(it) }.toSet()
        }
        .flowOn(Dispatchers.Default)
        .asLiveData()

    val datesWithCompletedStreaks: LiveData<Set<LocalDate>> = streakRepository.activeStreaks
        .map { streaks ->
            streaks.flatMap { streak ->
                streak.completedDates.map { DateHelper.toLocalDate(it) }
            }.toSet()
        }
        .flowOn(Dispatchers.Default)
        .asLiveData()

    val currentDayCompletedStreaks: LiveData<List<Streak>> = _selectedDate.switchMap { date ->
        streakRepository.activeStreaks
            .map { streaks ->
                streaks.filter { StreakScheduleHelper.isStreakCompletedOnDate(it, date) }
            }
            .flowOn(Dispatchers.Default)
            .asLiveData()
    }

    fun selectDate(date: LocalDate) {
        if (_selectedDate.value != date) {
            _selectedDate.value = date
        }
    }

    fun saveNote(date: LocalDate, content: String, mood: String? = null) = viewModelScope.launch {
        val dateIso = date.toString()
        val dayMillis = DateHelper.startOfDayMillis(date)
        val trimmed = content.trim()
        if (trimmed.isEmpty() && mood.isNullOrBlank()) {
            val existing = diaryRepository.getEntryByDateIso(dateIso)
            if (existing != null) {
                diaryRepository.delete(existing)
            }
        } else {
            diaryRepository.upsert(
                DiaryEntry(
                    dateMillis = dayMillis,
                    content = trimmed,
                    updatedAt = System.currentTimeMillis(),
                    mood = mood,
                    dateIso = dateIso
                )
            )
        }
    }

    suspend fun insertTaskAndGetId(task: Task): Long = taskRepository.insert(task)
    fun updateTask(task: Task) = viewModelScope.launch { taskRepository.update(task) }
    fun deleteTask(task: Task) = viewModelScope.launch { taskRepository.delete(task) }
    fun restoreTask(task: Task) = viewModelScope.launch { taskRepository.restore(task) }
}

class DiaryViewModelFactory(
    private val diaryRepository: DiaryRepository,
    private val taskRepository: TaskRepository,
    private val streakRepository: StreakRepository
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(DiaryViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return DiaryViewModel(diaryRepository, taskRepository, streakRepository) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
