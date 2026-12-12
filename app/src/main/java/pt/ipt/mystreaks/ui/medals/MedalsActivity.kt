package pt.ipt.mystreaks.ui.medals

import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pt.ipt.mystreaks.R
import pt.ipt.mystreaks.data.AppDatabase
import pt.ipt.mystreaks.databinding.ActivityMedalsBinding
import pt.ipt.mystreaks.utils.AppPreferences
import pt.ipt.mystreaks.utils.setInfoTooltip
import java.util.Calendar

class MedalsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMedalsBinding
    private val database by lazy { AppDatabase.getDatabase(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        AppPreferences.applyDarkMode(AppPreferences.isDarkMode(this))
        AppPreferences.applyLanguage(AppPreferences.getLanguage(this))
        super.onCreate(savedInstanceState)
        binding = ActivityMedalsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnBack.setOnClickListener { finish() }
        binding.btnBack.setInfoTooltip(getString(R.string.cancel))
        binding.rvMedals.layoutManager = GridLayoutManager(this, 2)

        calculateMedals()
    }

    private fun calculateMedals() {
        lifecycleScope.launch {
            try {
                val medalsList = withContext(Dispatchers.IO) {
                    val streaks = database.streakDao().getAllStreaksSync().map { it.toDynamicStreak() }
                    val tasks = database.taskDao().getAllTasksSync()

                    val bestStreak = streaks.maxByOrNull { s -> effectiveStreakDays(s) }
                    val maxStreakEver = bestStreak?.let { effectiveStreakDays(it) } ?: 0
                    val bestStreakName = bestStreak?.let { s ->
                        when (s.type) {
                            "S" -> "${s.name} (${s.calculateBestRun()} sem.)"
                            "M" -> "${s.name} (${s.calculateBestRun()} m.)"
                            else -> s.name
                        }
                    }

                    val completedTasks = tasks.filter { it.isCompleted }
                    val totalTags = database.tagDao().getAllTagsSyncList().size

                    val firstTaskName = completedTasks.minByOrNull { it.completionDate ?: Long.MAX_VALUE }?.name
                    val complexTaskName = completedTasks.find { it.subTasks.size >= 5 }?.name

                    var hasMadrugador = false
                    var madrugadorName: String? = null
                    var hasCoruja = false
                    var corujaName: String? = null
                    var hasFimDeSemana = false
                    var fdsName: String? = null

                    val cal = Calendar.getInstance()
                    completedTasks.forEach { task ->
                        val completedAt = task.completionDate ?: return@forEach
                        cal.timeInMillis = completedAt
                        val hour = cal.get(Calendar.HOUR_OF_DAY)
                        val dayOfWeek = cal.get(Calendar.DAY_OF_WEEK)

                        if (hour < 8 && !hasMadrugador) {
                            hasMadrugador = true
                            madrugadorName = task.name
                        }
                        if ((hour >= 22 || hour < 5) && !hasCoruja) {
                            hasCoruja = true
                            corujaName = task.name
                        }
                        if ((dayOfWeek == Calendar.SATURDAY || dayOfWeek == Calendar.SUNDAY) && !hasFimDeSemana) {
                            hasFimDeSemana = true
                            fdsName = task.name
                        }
                    }

                    listOf(
                        Medal(getString(R.string.medal_spark_name), getString(R.string.medal_spark_desc), "🔥", maxStreakEver >= 3, bestStreakName),
                        Medal(getString(R.string.medal_campfire_name), getString(R.string.medal_campfire_desc), "⛺", maxStreakEver >= 7, bestStreakName),
                        Medal(getString(R.string.medal_volcano_name), getString(R.string.medal_volcano_desc), "🌋", maxStreakEver >= 30, bestStreakName),
                        Medal(getString(R.string.medal_legend_name), getString(R.string.medal_legend_desc), "👑", maxStreakEver >= 100, bestStreakName),
                        Medal(getString(R.string.medal_first_step_name), getString(R.string.medal_first_step_desc), "🌱", completedTasks.isNotEmpty(), firstTaskName),
                        Medal(getString(R.string.medal_machine_name), getString(R.string.medal_machine_desc), "⚙️", completedTasks.size >= 50, null),
                        Medal(getString(R.string.medal_perfectionist_name), getString(R.string.medal_perfectionist_desc), "🧩", complexTaskName != null, complexTaskName),
                        Medal(getString(R.string.medal_organizer_name), getString(R.string.medal_organizer_desc), "🎨", totalTags >= 3, null),
                        Medal(getString(R.string.medal_early_bird_name), getString(R.string.medal_early_bird_desc), "🌅", hasMadrugador, madrugadorName),
                        Medal(getString(R.string.medal_night_owl_name), getString(R.string.medal_night_owl_desc), "🦉", hasCoruja, corujaName),
                        Medal(getString(R.string.medal_weekend_name), getString(R.string.medal_weekend_desc), "🦸‍♂️", hasFimDeSemana, fdsName)
                    )
                }

                if (!isFinishing && !isDestroyed) {
                    binding.rvMedals.adapter = MedalAdapter(medalsList)
                }
            } catch (e: Exception) {
                if (!isFinishing && !isDestroyed) {
                    val msg = e.localizedMessage ?: e.javaClass.simpleName
                    Toast.makeText(this@MedalsActivity, getString(R.string.medal_load_error, msg), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    companion object {
        fun effectiveStreakDays(streak: pt.ipt.mystreaks.data.model.Streak): Int {
            val best = streak.calculateBestRun()
            return when (streak.type) {
                "S" -> best * 7
                "M" -> best * 30
                else -> best
            }
        }

        fun isNightOwlHour(hour: Int): Boolean = hour >= 22 || hour < 5
    }
}