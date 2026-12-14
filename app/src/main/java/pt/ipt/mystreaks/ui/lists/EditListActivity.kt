package pt.ipt.mystreaks.ui.lists

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Bundle
import android.text.Editable
import android.text.Spannable
import android.text.SpannableString
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.QuoteSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.text.HtmlCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pt.ipt.mystreaks.R
import pt.ipt.mystreaks.data.AppDatabase
import pt.ipt.mystreaks.data.model.AppLog
import pt.ipt.mystreaks.data.model.ListChecklistItem
import pt.ipt.mystreaks.data.model.MyList
import pt.ipt.mystreaks.data.model.Tag
import pt.ipt.mystreaks.data.repository.LogRepository
import pt.ipt.mystreaks.data.repository.MyListRepository
import pt.ipt.mystreaks.data.repository.TagRepository
import pt.ipt.mystreaks.databinding.ActivityEditListBinding
import pt.ipt.mystreaks.sync.SyncPayloadMapper
import pt.ipt.mystreaks.ui.settings.TagDropdownAdapter
import pt.ipt.mystreaks.utils.AppPreferences
import pt.ipt.mystreaks.utils.EditTextUndoRedo
import pt.ipt.mystreaks.utils.HexagonColorPickerView
import pt.ipt.mystreaks.utils.setInfoTooltip
import java.util.UUID

class EditListActivity : AppCompatActivity() {

    private lateinit var binding: ActivityEditListBinding
    private val database by lazy { AppDatabase.getDatabase(this) }
    private val repository by lazy { MyListRepository(database.myListDao()) }
    private val logRepository by lazy { LogRepository(database.appLogDao()) }

    private var currentListId: Int = -1
    private var loadedList: MyList? = null
    private var currentBgColor: String = "#FFFFFF"
    private var isPinned: Boolean = false
    private var isArchived: Boolean = false

    private var isBoldActive = false
    private var isItalicActive = false
    private var isUnderlineActive = false
    private var currentTextSizeFactor = 1.0f
    private var currentTextColor: Int? = null
    private var undoRedo: EditTextUndoRedo? = null
    private var isSavingOrClosing = false
    private val checklistItems = mutableListOf<ListChecklistItem>()
    private var resolvedTextColor: Int = Color.parseColor("#1A202C")
    private var resolvedHintColor: Int = Color.parseColor("#718096")

    override fun onCreate(savedInstanceState: Bundle?) {
        AppPreferences.applyDarkMode(AppPreferences.isDarkMode(this))
        AppPreferences.applyLanguage(AppPreferences.getLanguage(this))
        super.onCreate(savedInstanceState)
        binding = ActivityEditListBinding.inflate(layoutInflater)
        setContentView(binding.root)

        currentListId = intent.getIntExtra(EXTRA_LIST_ID, -1)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                saveAndFinish()
            }
        })

        setupToolbars()
        setupFormatting()
        setupChecklist()
        setupTagsDropdown()
        setupListeners()
        updateBgColor(currentBgColor)
        if (currentListId == -1) {
            undoRedo = EditTextUndoRedo(binding.etListContent)
        } else {
            loadListData()
        }
    }

    private fun setupToolbars() {
        binding.tvToolbarTitle.text = if (currentListId == -1) getString(R.string.new_list) else getString(R.string.edit_list_title)

        binding.btnBack.setInfoTooltip(R.string.save)
        binding.btnPin.setInfoTooltip(R.string.tooltip_pin)
        binding.btnBgColor.setInfoTooltip(R.string.tooltip_color)
        binding.btnArchiveList.setInfoTooltip(R.string.tooltip_archive)
        binding.btnDeleteList.setInfoTooltip(R.string.tooltip_delete)
        binding.btnSaveList.setInfoTooltip(R.string.save)

        binding.btnFormat.setInfoTooltip("Formatação de texto")
        binding.btnUndo.setInfoTooltip("Desfazer")
        binding.btnRedo.setInfoTooltip("Refazer")
    }

    private fun setupTagsDropdown() {
        lifecycleScope.launch(Dispatchers.IO) {
            val tags = database.tagDao().getAllTagsSyncList().filter { it.type == "L" }
            withContext(Dispatchers.Main) {
                binding.etTag.setAdapter(TagDropdownAdapter(this@EditListActivity, tags))
                binding.etTag.setOnClickListener { binding.etTag.showDropDown() }
                binding.etTag.setOnItemClickListener { parent, _, position, _ ->
                    val tag = parent.getItemAtPosition(position) as Tag
                    binding.etTag.setText(tag.name, false)
                }
            }
        }
    }

    private fun setupFormatting() {
        binding.btnFormat.setOnClickListener {
            val isVisible = binding.formatToolbar.visibility == View.VISIBLE
            binding.formatToolbar.visibility = if (isVisible) View.GONE else View.VISIBLE
        }

        binding.btnUndo.setOnClickListener { undoRedo?.undo() }
        binding.btnRedo.setOnClickListener { undoRedo?.redo() }

        binding.btnBold.setOnClickListener {
            isBoldActive = !isBoldActive
            updateButtonStates()
            applyStyleToSelection(StyleSpan(Typeface.BOLD))
        }

        binding.btnItalic.setOnClickListener {
            isItalicActive = !isItalicActive
            updateButtonStates()
            applyStyleToSelection(StyleSpan(Typeface.ITALIC))
        }

        binding.btnUnderline.setOnClickListener {
            isUnderlineActive = !isUnderlineActive
            updateButtonStates()
            applyStyleToSelection(UnderlineSpan())
        }

        binding.btnTitle1.setOnClickListener {
            currentTextSizeFactor = 1.4f
            applyStyleToSelection(RelativeSizeSpan(1.4f))
        }

        binding.btnTitle2.setOnClickListener {
            currentTextSizeFactor = 1.2f
            applyStyleToSelection(RelativeSizeSpan(1.2f))
        }

        binding.btnNormalText.setOnClickListener {
            currentTextSizeFactor = 1.0f
            applyStyleToSelection(RelativeSizeSpan(1.0f))
        }

        binding.btnBulletList.setOnClickListener {
            prefixSelectedLines(isNumbered = false)
        }

        binding.btnNumberedList.setOnClickListener {
            prefixSelectedLines(isNumbered = true)
        }

        binding.btnQuote.setOnClickListener {
            val primaryColor = ContextCompat.getColor(this, R.color.primary)
            val editable = binding.etListContent.text ?: return@setOnClickListener
            val start = binding.etListContent.selectionStart.coerceAtLeast(0)
            val end = binding.etListContent.selectionEnd.coerceAtLeast(start)
            val lineStart = editable.toString().lastIndexOf('\n', (start - 1).coerceAtLeast(0)).let { if (it < 0) 0 else it + 1 }
            val lineEnd = editable.toString().indexOf('\n', end).let { if (it < 0) editable.length else it }
            if (lineStart < lineEnd) {
                editable.setSpan(QuoteSpan(primaryColor), lineStart, lineEnd, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            } else {
                editable.insert(start, "❝ ")
            }
        }

        binding.btnDivider.setOnClickListener {
            val editable = binding.etListContent.text ?: return@setOnClickListener
            val pos = binding.etListContent.selectionStart.coerceIn(0, editable.length)
            val prefix = if (pos > 0 && editable[pos - 1] != '\n') "\n" else ""
            editable.insert(pos, "$prefix──────────\n")
        }

        binding.btnChecklistToggle.setOnClickListener {
            binding.layoutChecklistSection.visibility = View.VISIBLE
            binding.etNewChecklistItem.requestFocus()
        }

        binding.btnClearFormat.setOnClickListener {
            isBoldActive = false
            isItalicActive = false
            isUnderlineActive = false
            currentTextSizeFactor = 1.0f
            currentTextColor = null
            if (binding.etListContent.hasSelection()) {
                val start = binding.etListContent.selectionStart
                val end = binding.etListContent.selectionEnd
                val editable = binding.etListContent.text
                if (editable != null) {
                    val spans = editable.getSpans(start, end, Object::class.java)
                    for (span in spans) {
                        if (span is StyleSpan || span is UnderlineSpan || span is RelativeSizeSpan || span is ForegroundColorSpan || span is QuoteSpan) {
                            editable.removeSpan(span)
                        }
                    }
                }
            }
            updateButtonStates()
            Toast.makeText(this, "Formatação reposta", Toast.LENGTH_SHORT).show()
        }

        binding.btnTextColor.setOnClickListener {
            showTextColorPickerDialog()
        }

        binding.etListContent.addTextChangedListener(object : TextWatcher {
            private var insertedStart = -1
            private var insertedCount = 0

            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                // Only style single typed characters (skip backspace/delete, paste, undo/programmatic load)
                if (count == 1 && before == 0) {
                    insertedStart = start
                    insertedCount = count
                } else {
                    insertedStart = -1
                    insertedCount = 0
                }
            }
            override fun afterTextChanged(s: Editable?) {
                if (s == null || insertedCount != 1 || insertedStart < 0) return
                val end = insertedStart + insertedCount
                if (end > s.length) return

                if (isBoldActive) s.setSpan(StyleSpan(Typeface.BOLD), insertedStart, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (isItalicActive) s.setSpan(StyleSpan(Typeface.ITALIC), insertedStart, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (isUnderlineActive) s.setSpan(UnderlineSpan(), insertedStart, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (currentTextSizeFactor != 1.0f) s.setSpan(RelativeSizeSpan(currentTextSizeFactor), insertedStart, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (currentTextColor != null) s.setSpan(ForegroundColorSpan(currentTextColor!!), insertedStart, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                insertedStart = -1
                insertedCount = 0
            }
        })
    }

    private fun applyStyleToSelection(span: Any) {
        if (binding.etListContent.hasSelection()) {
            val start = binding.etListContent.selectionStart
            val end = binding.etListContent.selectionEnd
            val editable = binding.etListContent.text
            editable?.setSpan(span, start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun prefixSelectedLines(isNumbered: Boolean) {
        val editable = binding.etListContent.text ?: return
        val full = editable.toString()
        val selStart = binding.etListContent.selectionStart.coerceIn(0, full.length)
        val selEnd = binding.etListContent.selectionEnd.coerceIn(selStart, full.length)
        if (full.isEmpty()) {
            editable.insert(0, if (isNumbered) "1. " else "• ")
            return
        }
        val blockStart = full.lastIndexOf('\n', (selStart - 1).coerceAtLeast(0)).let { if (it < 0) 0 else it + 1 }
        val blockEnd = full.indexOf('\n', selEnd).let { if (it < 0) full.length else it }
        val lines = full.substring(blockStart, blockEnd).split('\n')
        val replaced = lines.mapIndexed { idx, line ->
            val clean = line.trimStart()
            if (!isNumbered && clean.startsWith("• ")) {
                line
            } else if (isNumbered && clean.matches(Regex("^\\d+\\.\\s.*"))) {
                line
            } else {
                val prefix = if (isNumbered) "${idx + 1}. " else "• "
                prefix + line
            }
        }.joinToString("\n")
        editable.replace(blockStart, blockEnd, replaced)
    }

    private fun setupChecklist() {
        fun addNewChecklistItem() {
            val text = binding.etNewChecklistItem.text.toString().trim()
            if (text.isBlank()) return
            checklistItems.add(
                ListChecklistItem(
                    syncId = UUID.randomUUID().toString(),
                    text = text,
                    isChecked = false,
                    orderIndex = checklistItems.size
                )
            )
            binding.etNewChecklistItem.setText("")
            binding.layoutChecklistSection.visibility = View.VISIBLE
            renderChecklistItems()
        }

        binding.btnAddChecklistItem.setOnClickListener { addNewChecklistItem() }
        binding.etNewChecklistItem.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                addNewChecklistItem()
                true
            } else false
        }
        binding.btnClearCheckedChecklist.setOnClickListener {
            checklistItems.removeAll { it.isChecked }
            renderChecklistItems()
        }
    }

    private fun renderChecklistItems() {
        val container = binding.layoutChecklistItems
        container.removeAllViews()
        binding.layoutChecklistSection.visibility = if (checklistItems.isNotEmpty() || binding.layoutChecklistSection.visibility == View.VISIBLE) {
            View.VISIBLE
        } else {
            View.GONE
        }

        val dp = resources.displayMetrics.density
        checklistItems.forEachIndexed { idx, item ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, (4 * dp).toInt(), 0, (4 * dp).toInt())
            }

            lateinit var etText: EditText
            val cb = CheckBox(this).apply {
                isChecked = item.isChecked
                buttonTintList = ColorStateList.valueOf(ContextCompat.getColor(this@EditListActivity, R.color.primary))
                setOnCheckedChangeListener { _, checked ->
                    checklistItems[idx] = checklistItems[idx].copy(isChecked = checked)
                    etText.setTextColor(if (checked) resolvedHintColor else resolvedTextColor)
                    etText.paintFlags = if (checked) {
                        etText.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                    } else {
                        etText.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
                    }
                }
            }

            etText = EditText(this).apply {
                setText(item.text)
                background = null
                textSize = 15f
                setTextColor(if (item.isChecked) resolvedHintColor else resolvedTextColor)
                setHintTextColor(resolvedHintColor)
                if (item.isChecked) {
                    paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                }
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                    override fun afterTextChanged(s: Editable?) {
                        checklistItems[idx] = checklistItems[idx].copy(text = s?.toString() ?: "")
                    }
                })
            }

            val btnUp = TextView(this).apply {
                text = "↑"
                textSize = 15f
                setTextColor(resolvedHintColor)
                setPadding((8 * dp).toInt(), (4 * dp).toInt(), (6 * dp).toInt(), (4 * dp).toInt())
                visibility = if (idx > 0) View.VISIBLE else View.INVISIBLE
                setOnClickListener {
                    if (idx > 0) {
                        val prev = checklistItems[idx - 1]
                        checklistItems[idx - 1] = checklistItems[idx]
                        checklistItems[idx] = prev
                        renderChecklistItems()
                    }
                }
            }

            val btnRemove = TextView(this).apply {
                text = "✕"
                textSize = 14f
                setTextColor(Color.parseColor("#EF4444"))
                setPadding((8 * dp).toInt(), (4 * dp).toInt(), (4 * dp).toInt(), (4 * dp).toInt())
                setOnClickListener {
                    checklistItems.removeAt(idx)
                    renderChecklistItems()
                }
            }

            row.addView(cb)
            row.addView(etText)
            row.addView(btnUp)
            row.addView(btnRemove)
            container.addView(row)
        }
    }

    private fun updateButtonStates() {
        binding.btnBold.apply {
            alpha = if (isBoldActive) 1f else 0.45f
            setBackgroundColor(if (isBoldActive) Color.parseColor("#30000000") else Color.TRANSPARENT)
        }
        binding.btnItalic.apply {
            alpha = if (isItalicActive) 1f else 0.45f
            setBackgroundColor(if (isItalicActive) Color.parseColor("#30000000") else Color.TRANSPARENT)
        }
        binding.btnUnderline.apply {
            alpha = if (isUnderlineActive) 1f else 0.45f
            setBackgroundColor(if (isUnderlineActive) Color.parseColor("#30000000") else Color.TRANSPARENT)
        }
    }

    private fun setupListeners() {
        binding.btnBack.setOnClickListener {
            saveAndFinish()
        }

        binding.btnSaveList.setOnClickListener {
            saveAndFinish()
        }

        binding.btnPin.setOnClickListener {
            isPinned = !isPinned
            updatePinUI()
            val msg = if (isPinned) getString(R.string.list_pinned) else getString(R.string.list_unpinned)
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }

        binding.btnBgColor.setOnClickListener {
            showBgColorPickerDialog()
        }

        binding.btnArchiveList.setOnClickListener {
            isArchived = !isArchived
            updateArchiveUI()
            val msg = if (isArchived) getString(R.string.list_archived) else getString(R.string.list_unarchived)
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }

        binding.btnDeleteList.setOnClickListener {
            if (isSavingOrClosing) return@setOnClickListener
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.list_delete_confirm_title)
                .setMessage(R.string.list_delete_confirm_msg)
                .setPositiveButton(R.string.delete) { _, _ ->
                    if (isSavingOrClosing) return@setPositiveButton
                    isSavingOrClosing = true
                    val target = loadedList
                    lifecycleScope.launch {
                        if (target != null) {
                            withContext(Dispatchers.IO + NonCancellable) {
                                repository.delete(target)
                                logRepository.insertLog(AppLog(type = "LISTA", message = "Eliminou a nota '${target.name}'"))
                            }
                        }
                        if (!isFinishing && !isDestroyed) {
                            Toast.makeText(this@EditListActivity, R.string.list_deleted, Toast.LENGTH_SHORT).show()
                            finish()
                        }
                    }
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
    }

    private fun updatePinUI() {
        binding.btnPin.setImageResource(if (isPinned) R.drawable.ic_pin else R.drawable.ic_pin_off)
        binding.btnPin.imageTintList = ColorStateList.valueOf(
            if (isPinned) ContextCompat.getColor(this, R.color.primary) else Color.parseColor("#757575")
        )
    }

    private fun updateArchiveUI() {
        binding.btnArchiveList.setImageResource(if (isArchived) R.drawable.ic_undo else R.drawable.ic_archive)
    }

    private fun updateBgColor(colorHex: String) {
        currentBgColor = colorHex
        try {
            val colorInt = Color.parseColor(colorHex)
            binding.rootEditList.setBackgroundColor(colorInt)

            // Ajustar cor do texto automaticamente para garantir contraste em modo claro e escuro
            val isDarkBg = ColorUtils.calculateLuminance(colorInt) < 0.5
            val textColor = if (isDarkBg) Color.WHITE else Color.parseColor("#1A202C")
            val hintColor = if (isDarkBg) Color.parseColor("#CBD5E0") else Color.parseColor("#718096")
            resolvedTextColor = textColor
            resolvedHintColor = hintColor

            binding.etListName.setTextColor(textColor)
            binding.etListName.setHintTextColor(hintColor)
            binding.etListContent.setTextColor(textColor)
            binding.etListContent.setHintTextColor(hintColor)
            binding.etTag.setTextColor(textColor)
            binding.etTag.setHintTextColor(hintColor)
            binding.tvChecklistHeader.setTextColor(textColor)
            binding.etNewChecklistItem.setTextColor(textColor)
            binding.etNewChecklistItem.setHintTextColor(hintColor)
            renderChecklistItems()
        } catch (e: Exception) {
            // Ignore color parse error
        }
    }

    private fun showTextColorPickerDialog() {
        val colors = arrayOf("Azul", "Verde", "Vermelho", "Laranja", "Preto", "Personalizada...")
        val hexColors = arrayOf("#2196F3", "#4CAF50", "#F44336", "#FF9800", "#000000")
        MaterialAlertDialogBuilder(this)
            .setTitle("Cor do Texto")
            .setItems(colors) { _, which ->
                if (which == colors.size - 1) {
                    val pickerDialogView = layoutInflater.inflate(R.layout.dialog_color_picker, null)
                    val colorPicker = pickerDialogView.findViewById<HexagonColorPickerView>(R.id.hexagonPicker)
                    val cardPreview = pickerDialogView.findViewById<MaterialCardView>(R.id.cardColorPreview)
                    val tvHex = pickerDialogView.findViewById<TextView>(R.id.tvHexPreview)

                    colorPicker.onColorChangeListener = { hex ->
                        val parsed = runCatching { Color.parseColor(hex) }.getOrNull()
                        if (parsed != null) cardPreview.setCardBackgroundColor(parsed)
                        tvHex.text = hex
                    }

                    MaterialAlertDialogBuilder(this)
                        .setView(pickerDialogView)
                        .setPositiveButton("OK") { _, _ ->
                            val colorInt = runCatching { Color.parseColor(colorPicker.currentColorHex) }.getOrNull()
                                ?: return@setPositiveButton
                            currentTextColor = colorInt
                            applyStyleToSelection(ForegroundColorSpan(colorInt))
                        }.show()
                } else {
                    val colorInt = Color.parseColor(hexColors[which])
                    currentTextColor = colorInt
                    applyStyleToSelection(ForegroundColorSpan(colorInt))
                }
            }.show()
    }

    private fun showBgColorPickerDialog() {
        val colorLabels = arrayOf(
            "⚪ Branco Puro",
            "🌾 Areia Suave",
            "🌿 Menta Fresco",
            "🔮 Lavanda Delicado",
            "🌊 Céu Pastel",
            "🍑 Pêssego",
            "🩶 Grafite Moderno",
            "🎨 Personalizada..."
        )
        val hexColors = arrayOf("#FFFFFF", "#FFFBEB", "#ECFDF5", "#F3E8FF", "#F0F9FF", "#FFF7ED", "#2D3748")

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.tooltip_color)
            .setItems(colorLabels) { _, which ->
                if (which == colorLabels.size - 1) {
                    val pickerDialogView = layoutInflater.inflate(R.layout.dialog_color_picker, null)
                    val colorPicker = pickerDialogView.findViewById<HexagonColorPickerView>(R.id.hexagonPicker)
                    val cardPreview = pickerDialogView.findViewById<MaterialCardView>(R.id.cardColorPreview)
                    val tvHex = pickerDialogView.findViewById<TextView>(R.id.tvHexPreview)

                    colorPicker.onColorChangeListener = { hex ->
                        val parsed = runCatching { Color.parseColor(hex) }.getOrNull()
                        if (parsed != null) cardPreview.setCardBackgroundColor(parsed)
                        tvHex.text = hex
                    }

                    MaterialAlertDialogBuilder(this)
                        .setView(pickerDialogView)
                        .setPositiveButton("OK") { _, _ ->
                            updateBgColor(colorPicker.currentColorHex)
                        }.show()
                } else {
                    updateBgColor(hexColors[which])
                }
            }.show()
    }

    private fun loadListData() {
        if (currentListId != -1) {
            binding.btnArchiveList.visibility = View.VISIBLE
            binding.btnDeleteList.visibility = View.VISIBLE

            lifecycleScope.launch(Dispatchers.IO) {
                val list = database.myListDao().getListById(currentListId)
                loadedList = list
                withContext(Dispatchers.Main) {
                    if (isFinishing || isDestroyed) return@withContext
                    if (list != null) {
                        binding.etListName.setText(list.name)
                        binding.etTag.setText(list.tag ?: "", false)
                        try {
                            binding.etListContent.setText(HtmlCompat.fromHtml(list.content, HtmlCompat.FROM_HTML_MODE_COMPACT))
                        } catch (e: Exception) {
                            binding.etListContent.setText(list.content)
                        }
                        isPinned = list.isPinned
                        isArchived = list.isArchived
                        currentBgColor = list.backgroundColor ?: "#FFFFFF"
                        checklistItems.clear()
                        checklistItems.addAll(SyncPayloadMapper.parseListChecklist(list.checklistJson))
                        binding.layoutChecklistSection.visibility = if (checklistItems.isNotEmpty()) View.VISIBLE else View.GONE
                        updatePinUI()
                        updateArchiveUI()
                        updateBgColor(currentBgColor)
                    }
                    undoRedo = EditTextUndoRedo(binding.etListContent)
                }
            }
        }
    }

    private fun saveAndFinish() {
        if (isSavingOrClosing) return
        val name = binding.etListName.text.toString().trim()
        val tagText = binding.etTag.text.toString().trim()
        val finalTag = tagText.ifEmpty { null }
        val contentEditable = binding.etListContent.text ?: SpannableString("")
        val htmlContent = HtmlCompat.toHtml(contentEditable, HtmlCompat.TO_HTML_PARAGRAPH_LINES_CONSECUTIVE)
        val cleanedChecklist = checklistItems
            .mapNotNull { item ->
                val trimmed = item.text.trim()
                if (trimmed.isEmpty()) null else item.copy(text = trimmed)
            }
            .mapIndexed { index, item -> item.copy(orderIndex = index) }
        val finalChecklistJson = SyncPayloadMapper.serializeListChecklist(cleanedChecklist)

        if (name.isBlank() && contentEditable.isBlank() && cleanedChecklist.isEmpty()) {
            finish()
            return
        }

        isSavingOrClosing = true
        val finalName = name.ifBlank { "Sem título" }
        val targetLoaded = loadedList

        lifecycleScope.launch {
            withContext(Dispatchers.IO + NonCancellable) {
                if (finalTag != null) {
                    val tags = database.tagDao().getAllTagsSyncList().filter { it.type == "L" }
                    val exists = tags.any { it.name.trim().equals(finalTag, true) }
                    if (!exists) {
                        TagRepository(database.tagDao()).insert(Tag(name = finalTag, color = "#757575", type = "L"))
                    }
                }

                if (targetLoaded != null) {
                    repository.update(
                        targetLoaded.copy(
                            name = finalName,
                            content = htmlContent,
                            tag = finalTag,
                            backgroundColor = currentBgColor,
                            isPinned = isPinned,
                            isArchived = isArchived,
                            checklistJson = finalChecklistJson
                        )
                    )
                    logRepository.insertLog(AppLog(type = "LISTA", message = "Atualizou a nota '$finalName'"))
                } else {
                    repository.insert(
                        MyList(
                            name = finalName,
                            content = htmlContent,
                            tag = finalTag,
                            backgroundColor = currentBgColor,
                            isPinned = isPinned,
                            isArchived = isArchived,
                            checklistJson = finalChecklistJson
                        )
                    )
                    logRepository.insertLog(AppLog(type = "LISTA_NOVA", message = "Criou a nota '$finalName'"))
                }
            }
            if (!isFinishing && !isDestroyed) {
                Toast.makeText(this@EditListActivity, R.string.list_saved, Toast.LENGTH_SHORT).show()
                finish()
            }
        }
    }

    companion object {
        const val EXTRA_LIST_ID = "EXTRA_LIST_ID"
    }
}
