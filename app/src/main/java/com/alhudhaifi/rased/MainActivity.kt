package com.alhudhaifi.rased

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import java.text.SimpleDateFormat
import java.util.*

class MainActivity : AppCompatActivity() {

    private data class UiPalette(
        val isDark: Boolean,
        val bg: Int,
        val cardBg: Int,
        val cardStroke: Int,
        val headerStart: Int,
        val headerEnd: Int,
        val primary: Int,
        val primaryDark: Int,
        val primarySoft: Int,
        val accent: Int,
        val textPrimary: Int,
        val textSecondary: Int,
        val textMuted: Int,
        val inputBg: Int,
        val inputStroke: Int,
        val chipBg: Int,
        val chipStroke: Int,
        val danger: Int,
        val dangerSoft: Int,
        val gold: Int,
        val goldSoft: Int,
        val success: Int,
        val successSoft: Int
    )

    private lateinit var ui: UiPalette
    private lateinit var db: DatabaseHelper
    private lateinit var btnAuto: TextView
    private lateinit var categorySpinner: Spinner
    private lateinit var dateSpinner: Spinner
    private lateinit var searchInput: EditText
    private lateinit var listView: ListView
    private lateinit var linkAdapter: LinkAdapter
    private lateinit var statsText: TextView
    private lateinit var batchBar: LinearLayout
    private lateinit var alertBtn: TextView
    private lateinit var btnSavedChip: TextView
    private lateinit var btnProtChip: TextView
    private lateinit var btnSelectAllChip: TextView

    private lateinit var statTotalVal: TextView
    private lateinit var statTodayVal: TextView
    private lateinit var statSavedVal: TextView

    private var selectedCategory = "الكل"
    private var selectedDateFilter = "الكل"
    private var onlySavedMode = false
    private var onlyProtectedMode = false
    private var currentLinks = listOf<GroupLink>()
    private val selectedIds = HashSet<Long>()
    private val dateFmt = SimpleDateFormat("yyyy/MM/dd hh:mm a", Locale("ar"))
    private val fileDateFmt = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US)

    private val importTxtLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri ?: return@registerForActivityResult
        try {
            val text = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: return@registerForActivityResult
            val added = SmartEngine.processChatExportText(db, text)
            Toast.makeText(this, "✅ تم استخراج $added رابط سعودي", Toast.LENGTH_LONG).show()
            refreshUI()
        } catch (e: Exception) {
            Toast.makeText(this, "❌ تعذر قراءة الملف: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
        }
    }

    private val restoreBackupLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri ?: return@registerForActivityResult
        try {
            val json = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: return@registerForActivityResult
            val count = db.importBackupJson(json)
            Toast.makeText(this, "✅ تم استرجاع $count رابط بنجاح", Toast.LENGTH_LONG).show()
            refreshUI()
        } catch (e: Exception) {
            Toast.makeText(this, "❌ ملف النسخة الاحتياطية غير صالح أو تالف", Toast.LENGTH_LONG).show()
        }
    }

    private val saveBackupJsonLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri ?: return@registerForActivityResult
        try {
            contentResolver.openOutputStream(uri)?.use { out ->
                out.write(db.exportBackupJson().toByteArray(Charsets.UTF_8))
            }
            Toast.makeText(this, "✅ تم حفظ النسخة الاحتياطية بنجاح", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "❌ فشل حفظ الملف: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
        }
    }

    private val saveCategoryTxtLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        uri ?: return@registerForActivityResult
        try {
            val content = currentLinks.joinToString("\n\n") { "${it.name}\n${it.url}" }
            contentResolver.openOutputStream(uri)?.use { out ->
                out.write(content.toByteArray(Charsets.UTF_8))
            }
            Toast.makeText(this, "✅ تم تصدير ${currentLinks.size} رابط إلى ملف نصي", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "❌ فشل تصدير الملف: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
        }
    }

    private fun prefs() = getSharedPreferences("rased_prefs", Context.MODE_PRIVATE)

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun buildPalette(): UiPalette {
        val nightFlags = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val isDark = nightFlags == Configuration.UI_MODE_NIGHT_YES
        return if (isDark) {
            UiPalette(
                isDark = true,
                bg = Color.parseColor("#0B1120"),
                cardBg = Color.parseColor("#131C31"),
                cardStroke = Color.parseColor("#1E2D4A"),
                headerStart = Color.parseColor("#0F1D4A"),
                headerEnd = Color.parseColor("#1D4ED8"),
                primary = Color.parseColor("#3B82F6"),
                primaryDark = Color.parseColor("#1D4ED8"),
                primarySoft = Color.parseColor("#172554"),
                accent = Color.parseColor("#60A5FA"),
                textPrimary = Color.parseColor("#F8FAFC"),
                textSecondary = Color.parseColor("#CBD5E1"),
                textMuted = Color.parseColor("#94A3B8"),
                inputBg = Color.parseColor("#131C31"),
                inputStroke = Color.parseColor("#2A3B5C"),
                chipBg = Color.parseColor("#131C31"),
                chipStroke = Color.parseColor("#2A3B5C"),
                danger = Color.parseColor("#EF4444"),
                dangerSoft = Color.parseColor("#3B151A"),
                gold = Color.parseColor("#F59E0B"),
                goldSoft = Color.parseColor("#38280D"),
                success = Color.parseColor("#10B981"),
                successSoft = Color.parseColor("#0D3326")
            )
        } else {
            UiPalette(
                isDark = false,
                bg = Color.parseColor("#F1F5F9"),
                cardBg = Color.parseColor("#FFFFFF"),
                cardStroke = Color.parseColor("#E2E8F0"),
                headerStart = Color.parseColor("#1E3A8A"),
                headerEnd = Color.parseColor("#2563EB"),
                primary = Color.parseColor("#1D4ED8"),
                primaryDark = Color.parseColor("#1E3A8A"),
                primarySoft = Color.parseColor("#DBEAFE"),
                accent = Color.parseColor("#2563EB"),
                textPrimary = Color.parseColor("#0F172A"),
                textSecondary = Color.parseColor("#334155"),
                textMuted = Color.parseColor("#64748B"),
                inputBg = Color.parseColor("#FFFFFF"),
                inputStroke = Color.parseColor("#CBD5E1"),
                chipBg = Color.parseColor("#FFFFFF"),
                chipStroke = Color.parseColor("#CBD5E1"),
                danger = Color.parseColor("#DC2626"),
                dangerSoft = Color.parseColor("#FEE2E2"),
                gold = Color.parseColor("#D97706"),
                goldSoft = Color.parseColor("#FEF3C7"),
                success = Color.parseColor("#059669"),
                successSoft = Color.parseColor("#D1FAE5")
            )
        }
    }

    private fun roundedBg(fillColor: Int, radiusDp: Int, strokeColor: Int = 0, strokeDp: Int = 0): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(fillColor)
            if (strokeDp > 0 && strokeColor != 0) setStroke(dp(strokeDp), strokeColor)
        }
    }

    private fun gradientBg(startColor: Int, endColor: Int, radiusDp: Int): GradientDrawable {
        return GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(startColor, endColor)
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
        }
    }

    private fun applySavedThemeMode() {
        val mode = prefs().getInt("theme_mode", AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        if (AppCompatDelegate.getDefaultNightMode() != mode) {
            AppCompatDelegate.setDefaultNightMode(mode)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        applySavedThemeMode()
        super.onCreate(savedInstanceState)
        db = DatabaseHelper.getInstance(this)
        ui = buildPalette()

        val outerRoot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ui.bg)
        }

        // ====== 1. Royal Blue Header Banner ======
        val headerBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(16))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(ui.headerStart, ui.headerEnd)
            ).apply {
                cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, dp(22).toFloat(), dp(22).toFloat(), dp(22).toFloat(), dp(22).toFloat())
            }
            elevation = dp(4).toFloat()
        }

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val appTitleTv = TextView(this).apply {
            text = "راصد القروبات — الحذيفي"
            setTextColor(Color.WHITE)
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
        }
        val appSubTv = TextView(this).apply {
            text = "الإصدار 2.8 • فحص شامل ودقيق"
            setTextColor(Color.parseColor("#BFDBFE"))
            textSize = 11.5f
            setPadding(0, dp(2), 0, 0)
        }
        titleCol.addView(appTitleTv)
        titleCol.addView(appSubTv)

        alertBtn = TextView(this).apply {
            text = "🔔"
            setTextColor(Color.WHITE)
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(11), dp(7), dp(11), dp(7))
            background = roundedBg(Color.parseColor("#26FFFFFF"), 14, Color.parseColor("#44FFFFFF"), 1)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(8)
            }
            setOnClickListener { showAlertsDialog() }
        }

        val btnMenu = TextView(this).apply {
            text = "⚙️ الإدارة"
            setTextColor(Color.WHITE)
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = roundedBg(Color.parseColor("#26FFFFFF"), 14, Color.parseColor("#44FFFFFF"), 1)
            setOnClickListener { showToolsMenu() }
        }

        headerBox.addView(titleCol)
        headerBox.addView(alertBtn)
        headerBox.addView(btnMenu)
        outerRoot.addView(headerBox)

        // ====== Content Body Container ======
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(8))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        // ====== 2. Compact Live Stats Dashboard (3 Clickable Cards) ======
        val statsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            }
        }

        fun makeStatCard(label: String, accentColor: Int, onClick: () -> Unit): Pair<LinearLayout, TextView> {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(8), dp(8), dp(8))
                background = roundedBg(ui.cardBg, 14, ui.cardStroke, 1)
                elevation = dp(1).toFloat()
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(4)
                    marginEnd = dp(4)
                }
                setOnClickListener { onClick() }
            }
            val valTv = TextView(this).apply {
                text = "0"
                setTextColor(accentColor)
                textSize = 17f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
            }
            val lblTv = TextView(this).apply {
                text = label
                setTextColor(ui.textMuted)
                textSize = 11f
                gravity = Gravity.CENTER
            }
            card.addView(valTv)
            card.addView(lblTv)
            return card to valTv
        }

        val (totalCard, totalTv) = makeStatCard("الإجمالي", ui.primary) {
            onlySavedMode = false
            onlyProtectedMode = false
            selectedDateFilter = "الكل"
            dateSpinner.setSelection(0)
            selectedIds.clear()
            updateQuickChipsStyle()
            refreshUI()
        }
        val (todayCard, todayTv) = makeStatCard("اليوم", ui.success) {
            onlySavedMode = false
            onlyProtectedMode = false
            selectedDateFilter = "اليوم"
            dateSpinner.setSelection(2)
            selectedIds.clear()
            updateQuickChipsStyle()
            refreshUI()
        }
        val (savedCard, savedTv) = makeStatCard("المفضلة ⭐", ui.gold) {
            onlySavedMode = !onlySavedMode
            selectedIds.clear()
            updateQuickChipsStyle()
            refreshUI()
        }
        statTotalVal = totalTv
        statTodayVal = todayTv
        statSavedVal = savedTv
        statsRow.addView(totalCard)
        statsRow.addView(todayCard)
        statsRow.addView(savedCard)

        // ====== 3. Primary Autopilot CTA Button ======
        btnAuto = TextView(this).apply {
            text = "▶   تشغيل الطيار الآلي"
            setTextColor(Color.WHITE)
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(12), dp(16), dp(12))
            elevation = dp(3).toFloat()
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
            setOnClickListener {
                val svc = WhatsAppAccessibilityService.instance
                if (svc == null) {
                    Toast.makeText(this@MainActivity, "فعّل صلاحية «راصد القروبات» أولاً", Toast.LENGTH_LONG).show()
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                } else {
                    if (WhatsAppAccessibilityService.isRunning) {
                        svc.stopAutopilot("⏹️ تم إيقاف الطيار الآلي")
                    } else {
                        showWhatsAppTargetDialog(svc)
                    }
                }
            }
        }
        updateAutoButtonText(WhatsAppAccessibilityService.isRunning)

        // ====== 4. Compact Safety Toggles Container ======
        val togglesRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = roundedBg(ui.cardBg, 12, ui.cardStroke, 1)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        }
        val cbTint = ColorStateList.valueOf(ui.primary)
        val swClear = CheckBox(this).apply {
            text = "حذف الدردشة فوراً"
            textSize = 12f
            setTextColor(ui.textSecondary)
            buttonTintList = cbTint
            isChecked = prefs().getBoolean("auto_clear_chat", false)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnCheckedChangeListener { _, checked -> prefs().edit().putBoolean("auto_clear_chat", checked).apply() }
        }
        val swDead = CheckBox(this).apply {
            text = "تنظيف المغلقة/المطرود"
            textSize = 12f
            setTextColor(ui.textSecondary)
            buttonTintList = cbTint
            isChecked = prefs().getBoolean("auto_clean_dead", false)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnCheckedChangeListener { _, checked -> prefs().edit().putBoolean("auto_clean_dead", checked).apply() }
        }
        togglesRow.addView(swClear)
        togglesRow.addView(swDead)

        // ====== 5. Rounded Search Box ======
        searchInput = EditText(this).apply {
            hint = "🔍 ابحث باسم القروب أو الرابط..."
            setTextColor(ui.textPrimary)
            setHintTextColor(ui.textMuted)
            textSize = 13.5f
            setSingleLine(true)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = roundedBg(ui.inputBg, 14, ui.inputStroke, 1)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
                    selectedIds.clear()
                    refreshUI()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }

        // ====== 6. Styled Filter Spinners ======
        val filterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        }
        fun wrapSpinner(sp: Spinner, marginEndDp: Int): FrameLayout {
            return FrameLayout(this).apply {
                background = roundedBg(ui.inputBg, 12, ui.inputStroke, 1)
                setPadding(dp(6), dp(2), dp(6), dp(2))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(marginEndDp)
                }
                addView(sp, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
            }
        }
        categorySpinner = Spinner(this)
        dateSpinner = Spinner(this)
        filterRow.addView(wrapSpinner(categorySpinner, 6))
        filterRow.addView(wrapSpinner(dateSpinner, 0))

        // ====== 7. Quick Filter Chips ======
        val quickRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        }
        fun makeChip(label: String, marginEndDp: Int, onClick: () -> Unit): TextView {
            return TextView(this).apply {
                text = label
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(8), dp(8), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(marginEndDp)
                }
                setOnClickListener { onClick() }
            }
        }
        btnSavedChip = makeChip("المفضلة ⭐", 6) {
            onlySavedMode = !onlySavedMode
            selectedIds.clear()
            updateQuickChipsStyle()
            refreshUI()
        }
        btnProtChip = makeChip("المحمية 🔒", 6) {
            onlyProtectedMode = !onlyProtectedMode
            selectedIds.clear()
            updateQuickChipsStyle()
            refreshUI()
        }
        btnSelectAllChip = makeChip("تحديد الكل", 0) {
            if (selectedIds.size == currentLinks.size && currentLinks.isNotEmpty()) selectedIds.clear()
            else {
                selectedIds.clear()
                selectedIds.addAll(currentLinks.map { it.id })
            }
            refreshUI()
        }
        quickRow.addView(btnSavedChip)
        quickRow.addView(btnProtChip)
        quickRow.addView(btnSelectAllChip)
        updateQuickChipsStyle()

        // ====== 8. Batch Actions Bar ======
        batchBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
            setPadding(dp(6), dp(6), dp(6), dp(6))
            background = roundedBg(ui.primarySoft, 12, ui.primary, 1)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        }
        fun batchBtn(t: String, textColor: Int, bgColor: Int, act: () -> Unit) = TextView(this).apply {
            text = t
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textColor)
            gravity = Gravity.CENTER
            setPadding(dp(4), dp(7), dp(4), dp(7))
            background = roundedBg(bgColor, 10)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(2)
                marginEnd = dp(2)
            }
            setOnClickListener { act() }
        }
        batchBar.addView(batchBtn("نسخ", Color.WHITE, ui.primary) {
            val chosen = currentLinks.filter { it.id in selectedIds }
            val urls = chosen.joinToString("\n") { it.url }
            copyText(urls)
            chosen.forEach { db.markCopied(it.id) }
            Toast.makeText(this, "✅ تم نسخ ${chosen.size} رابط", Toast.LENGTH_SHORT).show()
            selectedIds.clear(); refreshUI()
        })
        batchBar.addView(batchBtn("حفظ ⭐", ui.gold, ui.goldSoft) {
            val chosen = currentLinks.filter { it.id in selectedIds }
            chosen.forEach { db.setSaved(it.id, true) }
            selectedIds.clear()
            Toast.makeText(this, "⭐ تم حفظ ${chosen.size} رابط", Toast.LENGTH_SHORT).show()
            refreshUI()
        })
        batchBar.addView(batchBtn("نقل", ui.textPrimary, ui.cardBg) {
            showBatchMoveCategoryDialog()
        })
        batchBar.addView(batchBtn("مشاركة", ui.textPrimary, ui.cardBg) {
            val txt = currentLinks.filter { it.id in selectedIds }.joinToString("\n\n") { "${it.name}\n${it.url}" }
            shareText(txt, "روابط محددة - راصد الحذيفي")
        })
        batchBar.addView(batchBtn("حذف", ui.danger, ui.dangerSoft) {
            val chosenIds = currentLinks.filter { it.id in selectedIds }.map { it.id }
            var skipped = 0
            for (id in chosenIds) {
                if (!db.deleteLink(id, ignoreProtection = false)) skipped++
            }
            selectedIds.clear()
            if (skipped > 0) Toast.makeText(this, "🔒 تم تخطي $skipped رابط محمي", Toast.LENGTH_LONG).show()
            refreshUI()
        })

        // ====== 9. Active Filter Summary ======
        statsText = TextView(this).apply {
            textSize = 12f
            setTextColor(ui.textMuted)
            setPadding(dp(4), dp(2), dp(4), dp(6))
        }

        // ====== 10. Modern Card ListView ======
        linkAdapter = LinkAdapter()
        listView = ListView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            divider = ColorDrawable(Color.TRANSPARENT)
            dividerHeight = dp(10)
            clipToPadding = false
            setPadding(0, dp(2), 0, dp(8))
            adapter = linkAdapter
        }

        val copyright = TextView(this).apply {
            text = "© جميع الحقوق محفوظة — خالد الحذيفي"
            textSize = 11.5f
            setTextColor(ui.textMuted)
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, dp(2))
        }

        body.addView(statsRow)
        body.addView(btnAuto)
        body.addView(togglesRow)
        body.addView(searchInput)
        body.addView(filterRow)
        body.addView(quickRow)
        body.addView(batchBar)
        body.addView(statsText)
        body.addView(listView)
        body.addView(copyright)

        outerRoot.addView(body)
        setContentView(outerRoot)

        setupSpinners()
        DatabaseHelper.onDataChanged = { runOnUiThread { refreshUI() } }
        WhatsAppAccessibilityService.onStatusChanged = { running ->
            runOnUiThread { updateAutoButtonText(running) }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        DatabaseHelper.onDataChanged = null
        WhatsAppAccessibilityService.onStatusChanged = null
    }

    private fun updateAutoButtonText(running: Boolean) {
        if (running) {
            btnAuto.text = "⏹   إيقاف الطيار الآلي"
            btnAuto.background = gradientBg(Color.parseColor("#B91C1C"), Color.parseColor("#EF4444"), 16)
        } else {
            btnAuto.text = "▶   تشغيل الطيار الآلي"
            btnAuto.background = gradientBg(ui.headerStart, ui.headerEnd, 16)
        }
    }

    private fun updateQuickChipsStyle() {
        btnSavedChip.text = if (onlySavedMode) "⭐ المفضلة (مفعّل)" else "المفضلة ⭐"
        btnSavedChip.setTextColor(if (onlySavedMode) Color.WHITE else ui.textSecondary)
        btnSavedChip.background = if (onlySavedMode) roundedBg(ui.primary, 12) else roundedBg(ui.chipBg, 12, ui.chipStroke, 1)

        btnProtChip.text = if (onlyProtectedMode) "🔒 المحمية (مفعّل)" else "المحمية 🔒"
        btnProtChip.setTextColor(if (onlyProtectedMode) Color.WHITE else ui.textSecondary)
        btnProtChip.background = if (onlyProtectedMode) roundedBg(ui.primary, 12) else roundedBg(ui.chipBg, 12, ui.chipStroke, 1)

        val allSelected = selectedIds.size == currentLinks.size && currentLinks.isNotEmpty()
        btnSelectAllChip.text = if (allSelected) "إلغاء التحديد" else "تحديد الكل"
        btnSelectAllChip.setTextColor(if (allSelected) Color.WHITE else ui.textSecondary)
        btnSelectAllChip.background = if (allSelected) roundedBg(ui.primaryDark, 12) else roundedBg(ui.chipBg, 12, ui.chipStroke, 1)
    }

    private fun showWhatsAppTargetDialog(svc: WhatsAppAccessibilityService) {
        val choices = arrayOf(
            "🤖 الاثنان معاً (ماسنجر ثم الأعمال تلقائياً)",
            "💬 واتساب ماسنجر فقط",
            "💼 واتساب الأعمال فقط"
        )
        AlertDialog.Builder(this)
            .setTitle("اختر تطبيق واتساب للفحص")
            .setItems(choices) { _, which ->
                when (which) {
                    0 -> svc.startAutopilot(
                        listOf(
                            WhatsAppAccessibilityService.PKG_MESSENGER,
                            WhatsAppAccessibilityService.PKG_BUSINESS
                        )
                    )
                    1 -> svc.startAutopilot(listOf(WhatsAppAccessibilityService.PKG_MESSENGER))
                    2 -> svc.startAutopilot(listOf(WhatsAppAccessibilityService.PKG_BUSINESS))
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    override fun onResume() {
        super.onResume()
        updateAutoButtonText(WhatsAppAccessibilityService.isRunning)
        SmartEngine.retryPendingNames(db)
        refreshUI()
    }

    private fun setupSpinners() {
        val cats = mutableListOf("الكل").apply { addAll(db.getCategoriesMap().keys) }
        categorySpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, cats)
        categorySpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                (v as? TextView)?.setTextColor(ui.textPrimary)
                if (selectedCategory != cats[pos]) {
                    selectedCategory = cats[pos]
                    selectedIds.clear()
                }
                refreshUI()
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        val dates = listOf("الكل", "آخر جولة", "اليوم", "أمس", "آخر 7 أيام")
        dateSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, dates)
        dateSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                (v as? TextView)?.setTextColor(ui.textPrimary)
                if (selectedDateFilter != dates[pos]) {
                    selectedDateFilter = dates[pos]
                    selectedIds.clear()
                }
                refreshUI()
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
    }

    private fun refreshUI() {
        val lastRun = prefs().getLong("last_run_id", 0)
        currentLinks = db.getLinks(selectedCategory, searchInput.text.toString(), onlySavedMode, onlyProtectedMode, selectedDateFilter, lastRun)
        val visibleIds = currentLinks.map { it.id }.toHashSet()
        selectedIds.retainAll(visibleIds)

        // تحديث لوحة الإحصائيات الحية
        val allCount = db.getLinks("الكل", "", false, false, "الكل", lastRun).size
        val todayCount = db.getLinks("الكل", "", false, false, "اليوم", lastRun).size
        val savedCount = db.getLinks("الكل", "", true, false, "الكل", lastRun).size
        statTotalVal.text = allCount.toString()
        statTodayVal.text = todayCount.toString()
        statSavedVal.text = savedCount.toString()

        statsText.text = "المعروض: ${currentLinks.size} رابط  •  القسم: $selectedCategory  •  التاريخ: $selectedDateFilter"
        batchBar.visibility = if (selectedIds.isNotEmpty()) View.VISIBLE else View.GONE
        val alertsCount = db.getActiveAlerts().size
        alertBtn.text = if (alertsCount > 0) "🔔 $alertsCount" else "🔔"
        updateQuickChipsStyle()
        linkAdapter.notifyDataSetChanged()
    }

    private fun showAlertsDialog() {
        val alerts = db.getActiveAlerts()
        val msg = if (alerts.isEmpty()) "لا توجد تنبيهات أو مهام معلقة حالياً."
        else alerts.joinToString("\n\n") { "• ${it.title}\n${it.details}" }

        AlertDialog.Builder(this)
            .setTitle("مركز التنبيهات والمهام المعلقة 🔔")
            .setMessage(msg)
            .setPositiveButton("إعادة جلب الأسماء المعلقة") { _, _ ->
                SmartEngine.retryPendingNames(db)
                Toast.makeText(this, "جاري إعادة جلب الأسماء...", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("مسح التنبيهات") { _, _ -> db.clearAlerts() }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun showThemeDialog() {
        val modes = arrayOf("تلقائي حسب النظام 📱", "الوضع النهاري (أزرق ملكي فاتح) ☀️", "الوضع الليلي (أزرق ملكي داكن) 🌙")
        val values = intArrayOf(
            AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM,
            AppCompatDelegate.MODE_NIGHT_NO,
            AppCompatDelegate.MODE_NIGHT_YES
        )
        val cur = prefs().getInt("theme_mode", AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        val checkedIdx = values.indexOf(cur).let { if (it >= 0) it else 0 }
        AlertDialog.Builder(this)
            .setTitle("مظهر التطبيق (الثيم الأزرق الملكي)")
            .setSingleChoiceItems(modes, checkedIdx) { d, w ->
                prefs().edit().putInt("theme_mode", values[w]).apply()
                AppCompatDelegate.setDefaultNightMode(values[w])
                d.dismiss()
            }.show()
    }

    private fun showToolsMenu() {
        val options = arrayOf(
            "🎨 مظهر التطبيق (نهاري / ليلي / تلقائي)",
            "⚡ مستوى سرعة الطيار الآلي",
            "⏳ مدة حذف القروبات المغلقة (أسبوع / أسبوعين)",
            "🚫 إدارة القائمة السوداء",
            "➕ إضافة/تعديل قسم وكلمات مفتاحية",
            "🔔 تفعيل رصد الخلفية (الإشعارات)",
            "🤖 تفعيل صلاحية الطيار الآلي (إمكانية الوصول)",
            "📄 حفظ روابط القسم الحالي كملف (.txt)",
            "📤 مشاركة روابط القسم الحالي كنص",
            "📥 استيراد ملف دردشة (.txt)",
            "💾 حفظ نسخة احتياطية كاملة (.json)",
            "♻️ استرجاع نسخة احتياطية (.json)"
        )
        AlertDialog.Builder(this)
            .setTitle("إدارة راصد القروبات — الحذيفي")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showThemeDialog()
                    1 -> showSpeedDialog()
                    2 -> showClosedDaysDialog()
                    3 -> showBlacklistDialog()
                    4 -> showAddCategoryDialog()
                    5 -> startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    6 -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    7 -> {
                        if (currentLinks.isEmpty()) {
                            Toast.makeText(this, "لا توجد روابط للتصدير", Toast.LENGTH_SHORT).show()
                        } else {
                            saveCategoryTxtLauncher.launch("rased_${fileDateFmt.format(Date())}.txt")
                        }
                    }
                    8 -> shareText(currentLinks.joinToString("\n\n") { "${it.name}\n${it.url}" }, "روابط $selectedCategory")
                    9 -> importTxtLauncher.launch("text/*")
                    10 -> saveBackupJsonLauncher.launch("rased_backup_${fileDateFmt.format(Date())}.json")
                    11 -> restoreBackupLauncher.launch("*/*")
                }
            }.show()
    }

    private fun showSpeedDialog() {
        val levels = arrayOf("فائق (أسرع ما يمكن)", "متوازن (موصى به)", "هادئ (للأجهزة البطيئة)")
        AlertDialog.Builder(this)
            .setTitle("اختر سرعة الطيار الآلي")
            .setSingleChoiceItems(levels, prefs().getInt("speed_level", 1)) { d, w ->
                prefs().edit().putInt("speed_level", w).apply()
                d.dismiss()
            }.show()
    }

    private fun showClosedDaysDialog() {
        val opts = arrayOf("بعد أسبوع واحد (7 أيام)", "بعد أسبوعين (14 يوماً)")
        val cur = if (prefs().getInt("closed_days_limit", 7) == 14) 1 else 0
        AlertDialog.Builder(this)
            .setTitle("مدة تنظيف القروبات المغلقة للمشرفين")
            .setSingleChoiceItems(opts, cur) { d, w ->
                prefs().edit().putInt("closed_days_limit", if (w == 1) 14 else 7).apply()
                d.dismiss()
            }.show()
    }

    private fun showBlacklistDialog() {
        val words = db.getBlacklist()
        val input = EditText(this).apply { hint = "أضف كلمة جديدة للاستبعاد..." }
        AlertDialog.Builder(this)
            .setTitle("القائمة السوداء (${words.size} كلمة)")
            .setMessage(words.joinToString(" ، "))
            .setView(input)
            .setPositiveButton("إضافة") { _, _ ->
                db.addBlacklistWord(input.text.toString())
                Toast.makeText(this, "✅ تمت الإضافة للقائمة السوداء", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("حذف كلمة") { _, _ ->
                db.removeBlacklistWord(input.text.toString().trim())
                Toast.makeText(this, "تم الحذف إن وُجدت", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun showAddCategoryDialog() {
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 20, 40, 10) }
        val nameIn = EditText(this).apply { hint = "اسم القسم" }
        val kwIn = EditText(this).apply { hint = "كلمات مفتاحية مفصولة بفاصلة" }
        layout.addView(nameIn); layout.addView(kwIn)
        AlertDialog.Builder(this)
            .setTitle("إضافة أو تعديل قسم")
            .setView(layout)
            .setPositiveButton("حفظ") { _, _ ->
                if (nameIn.text.isNotBlank()) {
                    db.saveCategory(nameIn.text.toString(), kwIn.text.toString())
                    setupSpinners()
                }
            }.setNegativeButton("إلغاء", null).show()
    }

    private fun showMoveCategoryDialog(link: GroupLink) {
        val cats = db.getCategoriesMap().keys.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("نقل إلى قسم:")
            .setItems(cats) { _, w -> db.updateCategory(link.id, cats[w]) }.show()
    }

    private fun showBatchMoveCategoryDialog() {
        val cats = db.getCategoriesMap().keys.toTypedArray()
        val ids = currentLinks.filter { it.id in selectedIds }.map { it.id }
        if (ids.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle("نقل ${ids.size} رابط إلى قسم:")
            .setItems(cats) { _, w ->
                ids.forEach { db.updateCategory(it, cats[w]) }
                selectedIds.clear()
                Toast.makeText(this, "✅ تم نقل ${ids.size} رابط إلى ${cats[w]}", Toast.LENGTH_SHORT).show()
                refreshUI()
            }.show()
    }

    private fun shareText(content: String, subject: String) {
        if (content.isBlank()) {
            Toast.makeText(this, "لا يوجد محتوى للمشاركة", Toast.LENGTH_SHORT).show()
            return
        }
        val safeContent = if (content.length > 80_000) {
            Toast.makeText(this, "⚠️ المحتوى طويل جداً؛ يُفضل استخدام خيار «حفظ كملف» من قائمة الإدارة", Toast.LENGTH_LONG).show()
            content.take(80_000)
        } else content
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, safeContent)
        }, subject))
    }

    private fun copyText(text: String) {
        (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
            .setPrimaryClip(ClipData.newPlainText("Group Links", text))
    }

    inner class LinkAdapter : BaseAdapter() {
        override fun getCount() = currentLinks.size
        override fun getItem(p: Int) = currentLinks[p]
        override fun getItemId(p: Int) = currentLinks[p].id

        override fun getView(pos: Int, cv: View?, parent: ViewGroup?): View {
            val item = currentLinks[pos]
            val isNew = (System.currentTimeMillis() - item.timestamp) < 24L * 60 * 60 * 1000
            val isSelected = item.id in selectedIds

            val card = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                elevation = dp(2).toFloat()
                background = roundedBg(
                    fillColor = if (isSelected) ui.primarySoft else ui.cardBg,
                    radiusDp = 16,
                    strokeColor = if (isSelected) ui.primary else ui.cardStroke,
                    strokeDp = if (isSelected) 2 else 1
                )
            }

            // Header Row: Checkbox + Group Name + Status Badges
            val header = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val cb = CheckBox(this@MainActivity).apply {
                isChecked = isSelected
                buttonTintList = ColorStateList.valueOf(ui.primary)
                setOnCheckedChangeListener { _, checked ->
                    if (checked) selectedIds.add(item.id) else selectedIds.remove(item.id)
                    batchBar.visibility = if (selectedIds.isNotEmpty()) View.VISIBLE else View.GONE
                    updateQuickChipsStyle()
                }
            }
            val badges = buildString {
                if (isNew) append(" 🆕")
                if (item.isCopied) append(" ✅")
                if (item.isProtected) append(" 🔒")
            }
            val titleTv = TextView(this@MainActivity).apply {
                text = "${item.name}$badges"
                setTextColor(ui.textPrimary)
                textSize = 14.5f
                typeface = Typeface.DEFAULT_BOLD
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            header.addView(cb)
            header.addView(titleTv)

            // Meta Row: Category Pill + Timestamp
            val metaRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(4), dp(4), dp(4))
            }
            val catBadge = TextView(this@MainActivity).apply {
                text = item.category
                setTextColor(ui.primary)
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(9), dp(3), dp(9), dp(3))
                background = roundedBg(ui.primarySoft, 10)
            }
            val dateTv = TextView(this@MainActivity).apply {
                text = "  •  ${dateFmt.format(Date(item.timestamp))}"
                setTextColor(ui.textMuted)
                textSize = 11f
            }
            metaRow.addView(catBadge)
            metaRow.addView(dateTv)

            // URL Preview
            val urlTv = TextView(this@MainActivity).apply {
                text = item.url
                setTextColor(ui.accent)
                textSize = 11.5f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(4), dp(2), dp(4), dp(10))
            }

            // Styled Action Pills Row
            val actions = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            fun pillBtn(lbl: String, textColor: Int, bgColor: Int, fn: () -> Unit) = TextView(this@MainActivity).apply {
                text = lbl
                setTextColor(textColor)
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(7), dp(4), dp(7))
                background = roundedBg(bgColor, 10)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(2)
                    marginEnd = dp(2)
                }
                setOnClickListener { fn() }
            }

            actions.addView(pillBtn("فتح", Color.WHITE, ui.primary) {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(item.url)))
            })
            actions.addView(pillBtn("نسخ", ui.primary, ui.primarySoft) {
                copyText(item.url)
                db.markCopied(item.id)
                Toast.makeText(this@MainActivity, "✅ تم نسخ الرابط", Toast.LENGTH_SHORT).show()
            })
            actions.addView(pillBtn(
                if (item.isSaved) "⭐" else "مفضلة",
                if (item.isSaved) ui.gold else ui.textSecondary,
                if (item.isSaved) ui.goldSoft else ui.bg
            ) { db.toggleSaved(item.id, item.isSaved) })
            actions.addView(pillBtn(
                if (item.isProtected) "🔒" else "حماية",
                if (item.isProtected) ui.success else ui.textSecondary,
                if (item.isProtected) ui.successSoft else ui.bg
            ) { db.toggleProtected(item.id, item.isProtected) })
            actions.addView(pillBtn("نقل", ui.textSecondary, ui.bg) {
                showMoveCategoryDialog(item)
            })
            actions.addView(pillBtn("حذف", ui.danger, ui.dangerSoft) {
                if (!db.deleteLink(item.id, ignoreProtection = false)) {
                    Toast.makeText(this@MainActivity, "🔒 الرابط محمي! أزل الحماية أولاً لحذفه.", Toast.LENGTH_SHORT).show()
                }
            })

            card.addView(header)
            card.addView(metaRow)
            card.addView(urlTv)
            card.addView(actions)
            return card
        }
    }
}
