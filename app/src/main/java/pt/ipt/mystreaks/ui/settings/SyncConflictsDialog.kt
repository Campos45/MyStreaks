package pt.ipt.mystreaks.ui.settings

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import pt.ipt.mystreaks.R
import pt.ipt.mystreaks.data.model.SyncConflict
import pt.ipt.mystreaks.sync.SyncPayloadMapper

object SyncConflictsDialog {

    fun show(
        context: Context,
        conflicts: List<SyncConflict>,
        onApply: (acceptedIds: List<Int>, rejectedIds: List<Int>, mergedStreakIds: List<Int>) -> Unit
    ) {
        if (conflicts.isEmpty()) return

        val view = LayoutInflater.from(context).inflate(R.layout.dialog_sync_conflicts, null)
        val cbSelectAll = view.findViewById<MaterialCheckBox>(R.id.cbSelectAllConflicts)
        val rv = view.findViewById<RecyclerView>(R.id.rvSyncConflicts)

        val selectedIds = conflicts.map { it.id }.toMutableSet()
        val mergeStreakIds = conflicts.filter { it.entityType == "streak" }.map { it.id }.toMutableSet()
        var isUpdatingMaster = false

        lateinit var adapter: ConflictAdapter

        fun updateMasterCheckbox() {
            isUpdatingMaster = true
            cbSelectAll.isChecked = selectedIds.size == conflicts.size
            cbSelectAll.text = context.getString(
                R.string.sync_conflicts_select_all,
                selectedIds.size,
                conflicts.size
            )
            isUpdatingMaster = false
        }

        adapter = ConflictAdapter(
            items = conflicts,
            selectedIds = selectedIds,
            mergeStreakIds = mergeStreakIds,
            onToggle = { conflictId, checked ->
                if (checked) selectedIds.add(conflictId) else selectedIds.remove(conflictId)
                updateMasterCheckbox()
            },
            onToggleMerge = { conflictId, checked ->
                if (checked) mergeStreakIds.add(conflictId) else mergeStreakIds.remove(conflictId)
            }
        )

        rv.layoutManager = LinearLayoutManager(context)
        rv.adapter = adapter
        updateMasterCheckbox()

        cbSelectAll.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingMaster) return@setOnCheckedChangeListener
            selectedIds.clear()
            if (isChecked) {
                selectedIds.addAll(conflicts.map { it.id })
            }
            updateMasterCheckbox()
            adapter.notifyDataSetChanged()
        }

        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.sync_conflicts_title, conflicts.size))
            .setView(view)
            .setNegativeButton(R.string.sync_conflicts_later, null)
            .setPositiveButton(R.string.sync_conflicts_apply) { _, _ ->
                val merged = conflicts.filter { mergeStreakIds.contains(it.id) }.map { it.id }
                val remaining = conflicts.filter { !mergeStreakIds.contains(it.id) }
                val accepted = remaining.filter { selectedIds.contains(it.id) }.map { it.id }
                val rejected = remaining.filter { !selectedIds.contains(it.id) }.map { it.id }
                onApply(accepted, rejected, merged)
            }
            .show()
    }

    private class ConflictAdapter(
        private val items: List<SyncConflict>,
        private val selectedIds: MutableSet<Int>,
        private val mergeStreakIds: MutableSet<Int>,
        private val onToggle: (Int, Boolean) -> Unit,
        private val onToggleMerge: (Int, Boolean) -> Unit
    ) : RecyclerView.Adapter<ConflictAdapter.ViewHolder>() {

        class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val cbAccept: MaterialCheckBox = view.findViewById(R.id.cbAcceptRemote)
            val cbMerge: MaterialCheckBox = view.findViewById(R.id.cbMergeStreakDates)
            val tvDescription: TextView = view.findViewById(R.id.tvConflictDescription)
            val tvAction: TextView = view.findViewById(R.id.tvConflictAction)
            val tvLocal: TextView = view.findViewById(R.id.tvLocalPreview)
            val tvRemote: TextView = view.findViewById(R.id.tvRemotePreview)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_sync_conflict, parent, false)
            return ViewHolder(view)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val item = items[position]
            val ctx = holder.itemView.context
            val isChecked = selectedIds.contains(item.id)
            val isStreak = item.entityType == "streak"
            val isMerged = isStreak && mergeStreakIds.contains(item.id)

            holder.tvDescription.text = item.description
            holder.tvLocal.text = SyncPayloadMapper.formatReadableEntityDiff(
                localJson = item.localValue,
                remoteWrapperJson = item.remoteValue,
                showRemote = false
            )
            holder.tvRemote.text = SyncPayloadMapper.formatReadableEntityDiff(
                localJson = item.localValue,
                remoteWrapperJson = item.remoteValue,
                showRemote = true
            )

            fun updateActionText(checked: Boolean, merged: Boolean) {
                holder.tvAction.text = ctx.getString(
                    when {
                        merged -> R.string.sync_conflict_action_merge
                        checked -> R.string.sync_conflict_action_remote
                        else -> R.string.sync_conflict_action_local
                    }
                )
            }

            holder.cbAccept.setOnCheckedChangeListener(null)
            holder.cbAccept.isChecked = isChecked
            holder.cbAccept.isEnabled = !isMerged

            holder.cbMerge.setOnCheckedChangeListener(null)
            holder.cbMerge.visibility = if (isStreak) View.VISIBLE else View.GONE
            holder.cbMerge.isChecked = isMerged

            updateActionText(isChecked, isMerged)

            holder.cbAccept.setOnCheckedChangeListener { _, checked ->
                updateActionText(checked, holder.cbMerge.isChecked)
                onToggle(item.id, checked)
            }
            holder.cbMerge.setOnCheckedChangeListener { _, merged ->
                holder.cbAccept.isEnabled = !merged
                updateActionText(holder.cbAccept.isChecked, merged)
                onToggleMerge(item.id, merged)
            }
            holder.itemView.setOnClickListener {
                if (!holder.cbMerge.isChecked) {
                    holder.cbAccept.toggle()
                }
            }
        }
    }
}
