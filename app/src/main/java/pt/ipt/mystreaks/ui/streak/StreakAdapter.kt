package pt.ipt.mystreaks.ui.streak

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.zerobranch.layout.SwipeLayout
import pt.ipt.mystreaks.R
import pt.ipt.mystreaks.data.model.Streak
import pt.ipt.mystreaks.data.model.Tag
import pt.ipt.mystreaks.utils.TagBadgeHelper
import pt.ipt.mystreaks.utils.setInfoTooltip

class StreakAdapter(
    private val onStreakCheckChanged: (Streak, Boolean) -> Unit,
    private val onHistoryClicked: (Streak) -> Unit,
    private val onEditClicked: (Streak) -> Unit,
    private val onArchiveClicked: (Streak) -> Unit,
    private val onDeleteClicked: (Streak) -> Unit
) : ListAdapter<Streak, StreakAdapter.StreakViewHolder>(StreakDiffCallback()) {

    private var currentlyOpenLayout: SwipeLayout? = null
    private var tagColorMap: Map<String, Int> = emptyMap()

    fun setTags(tags: List<Tag>) {
        val newMap = TagBadgeHelper.buildColorMap(tags)
        if (newMap != tagColorMap) {
            tagColorMap = newMap
            if (itemCount > 0) {
                notifyItemRangeChanged(0, itemCount, PAYLOAD_TAGS)
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): StreakViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_streak, parent, false)
        return StreakViewHolder(view)
    }

    override fun onBindViewHolder(holder: StreakViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    override fun onBindViewHolder(holder: StreakViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isNotEmpty() && payloads.all { it == PAYLOAD_TAGS }) {
            holder.bindTag(getItem(position))
        } else {
            super.onBindViewHolder(holder, position, payloads)
        }
    }

    inner class StreakViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvActivityName: TextView = itemView.findViewById(R.id.tvActivityName)
        private val tvType: TextView = itemView.findViewById(R.id.tvType)
        private val tvTag: TextView = itemView.findViewById(R.id.tvTag)
        private val tvStreakCount: TextView = itemView.findViewById(R.id.tvStreakCount)
        private val cbCompleted: CheckBox = itemView.findViewById(R.id.cbCompleted)
        private val ivEdit: ImageView = itemView.findViewById(R.id.ivEdit)
        private val ivHistory: ImageView = itemView.findViewById(R.id.ivHistory)
        private val swipeLayout: SwipeLayout = itemView.findViewById(R.id.swipe_layout)
        private val btnArchive: ImageView = itemView.findViewById(R.id.btnArchive)
        private val btnDelete: ImageView = itemView.findViewById(R.id.btnDelete)
        private var currentStreak: Streak? = null

        init {
            ivEdit.setInfoTooltip(R.string.tooltip_edit)
            btnArchive.setInfoTooltip(R.string.tooltip_archive)
            btnDelete.setInfoTooltip(R.string.tooltip_delete)

            ivEdit.setOnClickListener {
                val streak = currentStreak ?: return@setOnClickListener
                currentlyOpenLayout?.close(true)
                onEditClicked(streak)
            }
            ivHistory.setOnClickListener {
                val streak = currentStreak ?: return@setOnClickListener
                currentlyOpenLayout?.close(true)
                onHistoryClicked(streak)
            }
            btnArchive.setOnClickListener {
                val streak = currentStreak ?: return@setOnClickListener
                swipeLayout.close(true)
                onArchiveClicked(streak)
            }
            btnDelete.setOnClickListener {
                val streak = currentStreak ?: return@setOnClickListener
                swipeLayout.close(true)
                onDeleteClicked(streak)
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
        }

        fun bindTag(streak: Streak) {
            currentStreak = streak
            TagBadgeHelper.bindTagBadge(tvTag, streak.tag, tagColorMap)
        }

        fun bind(streak: Streak) {
            currentStreak = streak
            tvActivityName.text = streak.name

            val tipoBase = when (streak.type) {
                "S" -> "Semanal"
                "M" -> "Mensal"
                else -> "Diária"
            }
            val relogioText = if (streak.remindHour != null && streak.remindMinute != null) {
                String.format(" • ⏰ %02d:%02d", streak.remindHour, streak.remindMinute)
            } else {
                ""
            }
            tvType.text = "$tipoBase$relogioText"
            tvStreakCount.text = streak.count.toString()

            cbCompleted.setOnCheckedChangeListener(null)
            cbCompleted.isChecked = streak.isCompleted
            cbCompleted.setOnCheckedChangeListener { _, isChecked ->
                currentlyOpenLayout?.close(true)
                onStreakCheckChanged(streak, isChecked)
            }

            TagBadgeHelper.bindTagBadge(tvTag, streak.tag, tagColorMap)
        }
    }

    class StreakDiffCallback : DiffUtil.ItemCallback<Streak>() {
        override fun areItemsTheSame(oldItem: Streak, newItem: Streak): Boolean = oldItem.id == newItem.id
        override fun areContentsTheSame(oldItem: Streak, newItem: Streak): Boolean = oldItem == newItem
    }

    companion object {
        private const val PAYLOAD_TAGS = "tags"
    }
}