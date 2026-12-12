package pt.ipt.mystreaks.data

import androidx.room.TypeConverter
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import pt.ipt.mystreaks.data.model.StreakRecord
import pt.ipt.mystreaks.data.model.SubTask

class Converters {

    @TypeConverter
    fun fromSubTaskList(value: List<SubTask>?): String = gson.toJson(value ?: emptyList<SubTask>())

    @TypeConverter
    fun toSubTaskList(value: String?): List<SubTask> {
        if (value.isNullOrBlank()) return emptyList()
        return runCatching { gson.fromJson<List<SubTask>>(value, subTaskListType) ?: emptyList() }
            .getOrDefault(emptyList())
    }

    // NOVO: Conversores para o Histórico de Streaks
    @TypeConverter
    fun fromStreakRecordList(value: List<StreakRecord>?): String = gson.toJson(value ?: emptyList<StreakRecord>())

    @TypeConverter
    fun toStreakRecordList(value: String?): List<StreakRecord> {
        if (value.isNullOrBlank()) return emptyList()
        return runCatching { gson.fromJson<List<StreakRecord>>(value, streakRecordListType) ?: emptyList() }
            .getOrDefault(emptyList())
    }

    // Adiciona isto dentro da tua classe Converters
    @TypeConverter
    fun fromLongList(value: List<Long>?): String {
        return gson.toJson(value ?: emptyList<Long>())
    }

    @TypeConverter
    fun toLongList(value: String?): List<Long> {
        if (value.isNullOrBlank()) return emptyList()
        return runCatching { gson.fromJson<List<Long>>(value, longListType) ?: emptyList() }
            .getOrDefault(emptyList())
    }

    // NOVO: Ensina o Room a lidar com a List<Int> dos notifyDays
    @TypeConverter
    fun fromIntList(value: List<Int>?): String {
        return gson.toJson(value ?: emptyList<Int>())
    }

    @TypeConverter
    fun toIntList(value: String?): List<Int> {
        if (value.isNullOrBlank()) return emptyList()
        return runCatching { gson.fromJson<List<Int>>(value, intListType) ?: emptyList() }
            .getOrDefault(emptyList())
    }

    companion object {
        private val gson = Gson()
        private val subTaskListType = object : TypeToken<List<SubTask>>() {}.type
        private val streakRecordListType = object : TypeToken<List<StreakRecord>>() {}.type
        private val longListType = object : TypeToken<List<Long>>() {}.type
        private val intListType = object : TypeToken<List<Int>>() {}.type
    }
}