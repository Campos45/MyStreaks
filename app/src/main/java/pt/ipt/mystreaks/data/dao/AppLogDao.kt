package pt.ipt.mystreaks.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import pt.ipt.mystreaks.data.model.AppLog

@Dao
interface AppLogDao {
    @Query("DELETE FROM logs_table")
    suspend fun deleteAll()
    @Insert
    suspend fun insertLog(log: AppLog)

    @Query("SELECT * FROM logs_table ORDER BY timestamp DESC LIMIT 500")
    fun getAllLogs(): Flow<List<AppLog>>

    @Query("DELETE FROM logs_table WHERE id NOT IN (SELECT id FROM logs_table ORDER BY timestamp DESC LIMIT :keepCount)")
    suspend fun trimOldLogs(keepCount: Int = 500)

    @Query("SELECT * FROM logs_table")
    suspend fun getAllLogsSync(): List<AppLog>
}