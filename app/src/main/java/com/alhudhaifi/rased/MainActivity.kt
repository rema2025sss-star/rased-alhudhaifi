package com.alhudhaifi.rased

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.text.SimpleDateFormat
import java.util.*

class MainActivity : AppCompatActivity() {

    private lateinit var db: DatabaseHelper
    private lateinit var btnAuto: Button
    private lateinit var categorySpinner: Spinner
    private lateinit var dateSpinner: Spinner
    private lateinit var searchInput: EditText
    private lateinit var listView: ListView
    private lateinit var linkAdapter: LinkAdapter
    private lateinit var statsText: TextView
    private lateinit var batchBar: LinearLayout
    private lateinit var alertBtn: Button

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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = DatabaseHelper.getInstance(this)
        title = "راصد القروبات — الحذيفي"

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 14, 20, 10)
        }

        val topRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnAuto = Button(this).apply {
            text = "▶ تشغيل الطيار الآلي"
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.5f)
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
        alertBtn = Button(this).apply {
            text = "🔔"
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.6f)
            setOnClickListener { showAlertsDialog() }
        }
        val btnMenu = Button(this).apply {
            text = "⚙️ الإدارة"
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.9f)
            setOnClickListener { showToolsMenu() }
        }
        topRow.addView(btnAuto); topRow.addView(alertBtn); topRow.addView(btnMenu)

        val togglesRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val swClear = CheckBox(this).apply {
            text = "حذف الدردشة فوراً"
            textSize = 12f
            isChecked = prefs().getBoolean("auto_clear_chat", false)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnCheckedChangeListener { _, checked -> prefs().edit().putBoolean("auto_clear_chat", checked).apply() }
        }
        val swDead = CheckBox(this).apply {
            text = "تنظيف المغلقة/المطرود"
            textSize = 12f
            isChecked = prefs().getBoolean("auto_clean_dead", false)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnCheckedChangeListener { _, checked -> prefs().edit().putBoolean("auto_clean_dead", checked).apply() }
        }
        togglesRow.addView(swClear); togglesRow.addView(swDead)

        searchInput = EditText(this).apply {
            hint = "🔍 ابحث باسم القروب أو الرابط..."
            textSize = 14f
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
                    selectedIds.clear()
                    refreshUI()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }

        val filterRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        categorySpinner = Spinner(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        dateSpinner = Spinner(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        filterRow.addView(categorySpinner); filterRow.addView(dateSpinner)

        val quickRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val btnSaved = Button(this).apply {
            text = "المحفوظة ⭐"
            textSize = 11f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                onlySavedMode = !onlySavedMode
                text = if (onlySavedMode) "الكل" else "المحفوظة ⭐"
                selectedIds.clear()
                refreshUI()
            }
        }
        val btnProt = Button(this).apply {
            text = "المحمية 🔒"
            textSize = 11f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                onlyProtectedMode = !onlyProtectedMode
                text = if (onlyProtectedMode) "الكل" else "المحمية 🔒"
                selectedIds.clear()
                refreshUI()
            }
        }
        val btnSelectAll = Button(this).apply {
            text = "تحديد الكل"
            textSize = 11f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                if (selectedIds.size == currentLinks.size && currentLinks.isNotEmpty()) selectedIds.clear()
                else {
                    selectedIds.clear()
                    selectedIds.addAll(currentLinks.map { it.id })
                }
                refreshUI()
            }
        }
        quickRow.addView(btnSaved); quickRow.addView(btnProt); quickRow.addView(btnSelectAll)

        batchBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
        }
        fun batchBtn(t: String, act: () -> Unit) = Button(this).apply {
            text = t; textSize = 10f
            setPadding(4, 4, 4, 4)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { act() }
        }
        batchBar.addView(batchBtn("نسخ") {
            val chosen = currentLinks.filter { it.id in selectedIds }
            val urls = chosen.joinToString("\n") { it.url }
            copyText(urls)
            chosen.forEach { db.markCopied(it.id) }
            Toast.makeText(this, "✅ تم نسخ ${chosen.size} رابط", Toast.LENGTH_SHORT).show()
            selectedIds.clear(); refreshUI()
        })
        batchBar.addView(batchBtn("حفظ ⭐") {
            val chosen = currentLinks.filter { it.id in selectedIds }
            chosen.forEach { db.setSaved(it.id, true) }
            selectedIds.clear()
            Toast.makeText(this, "⭐ تم حفظ ${chosen.size} رابط", Toast.LENGTH_SHORT).show()
            refreshUI()
        })
        batchBar.addView(batchBtn("نقل") {
            showBatchMoveCategoryDialog()
        })
        batchBar.addView(batchBtn("مشاركة") {
            val txt = currentLinks.filter { it.id in selectedIds }.joinToString("\n\n") { "${it.name}\n${it.url}" }
            shareText(txt, "روابط محددة - راصد الحذيفي")
        })
        batchBar.addView(batchBtn("حذف") {
            val chosenIds = currentLinks.filter { it.id in selectedIds }.map { it.id }
            var skipped = 0
            for (id in chosenIds) {
                if (!db.deleteLink(id, ignoreProtection = false)) skipped++
            }
            selectedIds.clear()
            if (skipped > 0) Toast.makeText(this, "🔒 تم تخطي $skipped رابط محمي", Toast.LENGTH_LONG).show()
            refreshUI()
        })

        statsText = TextView(this).apply { textSize = 13f; setPadding(4, 4, 4, 6) }

        linkAdapter = LinkAdapter()
        listView = ListView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            dividerHeight = 14
            adapter = linkAdapter
        }

        val copyright = TextView(this).apply {
            text = "© جميع الحقوق محفوظة — خالد الحذيفي"
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 2)
        }

        root.addView(topRow); root.addView(togglesRow); root.addView(searchInput)
        root.addView(filterRow); root.addView(quickRow); root.addView(batchBar)
        root.addView(statsText); root.addView(listView); root.addView(copyright)
        setContentView(root)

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
        btnAuto.text = if (running) "⏹ إيقاف الطيار الآلي" else "▶ تشغيل الطيار الآلي"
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
        // الإبقاء فقط على الروابط الظاهرة حالياً ضمن التحديد لضمان عدم تنفيذ أي إجراء على رابط مخفي
        val visibleIds = currentLinks.map { it.id }.toHashSet()
        selectedIds.retainAll(visibleIds)

        statsText.text = "القسم: $selectedCategory | التاريخ: $selectedDateFilter | العدد: ${currentLinks.size}"
        batchBar.visibility = if (selectedIds.isNotEmpty()) View.VISIBLE else View.GONE
        val alertsCount = db.getActiveAlerts().size
        alertBtn.text = if (alertsCount > 0) "🔔$alertsCount" else "🔔"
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

    private fun showToolsMenu() {
        val options = arrayOf(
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
                    0 -> showSpeedDialog()
                    1 -> showClosedDaysDialog()
                    2 -> showBlacklistDialog()
                    3 -> showAddCategoryDialog()
                    4 -> startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    5 -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    6 -> {
                        if (currentLinks.isEmpty()) {
                            Toast.makeText(this, "لا توجد روابط للتصدير", Toast.LENGTH_SHORT).show()
                        } else {
                            saveCategoryTxtLauncher.launch("rased_${fileDateFmt.format(Date())}.txt")
                        }
                    }
                    7 -> shareText(currentLinks.joinToString("\n\n") { "${it.name}\n${it.url}" }, "روابط $selectedCategory")
                    8 -> importTxtLauncher.launch("text/*")
                    9 -> saveBackupJsonLauncher.launch("rased_backup_${fileDateFmt.format(Date())}.json")
                    10 -> restoreBackupLauncher.launch("*/*")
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

            val card = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(20, 16, 20, 12)
                background = GradientDrawable().apply { cornerRadius = 18f; setStroke(2, Color.GRAY) }
            }

            val header = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val cb = CheckBox(this@MainActivity).apply {
                isChecked = item.id in selectedIds
                setOnCheckedChangeListener { _, checked ->
                    if (checked) selectedIds.add(item.id) else selectedIds.remove(item.id)
                    batchBar.visibility = if (selectedIds.isNotEmpty()) View.VISIBLE else View.GONE
                }
            }
            val badges = buildString {
                if (isNew) append(" 🆕")
                if (item.isCopied) append(" ✅")
                if (item.isProtected) append(" 🔒")
            }
            val titleTv = TextView(this@MainActivity).apply {
                text = "${item.name}$badges"
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
            }
            header.addView(cb); header.addView(titleTv)

            val metaTv = TextView(this@MainActivity).apply {
                text = "القسم: ${item.category} | ${dateFmt.format(Date(item.timestamp))}\n${item.url}"
                textSize = 12f
                setPadding(0, 4, 0, 8)
            }

            val actions = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
            fun btn(lbl: String, fn: () -> Unit) = Button(this@MainActivity).apply {
                text = lbl; textSize = 10f
                setPadding(2, 4, 2, 4)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { fn() }
            }

            actions.addView(btn("نسخ") { copyText(item.url); db.markCopied(item.id) })
            actions.addView(btn("فتح") { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(item.url))) })
            actions.addView(btn(if (item.isSaved) "⭐" else "حفظ") { db.toggleSaved(item.id, item.isSaved) })
            actions.addView(btn(if (item.isProtected) "🔒" else "حماية") { db.toggleProtected(item.id, item.isProtected) })
            actions.addView(btn("نقل") { showMoveCategoryDialog(item) })
            actions.addView(btn("حذف") {
                if (!db.deleteLink(item.id, ignoreProtection = false)) {
                    Toast.makeText(this@MainActivity, "🔒 الرابط محمي! أزل الحماية أولاً لحذفه.", Toast.LENGTH_SHORT).show()
                }
            })

            card.addView(header); card.addView(metaTv); card.addView(actions)
            return card
        }
    }
}
