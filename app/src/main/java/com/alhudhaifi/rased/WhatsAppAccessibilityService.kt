package com.alhudhaifi.rased

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
import android.os.PowerManager
import android.net.NetworkCapabilities
import android.net.ConnectivityManager
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs
import kotlin.random.Random

class WhatsAppAccessibilityService : AccessibilityService() {

    companion object {
        const val PKG_MESSENGER = "com.whatsapp"
        const val PKG_BUSINESS = "com.whatsapp.w4b"
        var instance: WhatsAppAccessibilityService? = null
        var isRunning = false
        var isPaused = false
        var onStatusChanged: ((Boolean) -> Unit)? = null
    }

    private lateinit var db: DatabaseHelper
    private val handler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var floatingContainer: LinearLayout? = null
    private var floatingStatusView: TextView? = null
    private var floatingPauseBtn: TextView? = null
    private var floatingParams: WindowManager.LayoutParams? = null

    private val targetPackages = ArrayDeque<String>()
    private var currentPackage = PKG_MESSENGER
    private var currentRunId: Long = 0
    private var phase = Phase.IDLE
    private var inArchivedMode = false
    private var returnedToAllTab = false
    private var archiveSearchSwipes = 0
    private var wrongPackageTicks = 0
    private var isAutoPaused = false
    private val activeWindowBounds = Rect()
    private var recoveryAttempts = 0
    private var tickCount = 0
    private var readMoreClicksOnScreen = 0
    private val copiedInviteCardsInGroup = HashSet<String>()
    private var isCopyingInviteCard = false
    private val visitedInPhase = HashSet<String>()
    private var currentGroupName = ""
    private var currentGroupListTime = ""
    private var scrollsInGroup = 0
    private var lastScreenSignature = ""
    private var unchangedScreenScrolls = 0
    private var emptyListScrolls = 0
    private var totalFoundThisRun = 0
    private var totalGroupsScannedThisRun = 0
    private var latestBottomFingerprint = ""

    enum class Phase {
        IDLE,
        SELECT_GROUPS_TAB,
        LIST_SCAN,
        SEEK_GROUP_TOP,
        SEEK_CHECKPOINT,
        SCAN_DOWN_TO_BOTTOM,
        PREPARE_ARCHIVED
    }

    private fun prefs() = getSharedPreferences("rased_prefs", Context.MODE_PRIVATE)
    private fun isSaudiOnlyFilter(): Boolean = prefs().getBoolean("saudi_only_filter", true)
    private fun isWhitelistEnabled(): Boolean = prefs().getBoolean("whitelist_enabled", false)

    // تأخير عشوائي طبيعي (Human-like Delay) لتقليل الضغط على واتساب وذاكرة الهاتف
    private fun isInternetConnected(): Boolean {
        return try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        } catch (_: Exception) {
            false
        }
    }

    private fun isDeviceUnderLoadOrPowerSave(): Boolean {
        return try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            if (pm.isPowerSaveMode) return true
            val bm = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            val level = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            level in 1..25 && !bm.isCharging
        } catch (_: Exception) {
            false
        }
    }

    /**
     * يحدد السرعة الفعلية:
     * 0 = فائق | 1 = متوازن | 2 = هادئ
     * في الوضع التلقائي الذكي (3):
     * - توفير الطاقة أو بطارية <= 25% -> هادئ (2) لمنع التهنيق
     * - تعافي من ضغطة خاطئة أو بطء استجابة الشاشة -> متوازن (1)
     * - الإنترنت مقطوع/محجوب -> فائق (0) لأقصى سرعة بدقة كاملة
     * - الإنترنت متصل -> متوازن (1) لتفادي تحميل الوسائط أو قفز الرسائل
     */
    private fun effectiveSpeedLevel(): Int {
        val pref = prefs().getInt("speed_level", 3)
        if (pref in 0..2) return pref
        if (isDeviceUnderLoadOrPowerSave()) return 2
        if (recoveryAttempts > 0 || unchangedScreenScrolls > 0) return 1
        return if (!isInternetConnected()) 0 else 1
    }

    private fun stepDelay(): Long {
        return when (effectiveSpeedLevel()) {
            0 -> 340L + Random.nextLong(60L, 140L)      // فائق: ~0.40 - 0.48 ثانية
            2 -> 1600L + Random.nextLong(150L, 350L)    // هادئ: ~1.75 - 1.95 ثانية
            else -> 1000L + Random.nextLong(120L, 320L) // متوازن: ~1.12 - 1.32 ثانية
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun cpKey(title: String): String {
        val prefix = if (currentPackage == PKG_BUSINESS) "W4B" else "WA"
        return "$prefix:$title"
    }

    private fun pkgLabel(pkg: String): String =
        if (pkg == PKG_BUSINESS) "واتساب الأعمال" else "واتساب ماسنجر"

    private fun isBatteryTooLow(): Boolean {
        return try {
            val bm = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            val level = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            val charging = bm.isCharging
            level in 1..15 && !charging
        } catch (_: Exception) {
            false
        }
    }

    private fun installCrashRecorder(ctx: Context) {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val trace = android.util.Log.getStackTraceString(throwable).take(1500)
                ctx.getSharedPreferences("rased_prefs", Context.MODE_PRIVATE)
                    .edit()
                    .putString("last_crash_log", "[${thread.name}] $trace")
                    .commit()
            } catch (_: Throwable) {}
            prev?.uncaughtException(thread, throwable)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        installCrashRecorder(applicationContext)
        instance = this
        db = DatabaseHelper.getInstance(this)
        RasedHelpers.initInterestNotifier(this)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
    }

    override fun onDestroy() {
        super.onDestroy()
        stopAutopilot(null)
        instance = null
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        try {
            val evtPkg = event?.packageName?.toString() ?: return
            if (evtPkg != PKG_MESSENGER && evtPkg != PKG_BUSINESS) return
            if (!isRunning && event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
                val root = rootInActiveWindow ?: return
                scanVisibleMessages(root, runId = 0)
            }
        } catch (_: Throwable) {}
    }

    override fun onInterrupt() {
        stopAutopilot("تم إيقاف الطيار الآلي مؤقتاً")
    }

    // --- شريط التحكم العائم (إبقاء الشاشة مضاءة + إيقاف مؤقت/استئناف + إيقاف نهائي + عرض الحالة) ---
    private fun showFloatingControls() {
        handler.post {
            if (floatingContainer != null) {
                updateFloatingStatus()
                return@post
            }
            val wm = windowManager ?: (getSystemService(Context.WINDOW_SERVICE) as WindowManager)
            windowManager = wm
            val dm = resources.displayMetrics

            val container = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(7), dp(8), dp(7))
                elevation = dp(8).toFloat()
                background = GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(Color.parseColor("#0F1D4A"), Color.parseColor("#1D4ED8"))
                ).apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(26).toFloat()
                    setStroke(dp(1), Color.parseColor("#CC93C5FD"))
                }
            }

            val statusTv = TextView(this).apply {
                text = "🤖 جاري البدء • 0"
                setTextColor(Color.WHITE)
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(4), dp(2), dp(8), dp(2))
            }

            val pauseBtn = TextView(this).apply {
                text = "⏸"
                setTextColor(Color.WHITE)
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(9), dp(4), dp(9), dp(4))
                background = GradientDrawable().apply {
                    cornerRadius = dp(16).toFloat()
                    setColor(Color.parseColor("#33FFFFFF"))
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(6) }
                setOnClickListener { togglePause() }
            }

            val stopBtn = TextView(this).apply {
                text = "⏹"
                setTextColor(Color.WHITE)
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(9), dp(4), dp(9), dp(4))
                background = GradientDrawable().apply {
                    cornerRadius = dp(16).toFloat()
                    setColor(Color.parseColor("#DC2626"))
                }
                setOnClickListener {
                    stopAutopilot("⏹️ تم إيقاف الطيار الآلي (تم سحب $totalFoundThisRun رابط)")
                }
            }

            container.addView(statusTv)
            container.addView(pauseBtn)
            container.addView(stopBtn)

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.LEFT
                x = dp(12)
                y = (dm.heightPixels * 0.38f).toInt()
            }

            var initialX = 0
            var initialY = 0
            var initialTouchX = 0f
            var initialTouchY = 0f
            var isDragging = false

            statusTv.setOnTouchListener { _: View, event: MotionEvent ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        initialX = params.x
                        initialY = params.y
                        initialTouchX = event.rawX
                        initialTouchY = event.rawY
                        isDragging = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - initialTouchX).toInt()
                        val dy = (event.rawY - initialTouchY).toInt()
                        if (abs(dx) > dp(5) || abs(dy) > dp(5)) {
                            isDragging = true
                            val maxX = (dm.widthPixels - container.width).coerceAtLeast(0)
                            val maxY = (dm.heightPixels - container.height).coerceAtLeast(0)
                            params.x = (initialX + dx).coerceIn(0, maxX)
                            params.y = (initialY + dy).coerceIn(dp(40), maxY)
                            try {
                                wm.updateViewLayout(container, params)
                            } catch (_: Exception) {}
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!isDragging) statusTv.performClick()
                        true
                    }
                    else -> false
                }
            }

            try {
                wm.addView(container, params)
                floatingContainer = container
                floatingStatusView = statusTv
                floatingPauseBtn = pauseBtn
                floatingParams = params
                updateFloatingStatus()
            } catch (_: Exception) {}
        }
    }

    private fun togglePause() {
        if (!isRunning) return
        isPaused = !isPaused
        if (isPaused) {
            handler.removeCallbacksAndMessages(null)
            Toast.makeText(this, "⏸️ تم الإيقاف المؤقت — اضغط ▶ للاستكمال", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "▶ تم استئناف الفحص...", Toast.LENGTH_SHORT).show()
            handler.postDelayed({ tick() }, 600L)
        }
        updateFloatingStatus()
    }

    private fun updateFloatingStatus() {
        handler.post {
            try {
                val shortGroup = if (currentGroupName.length > 14) currentGroupName.take(14) + "…" else currentGroupName
            val modeText = when {
                isPaused -> "⏸ مؤقت"
                isAutoPaused -> "⏸ بانتظار واتساب"
                phase == Phase.SEEK_GROUP_TOP -> "⬆ للبداية: $shortGroup"
                phase == Phase.SEEK_CHECKPOINT -> "⬆ استكمال: $shortGroup"
                phase == Phase.SCAN_DOWN_TO_BOTTOM -> "⬇ فحص: $shortGroup"
                phase == Phase.PREPARE_ARCHIVED -> "📦 المؤرشفة"
                else -> "🔍 القائمة"
            }
            val speedBadge = when (effectiveSpeedLevel()) {
                0 -> "⚡"
                2 -> "🐢"
                else -> "⚖️"
            }
            floatingStatusView?.text = "$speedBadge $modeText • $totalGroupsScannedThisRun ق | $totalFoundThisRun ر"
            floatingPauseBtn?.text = if (isPaused) "▶" else "⏸"
            } catch (_: Throwable) {}
        }
    }

    fun onExternalLinksAdded(count: Int) {
        if (count <= 0) return
        totalFoundThisRun += count
        updateFloatingStatus()
    }

    private fun removeFloatingControls() {
        handler.post {
            val view = floatingContainer ?: return@post
            try {
                windowManager?.removeView(view)
            } catch (_: Exception) {}
            floatingContainer = null
            floatingStatusView = null
            floatingPauseBtn = null
            floatingParams = null
        }
    }

    fun startAutopilot(packages: List<String> = listOf(PKG_MESSENGER, PKG_BUSINESS)) {
        if (isRunning) return

        val installed = packages.filter { packageManager.getLaunchIntentForPackage(it) != null }
        if (installed.isEmpty()) {
            Toast.makeText(this, "لم يتم العثور على تطبيق واتساب المحدد على جهازك", Toast.LENGTH_LONG).show()
            return
        }

        isRunning = true
        isPaused = false
        isAutoPaused = false
        tickCount = 0
        onStatusChanged?.invoke(true)
        currentRunId = System.currentTimeMillis()
        prefs().edit().putLong("last_run_id", currentRunId).apply()
        totalFoundThisRun = 0
        totalGroupsScannedThisRun = 0
        targetPackages.clear()
        targetPackages.addAll(installed)

        showFloatingControls()
        launchNextPackage()
    }

    private fun launchNextPackage() {
        if (!isRunning) return
        if (targetPackages.isEmpty()) {
            SmartEngine.retryPendingNames(db, isWhitelistEnabled())
            val endedAt = System.currentTimeMillis()
            val backupDone = if (totalFoundThisRun >= 5) RasedHelpers.performAutoBackup(this, db) else false
            val summary = if (backupDone) "اكتملت بنجاح + نسخة احتياطية تلقائية" else "اكتملت بنجاح"
            db.saveRunHistory(currentRunId, endedAt, totalGroupsScannedThisRun, totalFoundThisRun, summary)
            val backupNote = if (backupDone) " 💾 (تم حفظ نسخة احتياطية تلقائية)" else ""
            stopAutopilot("✅ اكتملت الجولة! ($totalGroupsScannedThisRun قروب، $totalFoundThisRun رابط جديد)$backupNote")
            return
        }

        currentPackage = targetPackages.removeFirst()
        inArchivedMode = false
        returnedToAllTab = false
        archiveSearchSwipes = 0
        wrongPackageTicks = 0
        recoveryAttempts = 0
        readMoreClicksOnScreen = 0
        copiedInviteCardsInGroup.clear()
        isCopyingInviteCard = false
        visitedInPhase.clear()
        emptyListScrolls = 0
        scrollsInGroup = 0
        lastScreenSignature = ""
        unchangedScreenScrolls = 0
        latestBottomFingerprint = ""
        currentGroupName = ""
        currentGroupListTime = ""
        phase = Phase.SELECT_GROUPS_TAB
        updateFloatingStatus()

        val launch = packageManager.getLaunchIntentForPackage(currentPackage)
        if (launch == null) {
            launchNextPackage()
            return
        }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        startActivity(launch)

        val label = pkgLabel(currentPackage)
        Toast.makeText(this, "🤖 بدأ الفحص الشامل في $label...", Toast.LENGTH_SHORT).show()
        handler.postDelayed({ tick() }, 2400)
    }

    fun stopAutopilot(msg: String?) {
        val wasRunning = isRunning
        isRunning = false
        isPaused = false
        isAutoPaused = false
        phase = Phase.IDLE
        targetPackages.clear()
        handler.removeCallbacksAndMessages(null)
        removeFloatingControls()
        if (wasRunning) onStatusChanged?.invoke(false)
        if (!msg.isNullOrBlank()) {
            handler.post { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }
        }
    }

    /**
     * يبحث عن نافذة واتساب النشطة حتى في وضع الشاشة المقسّمة أو النافذة العائمة
     * عندما يكون المستخدم يتفاعل مع تطبيق آخر في النصف الثاني من الشاشة.
     */
    private fun findWhatsAppRoot(): AccessibilityNodeInfo? {
        val active = rootInActiveWindow
        if (active != null && active.packageName?.toString() == currentPackage) {
            return active
        }
        try {
            val allWindows = windows
            if (allWindows != null) {
                for (w in allWindows) {
                    val r = w.root ?: continue
                    if (r.packageName?.toString() == currentPackage) {
                        val b = Rect()
                        r.getBoundsInScreen(b)
                        if (b.width() > 100 && b.height() > 100) {
                            return r
                        }
                    }
                }
            }
        } catch (_: Exception) {}
        return null
    }

    private fun tick() {
        try {
            tickInternal()
        } catch (_: Throwable) {
            isCopyingInviteCard = false
            if (isRunning && !isPaused) {
                handler.postDelayed({ tick() }, 900L)
            }
        }
    }

    private fun tickInternal() {
        if (!isRunning || isPaused || isCopyingInviteCard) return

        // حماية البطارية: إيقاف تلقائي عند انخفاضها عن 15% بدون شحن
        tickCount++
        if (tickCount % 15 == 0 && isBatteryTooLow()) {
            db.addAlert(
                "حماية البطارية: إيقاف تلقائي",
                "انخفضت البطارية لأقل من 15% أثناء الجولة؛ تم إيقاف الطيار الآلي وحفظ التقدم لحماية جهازك."
            )
            stopAutopilot("🔋 تم إيقاف الطيار الآلي تلقائياً لحماية البطارية (أقل من 15%)")
            return
        }

        val root = findWhatsAppRoot()
        if (root == null) {
            wrongPackageTicks++
            if (wrongPackageTicks >= 2 && !isAutoPaused) {
                isAutoPaused = true
                updateFloatingStatus()
            }
            // إيقاف مؤقت تلقائي: ينتظر بهدوء حتى عودتك لواتساب ثم يستأنف فوراً من نفس النقطة
            handler.postDelayed({ tick() }, 1200L)
            return
        }

        if (isAutoPaused) {
            isAutoPaused = false
            updateFloatingStatus()
        }
        wrongPackageTicks = 0
        root.getBoundsInScreen(activeWindowBounds)

        when (phase) {
            Phase.SELECT_GROUPS_TAB -> {
                if (!clickByLabelWithOptionalCount(root, listOf("المجموعات", "Groups"), maxYRatio = 0.35f)) {
                    clickByLabelWithOptionalCount(root, listOf("المجموعات", "Groups"))
                }
                phase = Phase.LIST_SCAN
                updateFloatingStatus()
                handler.postDelayed({ tick() }, stepDelay())
            }

            Phase.LIST_SCAN -> {
                val next = findNextUnvisitedChat(root)
                if (next != null) {
                    val (node, title, listTime) = next
                    visitedInPhase.add(title)
                    totalGroupsScannedThisRun++
                    currentGroupName = title
                    currentGroupListTime = listTime
                    scrollsInGroup = 0
                    lastScreenSignature = ""
                    unchangedScreenScrolls = 0
                    readMoreClicksOnScreen = 0
                    copiedInviteCardsInGroup.clear()
                    isCopyingInviteCard = false
                    latestBottomFingerprint = ""
                    recoveryAttempts = 0
                    emptyListScrolls = 0

                    val cp = db.getCheckpoint(cpKey(title))
                    // القروب الجديد أو غير المكتمل -> صعود لأول رسالة ثم مسح نزولاً حتى آخر رسالة
                    // القروب المكتمل سابقاً -> صعود لنقطة التوقف السابقة ثم مسح نزولاً للجديد فقط
                    phase = if (cp == null || !cp.isCompleted || cp.lastFingerprint.isEmpty()) {
                        Phase.SEEK_GROUP_TOP
                    } else {
                        Phase.SEEK_CHECKPOINT
                    }
                    updateFloatingStatus()
                    node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    handler.postDelayed({ tick() }, stepDelay())
                } else {
                    emptyListScrolls++
                    if (emptyListScrolls >= 2) {
                        if (!inArchivedMode) {
                            inArchivedMode = true
                            returnedToAllTab = false
                            archiveSearchSwipes = 0
                            visitedInPhase.clear()
                            emptyListScrolls = 0
                            phase = Phase.PREPARE_ARCHIVED
                            updateFloatingStatus()
                            if (!clickByLabelWithOptionalCount(root, listOf("الدردشات", "Chats"), minYRatio = 0.75f)) {
                                clickByLabelWithOptionalCount(root, listOf("الدردشات", "Chats"))
                            }
                            handler.postDelayed({ tick() }, stepDelay())
                        } else {
                            performGlobalAction(GLOBAL_ACTION_BACK)
                            handler.postDelayed({ launchNextPackage() }, 900)
                        }
                    } else {
                        performSwipe(isUp = false, highOverlap = true) {
                            handler.postDelayed({ tick() }, stepDelay())
                        }
                    }
                }
            }

            Phase.PREPARE_ARCHIVED -> {
                if (clickByLabelWithOptionalCount(root, listOf("المؤرشفة", "Archived"))) {
                    phase = Phase.LIST_SCAN
                    updateFloatingStatus()
                    handler.postDelayed({ tick() }, stepDelay())
                    return
                }

                if (!returnedToAllTab) {
                    val switched = clickByLabelWithOptionalCount(root, listOf("الكل", "All"), maxYRatio = 0.35f) ||
                        clickByExactText(root, listOf("الكل", "All"))
                    if (switched) {
                        returnedToAllTab = true
                        handler.postDelayed({ tick() }, stepDelay())
                        return
                    }
                }

                archiveSearchSwipes++
                if (archiveSearchSwipes <= 8) {
                    performSwipe(isUp = true, highOverlap = false, fast = true) {
                        handler.postDelayed({ tick() }, 650)
                    }
                } else {
                    launchNextPackage()
                }
            }

            // ====== المرحلة 1أ: الصعود السريع إلى أول رسالة في القروب الجديد ======
            Phase.SEEK_GROUP_TOP -> {
                if (!ensureInConversationOrRecover(root)) return
                if (handleIfPrivateChat(root)) return
                if (dismissBottomBannerIfPresent(root)) {
                    handler.postDelayed({ tick() }, 350L)
                    return
                }

                val nav = inspectScreen(root, targetFp = "", extractLinks = false)
                if (nav.screenSignature.isNotEmpty() && nav.screenSignature == lastScreenSignature) {
                    unchangedScreenScrolls++
                } else {
                    lastScreenSignature = nav.screenSignature
                    unchangedScreenScrolls = 0
                }

                // التحقق مرتين بعد ثبات الشاشة (مع مهلة تحميل للرسائل القديمة) قبل الجزم بالوصول لأول رسالة
                val reachedTop = nav.reachedTopBanner || unchangedScreenScrolls >= 2
                if (reachedTop) {
                    lastScreenSignature = ""
                    unchangedScreenScrolls = 0
                    readMoreClicksOnScreen = 0
                    copiedInviteCardsInGroup.clear()
                    isCopyingInviteCard = false
                    latestBottomFingerprint = ""
                    scrollsInGroup = 0
                    phase = Phase.SCAN_DOWN_TO_BOTTOM
                    updateFloatingStatus()
                    handler.postDelayed({ tick() }, 350L)
                } else {
                    scrollsInGroup++
                    val waitAfterSwipe = if (unchangedScreenScrolls > 0) 900L else 220L
                    performSwipe(isUp = true, highOverlap = false, fast = true, turbo = true) {
                        handler.postDelayed({ tick() }, waitAfterSwipe)
                    }
                }
            }

            // ====== المرحلة 1ب: الصعود لنقطة التوقف السابقة (للقروبات المكتملة) ======
            Phase.SEEK_CHECKPOINT -> {
                if (!ensureInConversationOrRecover(root)) return
                if (handleIfPrivateChat(root)) return

                val cp = db.getCheckpoint(cpKey(currentGroupName))
                val targetFp = cp?.lastFingerprint ?: ""
                val nav = inspectScreen(root, targetFp = targetFp, extractLinks = false)

                if (nav.screenSignature.isNotEmpty() && nav.screenSignature == lastScreenSignature) {
                    unchangedScreenScrolls++
                } else {
                    lastScreenSignature = nav.screenSignature
                    unchangedScreenScrolls = 0
                }

                val reachedStart = nav.hitCheckpoint || nav.reachedTopBanner || unchangedScreenScrolls >= 2
                if (reachedStart) {
                    lastScreenSignature = ""
                    unchangedScreenScrolls = 0
                    readMoreClicksOnScreen = 0
                    copiedInviteCardsInGroup.clear()
                    isCopyingInviteCard = false
                    latestBottomFingerprint = ""
                    scrollsInGroup = 0
                    phase = Phase.SCAN_DOWN_TO_BOTTOM
                    updateFloatingStatus()
                    handler.postDelayed({ tick() }, 350L)
                } else {
                    scrollsInGroup++
                    val waitAfterSwipe = if (unchangedScreenScrolls > 0) 900L else 360L
                    performSwipe(isUp = true, highOverlap = false, fast = true, turbo = false) {
                        handler.postDelayed({ tick() }, waitAfterSwipe)
                    }
                }
            }

            // ====== المرحلة 1ج: المسح المنظّم نزولاً من البداية/نقطة التوقف حتى آخر رسالة ======
            Phase.SCAN_DOWN_TO_BOTTOM -> {
                if (!ensureInConversationOrRecover(root)) return
                if (handleIfPrivateChat(root)) return
                if (dismissBottomBannerIfPresent(root)) {
                    handler.postDelayed({ tick() }, 350L)
                    return
                }

                val isHighSpeed = effectiveSpeedLevel() == 0

                // 1) فتح جميع أزرار "قراءة المزيد" الظاهرة على الشاشة (حتى 12 رسالة مطوية في الشاشة الواحدة)
                if (readMoreClicksOnScreen < 12 && clickByExactOrContains(root, listOf("قراءة المزيد", "Read more"))) {
                    readMoreClicksOnScreen++
                    handler.postDelayed({ tick() }, if (isHighSpeed) 320L else 480L)
                    return
                }

                // 2) فحص دقيق لكل الرسائل الظاهرة (النصوص + وصف الصور + بطاقات الروابط)
                val scanResult = inspectScreen(root, targetFp = "", extractLinks = true)
                if (scanResult.added > 0) {
                    totalFoundThisRun += scanResult.added
                    updateFloatingStatus()
                }
                if (scanResult.latestFp.isNotEmpty()) {
                    latestBottomFingerprint = scanResult.latestFp
                }

                // 2ب) التقاط بطاقات الدعوة المخفية عبر الضغط المطوّل -> نسخ -> قراءة الحافظة
                val inviteCard = findUncopiedInviteCard(root)
                if (inviteCard != null) {
                    val (cardNode, cardKey) = inviteCard
                    copiedInviteCardsInGroup.add(cardKey)
                    markInviteCardSeenGlobally(cardKey)
                    copyInviteCardViaLongPress(cardNode)
                    return
                }

                // 3) كشف الوصول الفعلي لآخر رسالة في أسفل القروب
                if (scanResult.screenSignature.isNotEmpty() && scanResult.screenSignature == lastScreenSignature) {
                    unchangedScreenScrolls++
                } else {
                    lastScreenSignature = scanResult.screenSignature
                    unchangedScreenScrolls = 0
                }

                if (unchangedScreenScrolls >= 2) {
                    finishCurrentGroup(root)
                } else {
                    scrollsInGroup++
                    readMoreClicksOnScreen = 0
                    // ملاحظة: لا نمسح copiedInviteCardsInGroup هنا حتى لا تُنسخ نفس البطاقة مرة أخرى بسبب التداخل (~38%)
                    // تمرير نزولي متداخل (~38%) دائماً لضمان عدم تفويت أي رابط، مع تسريع السحبة في وضع السرعة العالية
                    performSwipe(isUp = false, highOverlap = true, fast = isHighSpeed) {
                        handler.postDelayed({ tick() }, stepDelay())
                    }
                }
            }

            Phase.IDLE -> {}
        }
    }

    // إغلاق لافتات واتساب السفلية (مثل: "ستتلقى إشعارات فقط لعمليات @الذكر... موافق") لتوسيع مساحة الفحص
    private fun dismissBottomBannerIfPresent(root: AccessibilityNodeInfo): Boolean {
        val allText = collectAllText(root)
        val hasBanner = allText.contains("ستتلقى إشعارات فقط") ||
            allText.contains("عمليات @الذكر") ||
            allText.contains("You'll only get notifications for @mentions", ignoreCase = true)
        if (!hasBanner) return false
        return clickByLabelWithOptionalCount(root, listOf("موافق", "حسناً", "حسنا", "OK", "Got it"), minYRatio = 0.65f)
    }

    // التعافي التلقائي من الضغطة الخاطئة (صورة / فيديو / نافذة منبثقة / معلومات قروب)
    private fun ensureInConversationOrRecover(root: AccessibilityNodeInfo): Boolean {
        if (isChatListOrArchivedScreen(root)) {
            phase = Phase.LIST_SCAN
            updateFloatingStatus()
            handler.postDelayed({ tick() }, stepDelay())
            return false
        }
        if (isInsideConversationScreen(root)) {
            recoveryAttempts = 0
            return true
        }
        recoveryAttempts++
        if (recoveryAttempts <= 3) {
            performGlobalAction(GLOBAL_ACTION_BACK)
            handler.postDelayed({ tick() }, 850L)
        } else {
            recoveryAttempts = 0
            exitGroupToList()
        }
        return false
    }

    private fun isInsideConversationScreen(root: AccessibilityNodeInfo): Boolean {
        val txt = collectAllText(root)
        val descs = collectAllContentDescriptions(root)
        val hasInputOrControls =
            txt.contains("مراسلة") ||
            txt.contains("Message") ||
            txt.contains("يمكن للمشرفين فقط") ||
            txt.contains("Only admins can send") ||
            txt.contains("لم تعد عضواً") ||
            txt.contains("لم تعد مشاركاً") ||
            txt.contains("no longer a participant") ||
            descs.contains("إرفاق", ignoreCase = true) ||
            descs.contains("Attach", ignoreCase = true) ||
            descs.contains("رسالة صوتية", ignoreCase = true) ||
            descs.contains("Voice message", ignoreCase = true) ||
            descs.contains("كاميرا", ignoreCase = true) ||
            descs.contains("Camera", ignoreCase = true)
        if (hasInputOrControls) return true

        // التحقق من وجود قائمة رسائل + زر رجوع في الأعلى (وليس عارض صور فارغ)
        val hasList = findScrollableList(root) != null
        val hasBackOrMenu =
            descs.contains("المزيد من الخيارات", ignoreCase = true) ||
            descs.contains("More options", ignoreCase = true) ||
            descs.contains("التنقل إلى الأعلى", ignoreCase = true) ||
            descs.contains("Navigate up", ignoreCase = true)
        return hasList && hasBackOrMenu
    }

    private fun handleIfPrivateChat(root: AccessibilityNodeInfo): Boolean {
        if (!isPrivateChatScreen(root)) return false
        db.saveCheckpoint(
            GroupCheckpoint(
                groupName = cpKey(currentGroupName),
                lastChecked = System.currentTimeMillis(),
                lastFingerprint = "",
                isCompleted = true,
                closedSince = 0,
                isPrivateChat = true,
                lastListTime = currentGroupListTime
            )
        )
        phase = Phase.LIST_SCAN
        updateFloatingStatus()
        performGlobalAction(GLOBAL_ACTION_BACK)
        handler.postDelayed({ tick() }, 600)
        return true
    }

    private fun finishCurrentGroup(root: AccessibilityNodeInfo) {
        val now = System.currentTimeMillis()
        val fullText = collectAllText(root)
        val autoCleanDead = prefs().getBoolean("auto_clean_dead", false)
        val autoClearChat = prefs().getBoolean("auto_clear_chat", false)
        val closedDaysLimit = prefs().getInt("closed_days_limit", 7)

        val isKicked = fullText.contains("لم تعد عضواً") || fullText.contains("لم تعد مشاركاً") || fullText.contains("no longer a participant")
        val isAdminOnly = fullText.contains("يمكن للمشرفين فقط") || fullText.contains("Only admins can send")

        val key = cpKey(currentGroupName)
        val oldCp = db.getCheckpoint(key)
        val closedSince = when {
            isAdminOnly -> if (oldCp != null && oldCp.closedSince > 0) oldCp.closedSince else now
            else -> 0L
        }

        // حفظ نقطة التوقف الحقيقية (آخر رسالة في الأسفل) + وقت آخر رسالة للتخطي السريع لاحقاً
        db.saveCheckpoint(
            GroupCheckpoint(
                groupName = key,
                lastChecked = now,
                lastFingerprint = latestBottomFingerprint.ifEmpty { oldCp?.lastFingerprint ?: "" },
                isCompleted = true,
                closedSince = closedSince,
                isPrivateChat = false,
                lastListTime = currentGroupListTime
            )
        )

        val closedDurationDays = if (closedSince > 0) (now - closedSince) / (24L * 60 * 60 * 1000) else 0L

        if (autoCleanDead && (isKicked || (isAdminOnly && closedDurationDays >= closedDaysLimit))) {
            executeLeaveOrDeleteGroup(isKicked)
            return
        }

        if (autoClearChat) {
            executeInstantClearChat()
            return
        }

        exitGroupToList()
    }

    private fun executeInstantClearChat() {
        val root = rootInActiveWindow ?: return exitGroupToList()
        if (!clickMoreOptionsMenu(root)) {
            db.addAlert("تعذر الحذف الفوري", "لم يجد التطبيق زر القائمة (⋮) في قروب: $currentGroupName (${pkgLabel(currentPackage)})")
            exitGroupToList()
            return
        }
        handler.postDelayed({
            if (!isRunning || isPaused) return@postDelayed
            val menuRoot = rootInActiveWindow ?: return@postDelayed exitGroupToList()
            if (!hasText(menuRoot, listOf("معلومات المجموعة", "Group info"))) {
                performGlobalAction(GLOBAL_ACTION_BACK)
                handler.postDelayed({ exitGroupToList() }, 500)
                return@postDelayed
            }
            if (!clickByExactText(menuRoot, listOf("المزيد", "More"))) {
                performGlobalAction(GLOBAL_ACTION_BACK)
                handler.postDelayed({ exitGroupToList() }, 500)
                return@postDelayed
            }
            handler.postDelayed({
                if (!isRunning || isPaused) return@postDelayed
                val subRoot = rootInActiveWindow ?: return@postDelayed exitGroupToList()
                if (!clickByExactText(subRoot, listOf("مسح محتوى الدردشة", "Clear chat"))) {
                    performGlobalAction(GLOBAL_ACTION_BACK)
                    handler.postDelayed({ exitGroupToList() }, 500)
                    return@postDelayed
                }
                handler.postDelayed({
                    if (!isRunning || isPaused) return@postDelayed
                    val dlgRoot = rootInActiveWindow ?: return@postDelayed exitGroupToList()
                    val cleared = clickDialogConfirmButton(
                        dlgRoot,
                        exactTargets = listOf("مسح الدردشة", "مسح", "Clear chat", "Clear"),
                        containsTargets = listOf("مسح الدردشة", "Clear chat")
                    )
                    if (cleared) {
                        val key = cpKey(currentGroupName)
                        val oldCp = db.getCheckpoint(key)
                        db.saveCheckpoint(
                            GroupCheckpoint(
                                groupName = key,
                                lastChecked = System.currentTimeMillis(),
                                lastFingerprint = "",
                                isCompleted = true,
                                closedSince = oldCp?.closedSince ?: 0L,
                                isPrivateChat = false,
                                lastListTime = currentGroupListTime
                            )
                        )
                    }
                    handler.postDelayed({ exitGroupToList() }, 800)
                }, 700)
            }, 600)
        }, 600)
    }

    private fun executeLeaveOrDeleteGroup(isKicked: Boolean) {
        val root = rootInActiveWindow ?: return exitGroupToList()

        if (isKicked && clickDialogConfirmButton(root, exactTargets = listOf("حذف المجموعة", "Delete group"))) {
            handler.postDelayed({
                if (!isRunning || isPaused) return@postDelayed
                val dlg = rootInActiveWindow
                if (dlg != null) {
                    clickDialogConfirmButton(dlg, exactTargets = listOf("حذف المجموعة", "حذف", "Delete group", "Delete"))
                }
                handler.postDelayed({ exitGroupToList() }, 900)
            }, 700)
            return
        }

        if (!clickMoreOptionsMenu(root)) return exitGroupToList()
        handler.postDelayed({
            if (!isRunning || isPaused) return@postDelayed
            val menuRoot = rootInActiveWindow ?: return@postDelayed exitGroupToList()
            if (!hasText(menuRoot, listOf("معلومات المجموعة", "Group info"))) {
                performGlobalAction(GLOBAL_ACTION_BACK)
                handler.postDelayed({ exitGroupToList() }, 500)
                return@postDelayed
            }
            if (clickByExactText(menuRoot, listOf("المزيد", "More"))) {
                handler.postDelayed({
                    if (!isRunning || isPaused) return@postDelayed
                    val subRoot = rootInActiveWindow ?: return@postDelayed exitGroupToList()
                    if (clickByExactText(subRoot, listOf("مغادرة المجموعة", "Exit group", "حذف المجموعة", "Delete group"))) {
                        handler.postDelayed({
                            if (!isRunning || isPaused) return@postDelayed
                            val dlg = rootInActiveWindow
                            if (dlg != null) {
                                clickDialogConfirmButton(
                                    dlg,
                                    exactTargets = listOf("مغادرة المجموعة", "مغادرة", "حذف المجموعة", "حذف", "Exit group", "Exit", "Delete group", "Delete")
                                )
                            }
                            handler.postDelayed({ exitGroupToList() }, 900)
                        }, 700)
                    } else exitGroupToList()
                }, 600)
            } else exitGroupToList()
        }, 600)
    }

    private fun exitGroupToList() {
        if (!isRunning) return
        phase = Phase.LIST_SCAN
        updateFloatingStatus()
        val root = rootInActiveWindow
        if (root != null && isChatListOrArchivedScreen(root)) {
            handler.postDelayed({ tick() }, stepDelay())
            return
        }
        performGlobalAction(GLOBAL_ACTION_BACK)
        handler.postDelayed({ tick() }, stepDelay())
    }

    private fun isChatListOrArchivedScreen(root: AccessibilityNodeInfo): Boolean {
        val txt = collectAllText(root)
        val descs = collectAllContentDescriptions(root)

        val hasMainListMarkers =
            hasLabelNodeInBounds(root, listOf("المستجدات", "Updates", "المكالمات", "Calls"), minYRatio = 0.75f) ||
            descs.contains("دردشة جديدة", ignoreCase = true) ||
            descs.contains("New chat", ignoreCase = true)
        if (hasMainListMarkers) return true

        val hasArchivedHeader = hasLabelNodeInBounds(root, listOf("المؤرشفة", "Archived"), maxYRatio = 0.22f)
        if (hasArchivedHeader) {
            val hasChatScreenMarkers =
                txt.contains("مراسلة") ||
                txt.contains("Message") ||
                txt.contains("يمكن للمشرفين فقط") ||
                txt.contains("Only admins can send") ||
                txt.contains("لم تعد عضواً") ||
                txt.contains("لم تعد مشاركاً") ||
                descs.contains("إرفاق", ignoreCase = true) ||
                descs.contains("Attach", ignoreCase = true) ||
                descs.contains("محادثة صوتية", ignoreCase = true) ||
                descs.contains("Voice chat", ignoreCase = true)
            if (!hasChatScreenMarkers) return true
        }
        return false
    }

    private fun hasLabelNodeInBounds(
        node: AccessibilityNodeInfo?,
        labels: List<String>,
        maxYRatio: Float = 1.0f,
        minYRatio: Float = 0.0f
    ): Boolean {
        if (node == null) return false
        val t = node.text?.toString() ?: ""
        val desc = node.contentDescription?.toString() ?: ""
        if (matchesLabelWithOptionalCount(t, labels) || matchesLabelWithOptionalCount(desc, labels)) {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            val h = resources.displayMetrics.heightPixels.toFloat().coerceAtLeast(1f)
            val yRatio = rect.centerY() / h
            if (yRatio in minYRatio..maxYRatio) return true
        }
        for (i in 0 until node.childCount) {
            if (hasLabelNodeInBounds(node.getChild(i), labels, maxYRatio, minYRatio)) return true
        }
        return false
    }

    private fun isPrivateChatScreen(root: AccessibilityNodeInfo): Boolean {
        val txt = collectAllText(root)
        val descs = collectAllContentDescriptions(root)

        val hasGroupIndicators =
            txt.contains("، ") ||
            txt.contains("~ ") ||
            txt.contains("معلومات المجموعة") ||
            txt.contains("يمكن للمشرفين فقط") ||
            txt.contains("لم تعد عضواً") ||
            txt.contains("لم تعد مشاركاً") ||
            txt.contains("Group info") ||
            txt.contains("Only admins can send") ||
            descs.contains("محادثة صوتية") ||
            descs.contains("Voice chat")

        if (hasGroupIndicators) return false

        val hasPrivateCallButtons =
            descs.contains("مكالمة فيديو", ignoreCase = true) ||
            descs.contains("Video call", ignoreCase = true)

        val hasPrivateStatus =
            txt.contains("آخر ظهور") ||
            txt.contains("متصل الآن") ||
            txt.contains("يكتب...") ||
            txt.contains("حساب تجاري") ||
            txt.contains("last seen", ignoreCase = true) ||
            txt.contains("online", ignoreCase = true) ||
            txt.contains("Business account", ignoreCase = true)

        return hasPrivateCallButtons || hasPrivateStatus
    }

    private val listTimePattern = Regex(
        """^(?:\d{1,2}:\d{2}(?:\s*[صمAPMapm]{1,2})?|أمس|Yesterday|\d{1,4}[/\-\.]\d{1,2}[/\-\.]\d{1,4}|[٠-٩]{1,2}:[٠-٩]{2}(?:\s*[صم])?)$""",
        RegexOption.IGNORE_CASE
    )

    private fun extractListTimestampAndUnread(row: AccessibilityNodeInfo, lines: List<String>): Pair<String, Boolean> {
        var foundTime = ""
        for (idx in 1 until lines.size) {
            val clean = SmartEngine.cleanInvisibleChars(lines[idx]).trim()
            if (listTimePattern.matches(clean)) {
                foundTime = clean
                break
            }
        }
        val descSb = StringBuilder()
        collectContentDescriptions(row, descSb)
        val desc = descSb.toString()
        val hasUnread = desc.contains("غير مقروء", ignoreCase = true) ||
            desc.contains("unread", ignoreCase = true) ||
            lines.drop(1).any {
                val t = SmartEngine.cleanInvisibleChars(it).trim()
                t.matches(Regex("""^[\d٠-٩]{1,4}\+?$"""))
            }
        return foundTime to hasUnread
    }

    private fun findNextUnvisitedChat(root: AccessibilityNodeInfo): Triple<AccessibilityNodeInfo, String, String>? {
        val listNode = findScrollableList(root) ?: return null
        for (i in 0 until listNode.childCount) {
            val row = listNode.getChild(i) ?: continue
            if (!row.isClickable) continue
            val sb = StringBuilder()
            collectText(row, sb)
            val lines = sb.toString().lines().map { it.trim() }.filter { it.isNotBlank() }
            val firstLine = lines.firstOrNull() ?: continue
            if (matchesLabelWithOptionalCount(
                    firstLine,
                    listOf("المؤرشفة", "Archived", "الكل", "All", "غير مقروءة", "Unread", "المفضلة", "Favorites", "المجموعات", "Groups")
                )
            ) continue
            if (visitedInPhase.contains(firstLine)) continue

            // تخطي القروبات المستثناة (Ignore List) مباشرة من القائمة الخارجية
            if (db.isGroupIgnored(firstLine)) {
                visitedInPhase.add(firstLine)
                continue
            }

            val cp = db.getCheckpoint(cpKey(firstLine))
            if (cp != null && cp.isPrivateChat) continue

            val (listTime, hasUnread) = extractListTimestampAndUnread(row, lines)
            // التخطي السريع للقروبات الهادئة التي اكتمل فحصها ولم تصلها رسائل جديدة منذ آخر جولة
            if (cp != null && cp.isCompleted && !hasUnread &&
                cp.lastListTime.isNotEmpty() && listTime.isNotEmpty() && cp.lastListTime == listTime
            ) {
                visitedInPhase.add(firstLine)
                continue
            }

            return Triple(row, firstLine, listTime)
        }
        return null
    }

    private fun buildMessageFingerprint(raw: String): String {
        val clean = SmartEngine.cleanInvisibleChars(raw)
            .replace(Regex("""\s+"""), " ")
            .trim()
        if (clean.length < 8) return ""
        val ignoreMarkers = listOf(
            "رسائل غير مقروءة", "رسالة غير مقروءة", "unread message",
            "الرسائل والمكالمات مشفرة", "Messages and calls are end-to-end encrypted"
        )
        if (ignoreMarkers.any { clean.contains(it, ignoreCase = true) }) return ""
        return clean.take(80)
    }

    private fun scanVisibleMessages(root: AccessibilityNodeInfo, runId: Long): Int {
        var added = 0
        val saudiOnly = isSaudiOnlyFilter()
        traverseMessages(root) { txt ->
            if (SmartEngine.containsWhatsAppLink(txt)) {
                added += SmartEngine.processMessageBlock(db, txt, runId, saudiOnly, sourceGroup = currentGroupName, whitelistEnabled = isWhitelistEnabled())
            }
        }
        return added
    }

    private data class ScanResult(
        val added: Int,
        val hitCheckpoint: Boolean,
        val latestFp: String,
        val screenSignature: String,
        val reachedTopBanner: Boolean
    )

    private fun isTopOfGroupBanner(text: String): Boolean {
        val topMarkers = listOf(
            "الرسائل والمكالمات مشفرة",
            "Messages and calls are end-to-end encrypted",
            "أنشأت المجموعة",
            "أنشأ المجموعة",
            "created group",
            "created this group"
        )
        return topMarkers.any { text.contains(it, ignoreCase = true) }
    }

    private fun inspectScreen(root: AccessibilityNodeInfo, targetFp: String, extractLinks: Boolean): ScanResult {
        var added = 0
        var hit = false
        var latestFp = ""
        var reachedTop = false
        val sigBuilder = StringBuilder()
        val saudiOnly = isSaudiOnlyFilter()

        traverseMessages(root) { txt ->
            if (isTopOfGroupBanner(txt)) reachedTop = true
            val compact = SmartEngine.cleanInvisibleChars(txt).replace(Regex("""\s+"""), " ").trim()
            if (compact.isNotEmpty()) {
                sigBuilder.append(compact.take(50)).append("|")
            }
            val fp = buildMessageFingerprint(txt)
            if (fp.isNotEmpty()) {
                // العناصر مرتبة من الأعلى (الأقدم) إلى الأسفل (الأحدث)، لذا آخر قيمة تمثل أحدث رسالة بالأسفل
                latestFp = fp
                if (targetFp.isNotEmpty() && fp == targetFp) hit = true
            }
            if (extractLinks && SmartEngine.containsWhatsAppLink(txt)) {
                added += SmartEngine.processMessageBlock(db, txt, currentRunId, saudiOnly, sourceGroup = currentGroupName, whitelistEnabled = isWhitelistEnabled())
            }
        }
        // فحص احتياطي لكامل نص الشاشة (بدون ترويسة القروب العلوية حتى لا تمنع أرقام الأعضاء الالتقاط)
        if (extractLinks) {
            val fullScreenText = collectAllText(root)
            if (SmartEngine.containsWhatsAppLink(fullScreenText)) {
                added += SmartEngine.processMessageBlock(
                    db = db,
                    blockText = fullScreenText,
                    runId = currentRunId,
                    saudiOnly = false,
                    sourceGroup = currentGroupName,
                    whitelistEnabled = isWhitelistEnabled()
                )
            }
        }
        return ScanResult(added, hit, latestFp, sigBuilder.toString(), reachedTop)
    }

    // قراءة كل عناصر الرسالة: النص الأساسي + وصف الصور + بطاقات معاينة الروابط (text + contentDescription)
    private fun traverseMessages(root: AccessibilityNodeInfo?, onBlock: (String) -> Unit) {
        val listNode = findScrollableList(root) ?: return
        for (i in 0 until listNode.childCount) {
            val item = listNode.getChild(i) ?: continue
            val sb = StringBuilder()
            collectMessageNodeRichText(item, sb)
            val txt = sb.toString()
            if (txt.isNotBlank()) onBlock(txt)
        }
    }

    private fun collectMessageNodeRichText(node: AccessibilityNodeInfo?, sb: StringBuilder) {
        if (node == null) return
        val t = node.text?.toString()?.trim()
        val d = node.contentDescription?.toString()?.trim()
        if (!t.isNullOrBlank()) sb.append(t).append("\n")
        if (!d.isNullOrBlank() && d != t && (d.contains("whatsapp.com", ignoreCase = true) || d.length > 12)) {
            sb.append(d).append("\n")
        }
        for (i in 0 until node.childCount) {
            collectMessageNodeRichText(node.getChild(i), sb)
        }
    }

    private fun isInviteCardAlreadySeenGlobally(key: String): Boolean {
        val set = prefs().getStringSet("seen_invite_cards", emptySet()) ?: emptySet()
        return key in set
    }

    private fun markInviteCardSeenGlobally(key: String) {
        val current = (prefs().getStringSet("seen_invite_cards", emptySet()) ?: emptySet()).toMutableSet()
        if (current.size > 500) {
            current.clear()
        }
        current.add(key)
        prefs().edit().putStringSet("seen_invite_cards", current).apply()
    }

    private fun isInviteCardTitleAlreadyInDb(cardText: String): Boolean {
        val lines = cardText.lines().map { it.trim() }.filter { line ->
            line.length in 4..70 &&
                !line.contains("دعوة للانضمام") &&
                !line.contains("الانضمام إلى المجموعة") &&
                !line.contains("عرض المجموعة") &&
                !line.contains("عرض القناة") &&
                !line.contains("متابعة القناة") &&
                !line.contains("Invite to group", ignoreCase = true) &&
                !line.contains("Join group", ignoreCase = true)
        }
        return lines.any { db.hasGroupName(it) }
    }

    private fun findUncopiedInviteCard(root: AccessibilityNodeInfo): Pair<AccessibilityNodeInfo, String>? {
        val listNode = findScrollableList(root) ?: return null
        val winTop = if (activeWindowBounds.height() > 100) activeWindowBounds.top.toFloat() else 0f
        val winH = if (activeWindowBounds.height() > 100) activeWindowBounds.height().toFloat() else resources.displayMetrics.heightPixels.toFloat()
        val rect = Rect()
        for (i in 0 until listNode.childCount) {
            val item = listNode.getChild(i) ?: continue
            val sb = StringBuilder()
            collectMessageNodeRichText(item, sb)
            val txt = sb.toString()
            val isInviteCard =
                txt.contains("دعوة للانضمام") ||
                txt.contains("الانضمام إلى المجموعة") ||
                txt.contains("عرض المجموعة") ||
                txt.contains("عرض القناة") ||
                txt.contains("متابعة القناة") ||
                txt.contains("Invite to group", ignoreCase = true) ||
                txt.contains("Join group", ignoreCase = true) ||
                txt.contains("View group", ignoreCase = true) ||
                txt.contains("View channel", ignoreCase = true)
            val hasTruncatedLink = SmartEngine.containsWhatsAppLink(txt) && (txt.contains("…") || txt.contains("..."))
            if (!isInviteCard && !hasTruncatedLink) continue
            // إذا كان الرابط النصي ظاهراً كاملاً وغير مقصوص، فقد تم التقاطه دون حاجة للنسخ
            if (!hasTruncatedLink && SmartEngine.containsWhatsAppLink(txt)) continue

            item.getBoundsInScreen(rect)
            // التأكد أن البطاقة داخل المنطقة المرئية الآمنة للشاشة
            if (rect.height() < dp(40) || rect.centerY() < winTop + winH * 0.14f || rect.centerY() > winTop + winH * 0.84f) continue

            // 1) إذا كان رابطاً مقصوصاً، نتحقق من بداية كود الدعوة في قاعدة البيانات؛ إن كان موجوداً نتجاهل نسخه تماماً
            if (hasTruncatedLink) {
                val partialMatch = Regex("""(?:chat\.whatsapp\.com/(?:invite/)?|whatsapp\.com/channel/)([A-Za-z0-9_-]{10,})""", RegexOption.IGNORE_CASE).find(txt)
                val prefix = partialMatch?.groupValues?.get(1) ?: ""
                if (prefix.length >= 10 && db.hasInviteCodePrefix(prefix)) continue
            }

            // 2) إذا كانت بطاقة دعوة واسم القروب بداخلها موجود مسبقاً في التطبيق أو سبق نسخها في أي قروب آخر، نتجاهل نسخها
            val key = buildMessageFingerprint(txt).ifEmpty { txt.trim().take(60) }
            if (key.isEmpty() || key in copiedInviteCardsInGroup || isInviteCardAlreadySeenGlobally(key)) continue
            if (isInviteCard && (isInviteCardTitleAlreadyInDb(txt) || SmartEngine.isBlacklisted(txt, db.getBlacklist()))) {
                markInviteCardSeenGlobally(key)
                continue
            }
            return Pair(item, key)
        }
        return null
    }

    private fun copyInviteCardViaLongPress(cardNode: AccessibilityNodeInfo) {
        isCopyingInviteCard = true
        val rect = Rect()
        cardNode.getBoundsInScreen(rect)
        val x = rect.centerX().toFloat()
        val y = rect.centerY().toFloat()

        // 1) الضغط المطوّل على بطاقة الدعوة لإظهار شريط النسخ العلوي
        performLongPressAt(x, y) {
            handler.postDelayed({
                try {
                if (!isRunning || isPaused) {
                    isCopyingInviteCard = false
                    return@postDelayed
                }
                val selRoot = rootInActiveWindow
                val copied = selRoot != null && (
                    clickByContentDesc(selRoot, listOf("نسخ", "Copy")) ||
                    clickByExactText(selRoot, listOf("نسخ", "Copy"))
                )
                if (copied) {
                    // 2) فتح الجسر الشفاف لجزء من الثانية لقراءة الرابط من الحافظة بشكل نظامي
                    handler.postDelayed({
                        try {
                            val bridge = Intent(this, ClipboardBridgeActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                                putExtra("run_id", currentRunId)
                                putExtra("source_group", currentGroupName)
                                putExtra("saudi_only", isSaudiOnlyFilter())
                                putExtra("whitelist_enabled", isWhitelistEnabled())
                            }
                            startActivity(bridge)
                        } catch (_: Exception) {}
                        handler.postDelayed({
                            isCopyingInviteCard = false
                            tick()
                        }, 650L)
                    }, 260L)
                } else {
                    // إلغاء التحديد فقط إذا كان شريط التحديد ظاهراً فعلاً (حتى لا يخرج من القروب بالخطأ)
                    if (selRoot != null && (
                            clickByContentDesc(selRoot, listOf("التنقل إلى أعلى", "رجوع", "Navigate up", "Back")) ||
                            collectAllText(selRoot).contains("1")
                        )) {
                        // تم إلغاء التحديد بأمان
                    }
                    handler.postDelayed({
                        isCopyingInviteCard = false
                        tick()
                    }, 450L)
                }
                } catch (_: Throwable) {
                    isCopyingInviteCard = false
                    if (isRunning && !isPaused) handler.postDelayed({ tick() }, 600L)
                }
            }, 480L)
        }
    }

    private fun performLongPressAt(x: Float, y: Float, onDone: () -> Unit) {
        val dm = resources.displayMetrics
        val safeX = x.coerceIn(2f, (dm.widthPixels - 2).coerceAtLeast(10).toFloat())
        val safeY = y.coerceIn(2f, (dm.heightPixels - 2).coerceAtLeast(10).toFloat())
        try {
            val path = Path().apply { moveTo(safeX, safeY) }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 620L))
                .build()
            val dispatched = dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) { onDone() }
                override fun onCancelled(gestureDescription: GestureDescription?) { onDone() }
            }, null)
            if (!dispatched) onDone()
        } catch (_: Throwable) {
            onDone()
        }
    }

    private fun clickMoreOptionsMenu(root: AccessibilityNodeInfo): Boolean {
        val targets = listOf("المزيد من الخيارات", "خيارات إضافية", "More options")
        return clickByContentDesc(root, targets)
    }

    private fun clickByContentDesc(node: AccessibilityNodeInfo?, targets: List<String>): Boolean {
        if (node == null) return false
        val desc = node.contentDescription?.toString()?.trim() ?: ""
        if (targets.any { desc.contains(it, ignoreCase = true) }) {
            return clickNodeOrParent(node)
        }
        for (i in 0 until node.childCount) {
            if (clickByContentDesc(node.getChild(i), targets)) return true
        }
        return false
    }

    private fun clickByExactText(node: AccessibilityNodeInfo?, targets: List<String>): Boolean {
        if (node == null) return false
        val t = node.text?.toString()?.trim() ?: ""
        val desc = node.contentDescription?.toString()?.trim() ?: ""
        val matched = (t.isNotEmpty() && targets.any { t.equals(it, ignoreCase = true) }) ||
            (desc.isNotEmpty() && targets.any { desc.equals(it, ignoreCase = true) })
        if (matched) {
            if (clickNodeOrParent(node)) return true
        }
        for (i in 0 until node.childCount) {
            if (clickByExactText(node.getChild(i), targets)) return true
        }
        return false
    }

    private fun matchesLabelWithOptionalCount(raw: String, labels: List<String>): Boolean {
        val clean = SmartEngine.cleanInvisibleChars(raw).trim()
        if (clean.isEmpty()) return false
        val countToken = """[\(\[]?[\d٠-٩۰-۹]+\+?[\)\]]?"""
        return labels.any { label ->
            if (clean.equals(label, ignoreCase = true)) return@any true
            val escaped = Regex.escape(label)
            val afterRegex = Regex("""^$escaped[\s\u00A0]+$countToken$""", RegexOption.IGNORE_CASE)
            val beforeRegex = Regex("""^$countToken[\s\u00A0]+$escaped$""", RegexOption.IGNORE_CASE)
            afterRegex.matches(clean) || beforeRegex.matches(clean)
        }
    }

    private fun clickByLabelWithOptionalCount(
        node: AccessibilityNodeInfo?,
        labels: List<String>,
        maxYRatio: Float = 1.0f,
        minYRatio: Float = 0.0f
    ): Boolean {
        if (node == null) return false
        val t = node.text?.toString() ?: ""
        val desc = node.contentDescription?.toString() ?: ""
        val matched = matchesLabelWithOptionalCount(t, labels) || matchesLabelWithOptionalCount(desc, labels)
        if (matched) {
            var inBounds = true
            if (maxYRatio < 1.0f || minYRatio > 0.0f) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                val h = resources.displayMetrics.heightPixels.toFloat().coerceAtLeast(1f)
                val centerYRatio = rect.centerY() / h
                if (centerYRatio > maxYRatio || centerYRatio < minYRatio) {
                    inBounds = false
                }
            }
            if (inBounds && clickNodeOrParent(node)) return true
        }
        for (i in 0 until node.childCount) {
            if (clickByLabelWithOptionalCount(node.getChild(i), labels, maxYRatio, minYRatio)) return true
        }
        return false
    }

    private fun isCheckableOrCheckboxText(node: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 3) {
            val cls = cur.className?.toString() ?: ""
            if (cur.isCheckable ||
                cls.contains("CheckBox", ignoreCase = true) ||
                cls.contains("CompoundButton", ignoreCase = true) ||
                cls.contains("Switch", ignoreCase = true) ||
                cls.contains("RadioButton", ignoreCase = true)
            ) {
                return true
            }
            cur = cur.parent
            depth++
        }
        val t = (node.text?.toString() ?: "").lowercase()
        val excludedCheckboxWords = listOf("وسائط", "الوسائط", "بنجمة", "المعرض", "media", "starred", "gallery")
        return excludedCheckboxWords.any { t.contains(it) }
    }

    private fun clickDialogConfirmButton(
        root: AccessibilityNodeInfo?,
        exactTargets: List<String>,
        containsTargets: List<String> = emptyList()
    ): Boolean {
        if (root == null) return false
        if (findAndClickConfirmNode(root, exactTargets, exactMode = true)) return true
        if (containsTargets.isNotEmpty()) {
            if (findAndClickConfirmNode(root, containsTargets, exactMode = false)) return true
        }
        return false
    }

    private fun findAndClickConfirmNode(
        node: AccessibilityNodeInfo?,
        targets: List<String>,
        exactMode: Boolean
    ): Boolean {
        if (node == null) return false
        val t = node.text?.toString()?.trim() ?: ""
        val desc = node.contentDescription?.toString()?.trim() ?: ""
        if (!isCheckableOrCheckboxText(node)) {
            val matched = if (exactMode) {
                (t.isNotEmpty() && targets.any { t.equals(it, ignoreCase = true) }) ||
                    (desc.isNotEmpty() && targets.any { desc.equals(it, ignoreCase = true) })
            } else {
                (t.isNotEmpty() && targets.any { t.contains(it, ignoreCase = true) })
            }
            if (matched && clickNonCheckableNodeOrParent(node)) return true
        }
        for (i in 0 until node.childCount) {
            if (findAndClickConfirmNode(node.getChild(i), targets, exactMode)) return true
        }
        return false
    }

    private fun clickNonCheckableNodeOrParent(node: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = node
        while (cur != null) {
            if (cur.isClickable) {
                val cls = cur.className?.toString() ?: ""
                if (cur.isCheckable ||
                    cls.contains("CheckBox", ignoreCase = true) ||
                    cls.contains("CompoundButton", ignoreCase = true)
                ) {
                    return false
                }
                return cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            cur = cur.parent
        }
        return false
    }

    private fun clickByExactOrContains(node: AccessibilityNodeInfo?, targets: List<String>): Boolean {
        if (node == null) return false
        val t = node.text?.toString() ?: ""
        if (t.isNotBlank() && targets.any { t.contains(it, ignoreCase = true) }) {
            if (clickNodeOrParent(node)) return true
        }
        for (i in 0 until node.childCount) {
            if (clickByExactOrContains(node.getChild(i), targets)) return true
        }
        return false
    }

    private fun hasText(root: AccessibilityNodeInfo, targets: List<String>): Boolean {
        val all = collectAllText(root)
        return targets.any { all.contains(it, ignoreCase = true) }
    }

    private fun clickNodeOrParent(node: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = node
        while (cur != null) {
            if (cur.isClickable) return cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            cur = cur.parent
        }
        return false
    }

    private fun collectListNodes(node: AccessibilityNodeInfo?, out: MutableList<AccessibilityNodeInfo>) {
        if (node == null) return
        val cls = node.className?.toString() ?: ""
        if (cls.contains("RecyclerView") || cls.contains("ListView")) {
            out.add(node)
        }
        for (i in 0 until node.childCount) {
            collectListNodes(node.getChild(i), out)
        }
    }

    private fun findScrollableList(root: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (root == null) return null
        val candidates = mutableListOf<AccessibilityNodeInfo>()
        collectListNodes(root, candidates)
        if (candidates.isEmpty()) return null

        val screenHeight = resources.displayMetrics.heightPixels.coerceAtLeast(1)
        val minMainHeight = (screenHeight * 0.35f).toInt()
        val rect = Rect()

        var bestTall: AccessibilityNodeInfo? = null
        var bestTallHeight = -1
        var bestAny: AccessibilityNodeInfo? = null
        var bestAnyHeight = -1

        for (node in candidates) {
            node.getBoundsInScreen(rect)
            val h = rect.height()
            val w = rect.width()
            if (h <= 0 || w <= 0) continue

            if (h > bestAnyHeight) {
                bestAnyHeight = h
                bestAny = node
            }
            if (h >= minMainHeight && h > bestTallHeight) {
                bestTallHeight = h
                bestTall = node
            }
        }
        return bestTall ?: bestAny
    }

    // تمرير متداخل وهادئ (highOverlap = true -> تداخل ~38%) أو تمرير سريع (fast = true للصعود للبداية)
    private fun performSwipe(
        isUp: Boolean,
        highOverlap: Boolean,
        fast: Boolean = false,
        turbo: Boolean = false,
        onDone: () -> Unit
    ) {
        val dm = resources.displayMetrics
        val winLeft = if (activeWindowBounds.width() > 100) activeWindowBounds.left.toFloat() else 0f
        val winTop = if (activeWindowBounds.height() > 100) activeWindowBounds.top.toFloat() else 0f
        val winW = if (activeWindowBounds.width() > 100) activeWindowBounds.width().toFloat() else dm.widthPixels.toFloat()
        val winH = if (activeWindowBounds.height() > 100) activeWindowBounds.height().toFloat() else dm.heightPixels.toFloat()

        val maxW = (dm.widthPixels - 2).coerceAtLeast(10).toFloat()
        val maxH = (dm.heightPixels - 2).coerceAtLeast(10).toFloat()
        val x = (winLeft + winW * 0.5f).coerceIn(2f, maxW)
        val rawStartY: Float
        val rawEndY: Float
        if (isUp) {
            rawStartY = winTop + winH * (if (turbo) 0.18f else if (highOverlap) 0.32f else 0.22f)
            rawEndY = winTop + winH * (if (turbo) 0.88f else if (highOverlap) 0.70f else 0.86f)
        } else {
            rawStartY = winTop + winH * (if (highOverlap) 0.72f else 0.80f)
            rawEndY = winTop + winH * (if (highOverlap) 0.34f else 0.18f)
        }
        val startY = rawStartY.coerceIn(2f, maxH)
        val endY = rawEndY.coerceIn(2f, maxH)
        val duration = when {
            turbo -> 95L
            fast -> 180L
            else -> 400L
        }
        try {
            val path = Path().apply { moveTo(x, startY); lineTo(x, endY) }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, duration))
                .build()
            val dispatched = dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) { onDone() }
                override fun onCancelled(gestureDescription: GestureDescription?) { onDone() }
            }, null)
            if (!dispatched) onDone()
        } catch (_: Throwable) {
            onDone()
        }
    }

    private fun collectAllText(root: AccessibilityNodeInfo): String {
        val sb = StringBuilder()
        collectText(root, sb)
        return sb.toString()
    }

    private fun collectText(node: AccessibilityNodeInfo?, sb: StringBuilder, depth: Int = 0) {
        if (node == null || depth > 32) return
        if (!node.text.isNullOrBlank()) sb.append(node.text).append("\n")
        for (i in 0 until node.childCount) collectText(node.getChild(i), sb, depth + 1)
    }

    private fun collectAllContentDescriptions(root: AccessibilityNodeInfo): String {
        val sb = StringBuilder()
        collectContentDescriptions(root, sb)
        return sb.toString()
    }

    private fun collectContentDescriptions(node: AccessibilityNodeInfo?, sb: StringBuilder, depth: Int = 0) {
        if (node == null || depth > 32) return
        if (!node.contentDescription.isNullOrBlank()) sb.append(node.contentDescription).append("\n")
        for (i in 0 until node.childCount) collectContentDescriptions(node.getChild(i), sb, depth + 1)
    }
}
