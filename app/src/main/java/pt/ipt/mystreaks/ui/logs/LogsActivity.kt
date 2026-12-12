package pt.ipt.mystreaks.ui.logs

import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pt.ipt.mystreaks.data.AppDatabase
import pt.ipt.mystreaks.data.model.AppLog
import pt.ipt.mystreaks.data.repository.LogRepository
import pt.ipt.mystreaks.databinding.ActivityLogsBinding
import pt.ipt.mystreaks.utils.AppPreferences
import pt.ipt.mystreaks.utils.setInfoTooltip
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class LogsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLogsBinding
    private val database by lazy { AppDatabase.Companion.getDatabase(this) }
    private val repository by lazy { LogRepository(database.appLogDao()) }
    private val viewModel: LogViewModel by viewModels { LogViewModelFactory(repository) }

    private var currentLogs = emptyList<AppLog>()

    // Lançador para exportar o relatório TXT
    private val exportLogsLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        uri?.let { exportLogsToFile(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        AppPreferences.applyDarkMode(AppPreferences.isDarkMode(this))
        AppPreferences.applyLanguage(AppPreferences.getLanguage(this))
        super.onCreate(savedInstanceState)
        binding = ActivityLogsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Botão Voltar
        binding.btnBack.setOnClickListener { finish() }
        binding.btnBack.setInfoTooltip(getString(pt.ipt.mystreaks.R.string.cancel))
        binding.btnExportLogs.setInfoTooltip(getString(pt.ipt.mystreaks.R.string.tooltip_backup))
        binding.btnClearLogs.setInfoTooltip(getString(pt.ipt.mystreaks.R.string.tooltip_delete))

        // Configurar Lista (RecyclerView)
        val adapter = LogAdapter()
        binding.rvLogs.adapter = adapter
        binding.rvLogs.layoutManager = LinearLayoutManager(this)

        // Observar Dados
        viewModel.allLogs.observe(this) { logs ->
            currentLogs = logs ?: emptyList()
            adapter.submitList(currentLogs)
        }

        // Botão Exportar (Ícone da partilha)
        binding.btnExportLogs.setOnClickListener {
            if (currentLogs.isEmpty()) {
                Toast.makeText(this, "Não há registos!", Toast.LENGTH_SHORT).show()
            } else {
                exportLogsLauncher.launch("mystreaks_logs_report.txt")
            }
        }

        // Botão Limpar Tudo
        binding.btnClearLogs.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("Limpar Histórico?")
                .setMessage("Esta ação irá apagar todos os registos de ações permanentemente.")
                .setPositiveButton("Sim, Limpar") { _, _ ->
                    viewModel.deleteAll()
                    Toast.makeText(this, "Histórico limpo! 🧹", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }
    }

    private fun exportLogsToFile(uri: Uri) {
        val logsSnapshot = currentLogs.toList()
        val appContext = applicationContext
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val os = appContext.contentResolver.openOutputStream(uri)
                        ?: throw IllegalStateException("Não foi possível abrir o ficheiro de destino.")
                    val locale = Locale.getDefault()
                    val headerFmt = SimpleDateFormat("dd/MM/yyyy HH:mm", locale)
                    val rowFmt = SimpleDateFormat("dd/MM/yyyy HH:mm:ss", locale)
                    os.use { stream ->
                        stream.bufferedWriter().use { writer ->
                            writer.write("--- DIÁRIO DE AÇÕES: MYSTREAKS ---\n")
                            writer.write("Relatório gerado em: ${headerFmt.format(Date())}\n\n")
                            for (log in logsSnapshot) {
                                val date = rowFmt.format(Date(log.timestamp))
                                writer.write("[$date] [${log.type}] ${log.message}\n")
                            }
                            writer.flush()
                        }
                    }
                }
                if (!isFinishing && !isDestroyed) {
                    Toast.makeText(this@LogsActivity, "Relatório TXT guardado com sucesso! 📄", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                if (!isFinishing && !isDestroyed) {
                    Toast.makeText(this@LogsActivity, "Erro ao exportar: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}