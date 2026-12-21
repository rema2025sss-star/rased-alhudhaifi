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
import android.os.Build
import android.os.Bundle
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import android.content.pm.PackageManager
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
    private lateinit var btnRecChip: TextView
    private lateinit var btnSavedChip: TextView
    private lateinit var btnProtChip: TextView
    private lateinit var btnSelectAllChip: TextView

    private lateinit var statTotalVal: TextView
    private lateinit var statValidVal: TextView
    private lateinit var statExpiredVal: TextView
    private lateinit var statSavedVal: TextView

    private var selectedCategory = "الكل"
    private var selectedDateFilter = "الكل"
    private var selectedStatusFilter = "الكل"
    private var onlyRecommendedMode = false
    private var onlySavedMode = false
    private var onlyProtectedMode = false
    private var hideOpenedMode = false
    private var lastPromptedClipText = ""
    private var currentLinks = listOf<GroupLink>()
    private val selectedIds = HashSet<Long>()
    private val dateFmt = SimpleDateFormat("yyyy/MM/dd hh:mm a", Locale("ar"))
    private val fileDateFmt = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US)

    private val importTxtLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri ?: return@registerForActivityResult
        try {
            val text = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: return@registerForActivityResult
            val added = SmartEngine.processChatExportText(db, text, saudiOnly = prefs().getBoolean("saudi_only_filter", true), whitelistEnabled = prefs().getBoolean("whitelist_enabled", false))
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

    private val saveCsvLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        uri ?: return@registerForActivityResult
        try {
            val csv = SmartEngine.buildCsvContent(currentLinks) { ts -> dateFmt.format(Date(ts)) }
            contentResolver.openOutputStream(uri)?.use { out ->
                out.write(csv.toByteArray(Charsets.UTF_8))
            }
            Toast.makeText(this, "📊 تم تصدير ${currentLinks.size} رابط إلى ملف Excel/CSV", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "❌ فشل تصدير ملف CSV: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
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
        val catsInit = db.getCategoriesMap()
        if (!prefs().getBoolean("extended_blacklist_v304_synced", false)) {
            db.syncExtendedDefaultBlacklist()
            prefs().edit().putBoolean("extended_blacklist_v304_synced", true).apply()
        }
        db.fixEncodedNamesAndRecategorize(
            decoder = { SmartEngine.decodeHtmlEntities(it) },
            categorizer = { name, type -> SmartEngine.detectCategoryByLinkName(name, catsInit, type) }
        )
        db.purgeBlacklistedLinks { name, bl -> SmartEngine.isBlacklisted(name, bl) }
        RasedHelpers.initInterestNotifier(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 101)
            }
        }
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
            text = "الإصدار 3.0.6 • درع استقرار شامل + تشخيص تلقائي"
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
            onlyRecommendedMode = false
            selectedStatusFilter = "الكل"
            selectedDateFilter = "الكل"
            dateSpinner.setSelection(0)
            selectedIds.clear()
            updateQuickChipsStyle()
            refreshUI()
        }
        val (validCard, validTv) = makeStatCard("شغّال ✅", ui.success) {
            selectedStatusFilter = if (selectedStatusFilter == "VALID") "الكل" else "VALID"
            selectedIds.clear()
            updateQuickChipsStyle()
            refreshUI()
        }
        val (expiredCard, expiredTv) = makeStatCard("منتهي ❌", ui.danger) {
            selectedStatusFilter = if (selectedStatusFilter == "EXPIRED") "الكل" else "EXPIRED"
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
        statValidVal = validTv
        statExpiredVal = expiredTv
        statSavedVal = savedTv
        statsRow.addView(totalCard)
        statsRow.addView(validCard)
        statsRow.addView(expiredCard)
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
        btnRecChip = makeChip("🔥 يهمك", 5) {
            onlyRecommendedMode = !onlyRecommendedMode
            selectedIds.clear()
            updateQuickChipsStyle()
            refreshUI()
        }
        btnSavedChip = makeChip("المفضلة ⭐", 5) {
            onlySavedMode = !onlySavedMode
            selectedIds.clear()
            updateQuickChipsStyle()
            refreshUI()
        }
        btnProtChip = makeChip("المحمية 🔒", 5) {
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
        quickRow.addView(btnRecChip)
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
            if (chosen.isEmpty()) return@batchBtn
            val opts = arrayOf("🔗 روابط صافية فقط (${chosen.size})", "📝 منسّق (الاسم + الرابط)")
            AlertDialog.Builder(this)
                .setTitle("طريقة النسخ الجماعي")
                .setItems(opts) { _, w ->
                    val content = if (w == 0) chosen.joinToString("\n") { it.url }
                    else chosen.joinToString("\n\n") { "${it.name}\n${it.url}" }
                    copyText(content)
                    chosen.forEach { db.markCopied(it.id) }
                    Toast.makeText(this, "✅ تم نسخ ${chosen.size} رابط", Toast.LENGTH_SHORT).show()
                    selectedIds.clear(); refreshUI()
                }.show()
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
        btnRecChip.text = if (onlyRecommendedMode) "🔥 يهمك ✓" else "🔥 يهمك"
        btnRecChip.setTextColor(if (onlyRecommendedMode) Color.WHITE else ui.gold)
        btnRecChip.background = if (onlyRecommendedMode) roundedBg(ui.gold, 12) else roundedBg(ui.chipBg, 12, ui.chipStroke, 1)

        btnSavedChip.text = if (onlySavedMode) "⭐ المفضلة ✓" else "المفضلة ⭐"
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
        SmartEngine.retryPendingNames(db, prefs().getBoolean("whitelist_enabled", false))
        refreshUI()
        showLastCrashIfAny()
    }

    private fun showLastCrashIfAny() {
        val crash = prefs().getString("last_crash_log", "") ?: ""
        if (crash.isBlank()) return
        prefs().edit().remove("last_crash_log").apply()
        AlertDialog.Builder(this)
            .setTitle("⚠️ تقرير آخر توقف مفاجئ")
            .setMessage(crash.take(900))
            .setPositiveButton("نسخ التقرير") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("rased_crash", crash))
                Toast.makeText(this, "✅ تم نسخ التقرير — أرسله لي لإصلاحه فوراً", Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || WhatsAppAccessibilityService.isRunning) return
        checkClipboardForWhatsAppLink()
    }

    private fun checkClipboardForWhatsAppLink() {
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.trim() ?: return
            if (clip.isBlank() || clip == lastPromptedClipText) return
            if (!SmartEngine.containsWhatsAppLink(clip)) return
            val code = SmartEngine.extractInviteCode(clip)
            if (code.isNotEmpty() && db.getLinks().any { it.inviteCode == code }) {
                lastPromptedClipText = clip
                return
            }
            lastPromptedClipText = clip
            AlertDialog.Builder(this)
                .setTitle("📋 تم اكتشاف رابط واتساب في الحافظة")
                .setMessage("هل تريد إضافته إلى راصد القروبات وجلب اسمه وتصنيفه تلقائياً؟")
                .setPositiveButton("إضافة الآن") { _, _ ->
                    val added = SmartEngine.processMessageBlock(
                        db = db,
                        blockText = clip,
                        runId = System.currentTimeMillis(),
                        saudiOnly = false,
                        sourceGroup = "الحافظة اليدوية",
                        whitelistEnabled = prefs().getBoolean("whitelist_enabled", false)
                    )
                    if (added > 0) {
                        Toast.makeText(this, "✅ تمت إضافة $added رابط من الحافظة", Toast.LENGTH_SHORT).show()
                        refreshUI()
                    } else {
                        Toast.makeText(this, "الرابط موجود مسبقاً في قائمتك", Toast.LENGTH_SHORT).show()
                    }
                }
                .setNegativeButton("تجاهل", null)
                .show()
        } catch (_: Exception) {}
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
        currentLinks = db.getLinks(
            category = selectedCategory,
            query = searchInput.text.toString(),
            onlySaved = onlySavedMode,
            onlyProtected = onlyProtectedMode,
            dateFilter = selectedDateFilter,
            lastRunId = lastRun,
            statusFilter = selectedStatusFilter,
            onlyRecommended = onlyRecommendedMode,
            hideOpened = hideOpenedMode
        )
        val visibleIds = currentLinks.map { it.id }.toHashSet()
        selectedIds.retainAll(visibleIds)

        val allLinks = db.getLinks()
        statTotalVal.text = allLinks.size.toString()
        statValidVal.text = allLinks.count { it.status == "VALID" }.toString()
        statExpiredVal.text = allLinks.count { it.status == "EXPIRED" }.toString()
        statSavedVal.text = allLinks.count { it.isSaved }.toString()

        val statusTxt = when (selectedStatusFilter) {
            "VALID" -> " • شغّال ✅"
            "EXPIRED" -> " • منتهي ❌"
            else -> ""
        }
        statsText.text = "المعروض: ${currentLinks.size} رابط  •  القسم: $selectedCategory  •  التاريخ: $selectedDateFilter$statusTxt"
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
                SmartEngine.retryPendingNames(db, prefs().getBoolean("whitelist_enabled", false))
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
        val saudiEnabled = prefs().getBoolean("saudi_only_filter", true)
        val saudiLabel = if (saudiEnabled) "🇸🇦 فلتر الأرقام السعودية (+966): مفعّل ✅" else "🌍 فلتر الأرقام السعودية (+966): متوقف (الكل)"
        val joinPref = prefs().getInt("join_whatsapp_mode", 0)
        val joinLabel = when (joinPref) {
            1 -> "📲 الانضمام للقروبات: واتساب ماسنجر 💬"
            2 -> "📲 الانضمام للقروبات: واتساب الأعمال 💼"
            else -> "📲 الانضمام للقروبات: اسألني في كل مرة ❓"
        }
        val wlEnabled = prefs().getBoolean("whitelist_enabled", false)
        val wlLabel = if (wlEnabled) "✅ القائمة البيضاء: مفعّلة (إدارة)" else "📝 القائمة البيضاء: متوقفة (إدارة)"
        val hideOpenedLabel = if (hideOpenedMode) "👁️ إخفاء الروابط المفتوحة: مفعّل ✅" else "👁️ إخفاء الروابط المفتوحة: متوقف"
        val options = arrayOf(
            "📊 تصدير القائمة الحالية إلى Excel (.csv)",
            "🏆 أفضل القروبات المصدرية (Top Sources)",
            "📜 سجل الجولات السابقة (Run History)",
            hideOpenedLabel,
            "🔍 فحص صلاحية الروابط الآن (شغّال/منتهي)",
            "🧹 حذف جميع الروابط المنتهية (❌)",
            "🔄 إعادة تصنيف كل الروابط (حسب اسم الرابط)",
            "🧬 حذف القروبات المكررة بالاسم",
            "🙈 إدارة القروبات المستثناة (Ignore List)",
            wlLabel,
            "🚫 إدارة القائمة السوداء",
            "➕ إضافة/تعديل قسم وكلمات مفتاحية",
            "🎨 مظهر التطبيق (نهاري / ليلي / تلقائي)",
            joinLabel,
            saudiLabel,
            "⚡ مستوى سرعة الطيار الآلي",
            "⏳ مدة حذف القروبات المغلقة (أسبوع / أسبوعين)",
            "🔔 تفعيل رصد الخلفية (الإشعارات)",
            "🤖 تفعيل صلاحية الطيار الآلي (إمكانية الوصول)",
            "📄 حفظ روابط القسم الحالي كملف (.txt)",
            "📤 مشاركة روابط القسم الحالي كنص",
            "📥 استيراد ملف دردشة (.txt)",
            "💾 حفظ نسخة احتياطية كاملة (.json)",
            "♻️ استرجاع نسخة احتياطية (.json)",
            "🧹 تنظيف فوري بالقائمة السوداء"
        )
        AlertDialog.Builder(this)
            .setTitle("إدارة راصد القروبات — الحذيفي v3.0")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        if (currentLinks.isEmpty()) Toast.makeText(this, "لا توجد روابط للتصدير", Toast.LENGTH_SHORT).show()
                        else saveCsvLauncher.launch("rased_${fileDateFmt.format(Date())}.csv")
                    }
                    1 -> showTopSourcesDialog()
                    2 -> showRunHistoryDialog()
                    3 -> {
                        hideOpenedMode = !hideOpenedMode
                        refreshUI()
                    }
                    4 -> {
                        Toast.makeText(this, "🔍 بدأ فحص صلاحية الروابط في الخلفية بهدوء...", Toast.LENGTH_SHORT).show()
                        SmartEngine.validateStaleOrPendingLinks(
                            db,
                            whitelistEnabled = prefs().getBoolean("whitelist_enabled", false),
                            olderThanDays = 7
                        ) { checked, valid, expired ->
                            runOnUiThread {
                                Toast.makeText(
                                    this,
                                    "✅ اكتمل الفحص ($checked رابط): شغّال $valid | منتهي $expired",
                                    Toast.LENGTH_LONG
                                ).show()
                                refreshUI()
                            }
                        }
                    }
                    5 -> {
                        val removed = db.deleteExpiredLinks()
                        Toast.makeText(this, "🧹 تم حذف $removed رابط منتهي (مع الحفاظ على المحمية)", Toast.LENGTH_LONG).show()
                        refreshUI()
                    }
                    6 -> {
                        val cats = db.getCategoriesMap()
                        val updated = db.recategorizeAllLinks { name, type ->
                            SmartEngine.detectCategoryByLinkName(name, cats, type)
                        }
                        Toast.makeText(this, "🔄 تم إعادة تصنيف $updated رابط حسب اسمه الحقيقي", Toast.LENGTH_LONG).show()
                        refreshUI()
                    }
                    7 -> {
                        val removed = db.deleteDuplicatesByName { SmartEngine.normalizeArabic(it) }
                        Toast.makeText(this, "🧬 تم حذف $removed قروب مكرر بالاسم", Toast.LENGTH_LONG).show()
                        refreshUI()
                    }
                    8 -> showIgnoredGroupsDialog()
                    9 -> showWhitelistDialog()
                    10 -> showBlacklistDialog()
                    11 -> showAddCategoryDialog()
                    12 -> showThemeDialog()
                    13 -> showJoinAppSettingDialog()
                    14 -> {
                        val nextState = !saudiEnabled
                        prefs().edit().putBoolean("saudi_only_filter", nextState).apply()
                        Toast.makeText(
                            this,
                            if (nextState) "🇸🇦 تم تفعيل فلتر الأرقام السعودية (+966)" else "🌍 تم تعطيل الفلتر — سيلتقط جميع الروابط",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    15 -> showSpeedDialog()
                    16 -> showClosedDaysDialog()
                    17 -> startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    18 -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    19 -> {
                        if (currentLinks.isEmpty()) Toast.makeText(this, "لا توجد روابط للتصدير", Toast.LENGTH_SHORT).show()
                        else saveCategoryTxtLauncher.launch("rased_${fileDateFmt.format(Date())}.txt")
                    }
                    20 -> shareText(currentLinks.joinToString("\n\n") { "${it.name}\n${it.url}" }, "روابط $selectedCategory")
                    21 -> importTxtLauncher.launch("text/*")
                    22 -> saveBackupJsonLauncher.launch("rased_backup_${fileDateFmt.format(Date())}.json")
                    23 -> restoreBackupLauncher.launch("*/*")
                    24 -> {
                        val removed = db.purgeBlacklistedLinks { name, bl -> SmartEngine.isBlacklisted(name, bl) }
                        if (removed > 0) {
                            Toast.makeText(this, "🧹 تم حذف $removed رابط مطابق للقائمة السوداء", Toast.LENGTH_LONG).show()
                            refreshUI()
                        } else {
                            Toast.makeText(this, "✅ قائمتك نظيفة — لا توجد روابط مطابقة للقائمة السوداء", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }.show()
    }

    private fun showSpeedDialog() {
        val levels = arrayOf(
            "فائق (أسرع ما يمكن)",
            "متوازن",
            "هادئ (للأجهزة البطيئة)",
            "🤖 تلقائي ذكي (موصى به — يتكيّف مع الوضع)"
        )
        AlertDialog.Builder(this)
            .setTitle("اختر سرعة الطيار الآلي")
            .setSingleChoiceItems(levels, prefs().getInt("speed_level", 3)) { d, w ->
                prefs().edit().putInt("speed_level", w).apply()
                val msg = if (w == 3) "🤖 تم تفعيل السرعة التلقائية الذكية" else "✅ تم تحديث مستوى السرعة"
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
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
                val w = input.text.toString().trim()
                if (w.isNotEmpty()) {
                    db.addBlacklistWord(w)
                    val removed = db.purgeBlacklistedLinks { name, bl -> SmartEngine.isBlacklisted(name, bl) }
                    val msg = if (removed > 0) "✅ تمت الإضافة وحذف $removed رابط مطابق فوراً" else "✅ تمت الإضافة للقائمة السوداء"
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                    if (removed > 0) refreshUI()
                }
            }
            .setNeutralButton("حذف كلمة") { _, _ ->
                db.removeBlacklistWord(input.text.toString().trim())
                Toast.makeText(this, "تم الحذف إن وُجدت", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun showTopSourcesDialog() {
        val sources = db.getTopSources(20)
        val msg = if (sources.isEmpty()) "لا توجد بيانات مصادر كافية بعد."
        else sources.mapIndexed { idx, s ->
            "${idx + 1}. ${s.sourceGroup}\n   الإجمالي: ${s.totalLinks} | شغّال: ${s.validLinks} ✅ | يهمك: ${s.highInterestLinks} 🔥"
        }.joinToString("\n\n")
        AlertDialog.Builder(this)
            .setTitle("🏆 أفضل القروبات المصدرية")
            .setMessage(msg)
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun showRunHistoryDialog() {
        val runs = db.getRunHistory(20)
        val msg = if (runs.isEmpty()) "لم تُسجّل أي جولة مكتملة بعد."
        else runs.joinToString("\n\n") { r ->
            val durSec = ((r.endedAt - r.startedAt) / 1000L).coerceAtLeast(1L)
            "📅 ${dateFmt.format(Date(r.startedAt))}\nقروبات: ${r.groupsScanned} | روابط جديدة: ${r.linksFound} | المدة: ${durSec}ث\n${r.summary}"
        }
        AlertDialog.Builder(this)
            .setTitle("📜 سجل الجولات السابقة")
            .setMessage(msg)
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun showNoteDialog(link: GroupLink) {
        val input = EditText(this).apply {
            hint = "اكتب ملاحظة سريعة (مثلاً: قروب نشط للنشر)..."
            setText(link.note)
        }
        AlertDialog.Builder(this)
            .setTitle("📝 ملاحظة على القروب")
            .setView(input)
            .setPositiveButton("حفظ") { _, _ ->
                db.updateNote(link.id, input.text.toString())
                Toast.makeText(this, "✅ تم حفظ الملاحظة", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("مسح") { _, _ -> db.updateNote(link.id, "") }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun showIgnoredGroupsDialog() {
        val groups = db.getIgnoredGroups()
        val input = EditText(this).apply { hint = "اكتب اسم القروب لاستثنائه من الطيار الآلي..." }
        val msg = if (groups.isEmpty()) "لا توجد قروبات مستثناة حالياً." else groups.joinToString("\n• ", prefix = "• ")
        AlertDialog.Builder(this)
            .setTitle("القروبات المستثناة (${groups.size})")
            .setMessage(msg)
            .setView(input)
            .setPositiveButton("إضافة") { _, _ ->
                if (input.text.isNotBlank()) {
                    db.addIgnoredGroup(input.text.toString())
                    Toast.makeText(this, "🙈 تمت إضافة القروب للقائمة المستثناة", Toast.LENGTH_SHORT).show()
                }
            }
            .setNeutralButton("إزالة") { _, _ ->
                if (input.text.isNotBlank()) {
                    db.removeIgnoredGroup(input.text.toString())
                    Toast.makeText(this, "تمت إزالة القروب إن وُجد", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun showWhitelistDialog() {
        val words = db.getWhitelist()
        val enabled = prefs().getBoolean("whitelist_enabled", false)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(6))
        }
        val toggle = CheckBox(this).apply {
            text = "تفعيل القائمة البيضاء (حصر الالتقاط في هذه الكلمات فقط)"
            isChecked = enabled
            setOnCheckedChangeListener { _, checked ->
                prefs().edit().putBoolean("whitelist_enabled", checked).apply()
            }
        }
        val input = EditText(this).apply { hint = "أضف كلمة مستهدفة (مثل: فساتين، تسويق)..." }
        layout.addView(toggle)
        layout.addView(input)
        AlertDialog.Builder(this)
            .setTitle("القائمة البيضاء (${words.size} كلمة)")
            .setMessage(if (words.isEmpty()) "لا توجد كلمات بعد." else words.joinToString(" ، "))
            .setView(layout)
            .setPositiveButton("إضافة كلمة") { _, _ ->
                if (input.text.isNotBlank()) {
                    db.addWhitelistWord(input.text.toString())
                    Toast.makeText(this, "✅ تمت الإضافة للقائمة البيضاء", Toast.LENGTH_SHORT).show()
                }
            }
            .setNeutralButton("حذف كلمة") { _, _ ->
                if (input.text.isNotBlank()) {
                    db.removeWhitelistWord(input.text.toString().trim())
                    Toast.makeText(this, "تم الحذف إن وُجدت", Toast.LENGTH_SHORT).show()
                }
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

    private fun showJoinAppSettingDialog() {
        val opts = arrayOf(
            "❓ اسألني في كل مرة أضغط «فتح» (موصى به)",
            "💬 واتساب ماسنجر دائماً",
            "💼 واتساب الأعمال دائماً"
        )
        val cur = prefs().getInt("join_whatsapp_mode", 0).coerceIn(0, 2)
        AlertDialog.Builder(this)
            .setTitle("تطبيق الانضمام للقروبات")
            .setSingleChoiceItems(opts, cur) { d, w ->
                prefs().edit().putInt("join_whatsapp_mode", w).apply()
                val label = when (w) {
                    1 -> "💬 تم ضبط الانضمام عبر واتساب ماسنجر دائماً"
                    2 -> "💼 تم ضبط الانضمام عبر واتساب الأعمال دائماً"
                    else -> "❓ سيسألك التطبيق في كل مرة عن الواتساب المطلوب"
                }
                Toast.makeText(this, label, Toast.LENGTH_SHORT).show()
                d.dismiss()
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun openGroupLink(url: String) {
        when (prefs().getInt("join_whatsapp_mode", 0)) {
            1 -> launchUrlInPackage(url, WhatsAppAccessibilityService.PKG_MESSENGER, "واتساب ماسنجر")
            2 -> launchUrlInPackage(url, WhatsAppAccessibilityService.PKG_BUSINESS, "واتساب الأعمال")
            else -> {
                val choices = arrayOf(
                    "💬 الانضمام عبر واتساب ماسنجر",
                    "💼 الانضمام عبر واتساب الأعمال",
                    "🌐 فتح عبر المتصفح / اختيار النظام"
                )
                AlertDialog.Builder(this)
                    .setTitle("اختر تطبيق واتساب للانضمام")
                    .setItems(choices) { _, which ->
                        when (which) {
                            0 -> launchUrlInPackage(url, WhatsAppAccessibilityService.PKG_MESSENGER, "واتساب ماسنجر")
                            1 -> launchUrlInPackage(url, WhatsAppAccessibilityService.PKG_BUSINESS, "واتساب الأعمال")
                            else -> startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                        }
                    }
                    .setNegativeButton("إلغاء", null)
                    .show()
            }
        }
    }

    private fun launchUrlInPackage(url: String, pkg: String, label: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                setPackage(pkg)
            }
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "⚠️ $label غير مثبت أو لا يدعم فتح الرابط، سيتم الفتح بالاختيار الافتراضي", Toast.LENGTH_SHORT).show()
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (_: Exception) {}
        }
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
            val statusIcon = when (item.status) {
                "VALID" -> "✅"
                "EXPIRED" -> "❌"
                else -> "⏳"
            }
            val badges = buildString {
                append(" $statusIcon")
                if (item.interestScore >= 2) append(" 🔥")
                if (item.isOpened) append(" 👁️")
                if (isNew) append(" 🆕")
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
            val typeLabel = when (item.linkType) {
                "channel" -> "قناة"
                "community" -> "مجتمع"
                else -> "قروب"
            }
            val catBadge = TextView(this@MainActivity).apply {
                text = "${item.category} • $typeLabel"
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
            val sourceLine = if (item.sourceGroup.isNotBlank()) "\nالمصدر: ${item.sourceGroup}" else ""
            val noteLine = if (item.note.isNotBlank()) "\n📝 ${item.note}" else ""
            val urlTv = TextView(this@MainActivity).apply {
                text = "${item.url}$sourceLine$noteLine"
                setTextColor(ui.accent)
                textSize = 11.5f
                maxLines = 3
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
                db.markOpened(item.id)
                openGroupLink(item.url)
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
            ) {
                val nowSaved = !item.isSaved
                db.toggleSaved(item.id, item.isSaved)
                SmartEngine.onFavoriteToggled(db, item.name, nowSaved)
            })
            actions.addView(pillBtn(
                if (item.isProtected) "🔒" else "حماية",
                if (item.isProtected) ui.success else ui.textSecondary,
                if (item.isProtected) ui.successSoft else ui.bg
            ) { db.toggleProtected(item.id, item.isProtected) })
            actions.addView(pillBtn("📝", ui.textSecondary, ui.bg) {
                showNoteDialog(item)
            })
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
