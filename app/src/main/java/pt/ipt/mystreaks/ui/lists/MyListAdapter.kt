package pt.ipt.mystreaks.ui.lists

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Paint
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.text.HtmlCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.card.MaterialCardView
import pt.ipt.mystreaks.R
import pt.ipt.mystreaks.data.model.MyList
import pt.ipt.mystreaks.data.model.Tag
import pt.ipt.mystreaks.sync.SyncPayloadMapper
import pt.ipt.mystreaks.utils.TagBadgeHelper

class MyListAdapter(
    private val onEditClicked: (MyList) -> Unit,
    private val onChecklistUpdated: ((MyList) -> Unit)? = null
) : ListAdapter<MyList, MyListAdapter.MyListViewHolder>(MyListComparator()) {

    private var tagColorMap: Map<String, Int> = emptyMap()
    private val htmlCache = LruCache<String, CharSequence>(64)

    fun setTags(tags: List<Tag>) {
        val newMap = TagBadgeHelper.buildColorMap(tags)
        if (newMap != tagColorMap) {
            tagColorMap = newMap
            if (itemCount > 0) {
                notifyItemRangeChanged(0, itemCount, PAYLOAD_TAGS)
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MyListViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_my_list, parent, false)
        return MyListViewHolder(view)
    }

    override fun onBindViewHolder(holder: MyListViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    override fun onBindViewHolder(holder: MyListViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isNotEmpty() && payloads.all { it == PAYLOAD_TAGS }) {
            holder.bindTag(getItem(position))
        } else {
            super.onBindViewHolder(holder, position, payloads)
        }
    }

    inner class MyListViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val cardView: MaterialCardView = itemView as MaterialCardView
        private val tvListName: TextView = itemView.findViewById(R.id.tvListName)
        private val tvTag: TextView = itemView.findViewById(R.id.tvTag)
        private val tvListContent: TextView = itemView.findViewById(R.id.tvListContent)
        private val layoutChecklistPreview: LinearLayout = itemView.findViewById(R.id.layoutChecklistPreview)
        private val ivPinned: ImageView = itemView.findViewById(R.id.ivPinned)
        private var currentList: MyList? = null

        init {
            itemView.setOnClickListener {
                val list = currentList ?: return@setOnClickListener
                onEditClicked(list)
            }
        }

        fun bindTag(myList: MyList) {
            currentList = myList
            TagBadgeHelper.bindTagBadge(tvTag, myList.tag, tagColorMap)
        }

        fun bind(myList: MyList) {
            currentList = myList
            tvListName.text = myList.name

            ivPinned.visibility = if (myList.isPinned && !myList.isArchived) View.VISIBLE else View.GONE

            val rawContent = myList.content
            if (rawContent.isNotBlank()) {
                tvListContent.visibility = View.VISIBLE
                val cacheKey = "${myList.id}:${myList.updatedAt}:${rawContent.hashCode()}"
                val parsed = htmlCache.get(cacheKey) ?: run {
                    val spanned = try {
                        HtmlCompat.fromHtml(rawContent, HtmlCompat.FROM_HTML_MODE_COMPACT)
                    } catch (_: Exception) {
                        rawContent
                    }
                    htmlCache.put(cacheKey, spanned)
                    spanned
                }
                tvListContent.text = parsed
            } else {
                tvListContent.visibility = View.GONE
            }

            TagBadgeHelper.bindTagBadge(tvTag, myList.tag, tagColorMap)

            val bgColorHex = myList.backgroundColor ?: "#FFFFFF"
            val bgColorInt = runCatching { Color.parseColor(bgColorHex) }.getOrDefault(Color.WHITE)
            cardView.setCardBackgroundColor(bgColorInt)

            val luminance = ColorUtils.calculateLuminance(bgColorInt)
            val isDark = luminance < 0.45

            if (isDark) {
                tvListName.setTextColor(Color.WHITE)
                tvListContent.setTextColor(DARK_CONTENT_COLOR)
                ivPinned.imageTintList = DARK_PIN_TINT
                cardView.strokeWidth = 0
            } else {
                tvListName.setTextColor(LIGHT_TITLE_COLOR)
                tvListContent.setTextColor(LIGHT_CONTENT_COLOR)
                ivPinned.imageTintList = LIGHT_PIN_TINT
                val isNearWhite = luminance > 0.85
                cardView.strokeWidth = if (isNearWhite) 2 else 0
                cardView.strokeColor = LIGHT_STROKE_COLOR
            }

            bindChecklistPreview(myList, isDark)
        }

        private fun bindChecklistPreview(myList: MyList, isDark: Boolean) {
            val items = SyncPayloadMapper.parseListChecklist(myList.checklistJson)
            layoutChecklistPreview.removeAllViews()
            if (items.isEmpty()) {
                layoutChecklistPreview.visibility = View.GONE
                return
            }

            layoutChecklistPreview.visibility = View.VISIBLE
            val ctx = itemView.context
            val activeTextColor = if (isDark) Color.WHITE else LIGHT_TITLE_COLOR
            val doneTextColor = if (isDark) DARK_CONTENT_COLOR else LIGHT_CONTENT_COLOR
            val dp = ctx.resources.displayMetrics.density

            val doneCount = items.count { it.isChecked }
            val summary = TextView(ctx).apply {
                text = "☑ Checklist ($doneCount/${items.size})"
                textSize = 11.5f
                setTextColor(doneTextColor)
                setPadding(0, 0, 0, (2 * dp).toInt())
            }
            layoutChecklistPreview.addView(summary)

            items.take(4).forEachIndexed { idx, item ->
                val row = TextView(ctx).apply {
                    text = "${if (item.isChecked) "☑" else "☐"} ${item.text}"
                    textSize = 12.5f
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setTextColor(if (item.isChecked) doneTextColor else activeTextColor)
                    if (item.isChecked) {
                        paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                    }
                    setPadding(0, (2 * dp).toInt(), 0, (2 * dp).toInt())
                    if (onChecklistUpdated != null) {
                        setOnClickListener {
                            val updatedItems = items.toMutableList().apply {
                                this[idx] = this[idx].copy(isChecked = !this[idx].isChecked)
                            }
                            onChecklistUpdated.invoke(
                                myList.copy(checklistJson = SyncPayloadMapper.serializeListChecklist(updatedItems))
                            )
                        }
                    }
                }
                layoutChecklistPreview.addView(row)
            }
            if (items.size > 4) {
                val more = TextView(ctx).apply {
                    text = "+${items.size - 4} itens..."
                    textSize = 11f
                    setTextColor(doneTextColor)
                }
                layoutChecklistPreview.addView(more)
            }
        }
    }

    class MyListComparator : DiffUtil.ItemCallback<MyList>() {
        override fun areItemsTheSame(oldItem: MyList, newItem: MyList) = oldItem.id == newItem.id
        override fun areContentsTheSame(oldItem: MyList, newItem: MyList) = oldItem == newItem
    }

    companion object {
        private const val PAYLOAD_TAGS = "tags"
        private val DARK_CONTENT_COLOR = Color.parseColor("#E5E7EB")
        private val DARK_PIN_TINT = ColorStateList.valueOf(Color.parseColor("#FFCA28"))
        private val LIGHT_TITLE_COLOR = Color.parseColor("#1F2937")
        private val LIGHT_CONTENT_COLOR = Color.parseColor("#4B5563")
        private val LIGHT_PIN_TINT = ColorStateList.valueOf(Color.parseColor("#FF6D00"))
        private val LIGHT_STROKE_COLOR = Color.parseColor("#14000000")
    }
}
