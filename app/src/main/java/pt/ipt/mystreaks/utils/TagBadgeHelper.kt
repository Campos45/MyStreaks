package pt.ipt.mystreaks.utils

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import pt.ipt.mystreaks.data.model.Tag
import java.util.Locale

object TagBadgeHelper {
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val DEFAULT_TAG_COLOR = Color.parseColor("#757575")

    fun normalizeKey(name: String): String =
        name.replace(WHITESPACE_REGEX, "").lowercase(Locale.ROOT)

    fun buildColorMap(tags: List<Tag>): Map<String, Int> {
        if (tags.isEmpty()) return emptyMap()
        val map = HashMap<String, Int>(tags.size)
        for (tag in tags) {
            val parsed = runCatching { Color.parseColor(tag.color) }.getOrDefault(DEFAULT_TAG_COLOR)
            map[normalizeKey(tag.name)] = parsed
        }
        return map
    }

    fun bindTagBadge(tvTag: TextView, tagName: String?, colorMap: Map<String, Int>) {
        if (tagName.isNullOrBlank()) {
            tvTag.visibility = View.GONE
            return
        }
        tvTag.visibility = View.VISIBLE
        val cleanName = tagName.trim()
        tvTag.text = cleanName

        val colorInt = colorMap[normalizeKey(cleanName)] ?: DEFAULT_TAG_COLOR
        val shape = (tvTag.background as? GradientDrawable) ?: GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 32f
        }
        shape.setColor(colorInt)
        if (tvTag.background !== shape) {
            tvTag.background = shape
        }
        ViewCompat.setBackgroundTintList(tvTag, ColorStateList.valueOf(colorInt))
        val textColor = if (ColorUtils.calculateLuminance(colorInt) > 0.55) {
            Color.parseColor("#111827")
        } else {
            Color.WHITE
        }
        tvTag.setTextColor(textColor)
    }
}
