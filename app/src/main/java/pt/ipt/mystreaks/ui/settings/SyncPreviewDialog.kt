package pt.ipt.mystreaks.ui.settings

import android.app.AlertDialog
import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.LifecycleCoroutineScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pt.ipt.mystreaks.sync.SyncManager
import pt.ipt.mystreaks.sync.SyncPreview
import pt.ipt.mystreaks.sync.SyncPreviewItem
import pt.ipt.mystreaks.sync.SyncResult
import pt.ipt.mystreaks.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object SyncPreviewDialog {

    fun show(
        context: Context,
        scope: LifecycleCoroutineScope,
        syncManager: SyncManager,
        onSynced: (SyncResult) -> Unit,
        onDismissedWithoutSync: () -> Unit = {}
    ) {
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_sync_preview, null)
        val pb = view.findViewById<ProgressBar>(R.id.pbPreviewLoading)
        val layoutContent = view.findViewById<LinearLayout>(R.id.layoutPreviewContent)
        val tvLastSync = view.findViewById<TextView>(R.id.tvPreviewLastSync)
        val tvDeviceMeta = view.findViewById<TextView>(R.id.tvPreviewDeviceMeta)
        val tvCounts = view.findViewById<TextView>(R.id.tvPreviewCounts)
        val layoutWarnings = view.findViewById<LinearLayout>(R.id.layoutPreviewWarnings)
        val tvWarnings = view.findViewById<TextView>(R.id.tvPreviewWarnings)
        val cbRisk = view.findViewById<MaterialCheckBox>(R.id.cbConfirmRiskSync)
        val cbForceOlder = view.findViewById<MaterialCheckBox>(R.id.cbForceOverwriteOlder)
        val rv = view.findViewById<RecyclerView>(R.id.rvSyncPreviewItems)
        val tvEmpty = view.findViewById<TextView>(R.id.tvPreviewEmpty)
        val tvError = view.findViewById<TextView>(R.id.tvPreviewError)

        rv.layoutManager = LinearLayoutManager(context)
        var currentPreview: SyncPreview? = null

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle("Pré-visualizar Sincronização")
            .setView(view)
            .setPositiveButton("Confirmar e Sincronizar", null)
            .setNeutralButton("Checkpoint", null)
            .setNegativeButton("Agora não") { _, _ -> onDismissedWithoutSync() }
            .create()

        dialog.setOnShowListener {
            val btnConfirm = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            val btnCheckpoint = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
            btnConfirm.isEnabled = false
            btnCheckpoint.isEnabled = false

            fun updateConfirmEnabled() {
                val p = currentPreview
                btnConfirm.isEnabled = p != null && (!p.requiresExplicitRiskConfirmation() || cbRisk.isChecked)
            }

            cbRisk.setOnCheckedChangeListener { _, _ -> updateConfirmEnabled() }

            btnCheckpoint.setOnClickListener {
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            syncManager.saveLocalCheckpoint("Checkpoint manual pré-sincronização")
                        }
                        Toast.makeText(context, "Ponto de restauro encriptado guardado!", Toast.LENGTH_SHORT).show()
                    } catch (e: Exception) {
                        Toast.makeText(context, "Erro: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }

            btnConfirm.setOnClickListener {
                val p = currentPreview ?: return@setOnClickListener
                if (p.requiresExplicitRiskConfirmation() && !cbRisk.isChecked) return@setOnClickListener
                btnConfirm.isEnabled = false
                btnConfirm.text = "A sincronizar..."
                val forceOlder = cbForceOlder.isChecked

                scope.launch {
                    try {
                        val res = withContext(Dispatchers.IO) {
                            syncManager.syncNow(isBackground = false, forceOverwriteOlder = forceOlder)
                        }
                        dialog.dismiss()
                        onSynced(res)
                    } catch (e: Exception) {
                        btnConfirm.isEnabled = true
                        btnConfirm.text = "Confirmar e Sincronizar"
                        Toast.makeText(context, "Erro no sync: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }

            scope.launch {
                try {
                    val p = withContext(Dispatchers.IO) { syncManager.previewSync() }
                    currentPreview = p
                    pb.visibility = View.GONE
                    layoutContent.visibility = View.VISIBLE
                    btnCheckpoint.isEnabled = true

                    val fmt = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
                    tvLastSync.text = if (p.lastSyncAt != null) {
                        "Última sincronização: ${fmt.format(Date(p.lastSyncAt))}"
                    } else {
                        "Última sincronização: Sem sincronizações anteriores no servidor"
                    }
                    tvDeviceMeta.text =
                        "Dispositivo: ${p.lastSyncDevice ?: "Outro dispositivo"} • Servidor rev #${p.serverLatestRevision} (Local #${p.localRevision})\n" +
                            "Servidor: ${p.serverActiveRecords} ativos (${p.serverDeletedRecords} apagados) • Telemóvel: ${p.localActiveRecords} ativos"

                    tvCounts.text =
                        "Enviar: ${p.pushCount}  •  Novos: ${p.pullNewCount}  •  Atualizar: ${p.pullUpdateCount}  •  Apagar: ${p.pullDeleteCount}  •  Alertas: ${p.remoteOlderCount + p.conflictCount}"

                    if (p.riskWarnings.isNotEmpty()) {
                        layoutWarnings.visibility = View.VISIBLE
                        tvWarnings.text = p.riskWarnings.joinToString("\n• ", prefix = "• ")
                        cbRisk.visibility = if (p.requiresExplicitRiskConfirmation()) View.VISIBLE else View.GONE
                    } else {
                        layoutWarnings.visibility = View.GONE
                    }

                    cbForceOlder.visibility = if (p.pushCount > 0) View.VISIBLE else View.GONE

                    if (p.items.isEmpty()) {
                        rv.visibility = View.GONE
                        tvEmpty.visibility = View.VISIBLE
                    } else {
                        rv.visibility = View.VISIBLE
                        tvEmpty.visibility = View.GONE
                        rv.adapter = PreviewItemAdapter(p.items, fmt)
                    }
                    updateConfirmEnabled()
                } catch (e: Exception) {
                    pb.visibility = View.GONE
                    tvError.visibility = View.VISIBLE
                    tvError.text = "Erro ao obter pré-visualização: ${e.message}"
                }
            }
        }

        dialog.show()
    }

    private class PreviewItemAdapter(
        private val items: List<SyncPreviewItem>,
        private val fmt: SimpleDateFormat
    ) : RecyclerView.Adapter<PreviewItemAdapter.VH>() {

        class VH(v: View) : RecyclerView.ViewHolder(v) {
            val label: TextView = v.findViewById(R.id.tvPreviewItemLabel)
            val badge: TextView = v.findViewById(R.id.tvPreviewItemBadge)
            val summary: TextView = v.findViewById(R.id.tvPreviewItemSummary)
            val timestamps: TextView = v.findViewById(R.id.tvPreviewItemTimestamps)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.item_sync_preview, parent, false)
            return VH(v)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            holder.label.text = item.label
            holder.badge.text = when (item.action) {
                "pull_new" -> "Novo"
                "pull_update" -> "Atualizar"
                "older_remote" -> "Mais antigo!"
                "pull_delete" -> "Eliminar"
                "conflict" -> "Conflito"
                else -> "Enviar"
            }
            holder.summary.text = item.summary
            val remoteTs = fmt.format(Date(item.updatedAt))
            holder.timestamps.text = if (item.isOlderThanLocal && item.localUpdatedAt != null) {
                "Servidor: $remoteTs | Local (mais recente): ${fmt.format(Date(item.localUpdatedAt))}"
            } else {
                "Versão: $remoteTs"
            }
        }
    }
}
