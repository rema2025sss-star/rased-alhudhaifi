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
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs

class WhatsAppAccessibilityService : AccessibilityService() {

    companion object {
        const val PKG_MESSENGER = "com.whatsapp"
        const val PKG_BUSINESS = "com.whatsapp.w4b"
        var instance: WhatsAppAccessibilityService? = null
        var isRunning = false
        var onStatusChanged: ((Boolean) -> Unit)? = null
    }

    private lateinit var db: DatabaseHelper
    private val handler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var floatingStopView: TextView? = null
    private var floatingParams: WindowManager.LayoutParams? = null

    private val targetPackages = ArrayDeque<String>()
    private var currentPackage = PKG_MESSENGER
    private var currentRunId: Long = 0
    private var phase = Phase.IDLE
    private var inArchivedMode = false
    private var returnedToAllTab = false
    private var archiveSearchSwipes = 0
    private var wrongPackageTicks = 0
    private var readMoreClicksOnScreen = 0
    private val visitedInPhase = HashSet<String>()
    private var currentGroupName = ""
    private var scrollsInGroup = 0
    private var lastScreenSignature = ""
    private var unchangedScreenScrolls = 0
    private var emptyListScrolls = 0
    private var totalFoundThisRun = 0
    private var firstFingerprintInGroup = ""

    enum class Phase { IDLE, SELECT_GROUPS_TAB, LIST_SCAN, IN_GROUP, PREPARE_ARCHIVED }

    private fun prefs() = getSharedPreferences("rased_prefs", Context.MODE_PRIVATE)
    private fun stepDelay(): Long = when (prefs().getInt("speed_level", 1)) {
        0 -> 750L
        2 -> 1800L
        else -> 1200L
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun cpKey(title: String): String {
        val prefix = if (currentPackage == PKG_BUSINESS) "W4B" else "WA"
        return "$prefix:$title"
    }

    private fun pkgLabel(pkg: String): String =
        if (pkg == PKG_BUSINESS) "واتساب الأعمال" else "واتساب ماسنجر"

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        db = DatabaseHelper.getInstance(this)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
    }

    override fun onDestroy() {
        super.onDestroy()
        stopAutopilot(null)
        instance = null
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val evtPkg = event?.packageName?.toString() ?: return
        if (evtPkg != PKG_MESSENGER && evtPkg != PKG_BUSINESS) return
        if (!isRunning && event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            val root = rootInActiveWindow ?: return
            scanVisibleMessages(root, runId = 0)
        }
    }

    override fun onInterrupt() {
        stopAutopilot("تم إيقاف الطيار الآلي مؤقتاً")
    }

    // --- الزر العائم الفوري لإيقاف الطيار الآلي فوق شاشة واتساب ---
    private fun showFloatingStopButton() {
        handler.post {
            if (floatingStopView != null) {
                updateFloatingCount()
                return@post
            }
            val wm = windowManager ?: (getSystemService(Context.WINDOW_SERVICE) as WindowManager)
            windowManager = wm
            val dm = resources.displayMetrics

            val btn = TextView(this).apply {
                text = "⏹ إيقاف ($totalFoundThisRun)"
                setTextColor(Color.WHITE)
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(9), dp(14), dp(9))
                elevation = dp(6).toFloat()
                background = GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(Color.parseColor("#1E3A8A"), Color.parseColor("#DC2626"))
                ).apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(26).toFloat()
                    setStroke(dp(1), Color.parseColor("#CC93C5FD"))
                }
            }

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.LEFT
                x = dm.widthPixels - dp(130)
                y = (dm.heightPixels * 0.42f).toInt()
            }

            var initialX = 0
            var initialY = 0
            var initialTouchX = 0f
            var initialTouchY = 0f
            var isDragging = false

            btn.setOnTouchListener { view: View, event: MotionEvent ->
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
                        if (abs(dx) > dp(6) || abs(dy) > dp(6)) {
                            isDragging = true
                            val maxX = (dm.widthPixels - view.width).coerceAtLeast(0)
                            val maxY = (dm.heightPixels - view.height).coerceAtLeast(0)
                            params.x = (initialX + dx).coerceIn(0, maxX)
                            params.y = (initialY + dy).coerceIn(dp(40), maxY)
                            try {
                                wm.updateViewLayout(view, params)
                            } catch (_: Exception) {}
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!isDragging) {
                            view.performClick()
                            stopAutopilot("⏹️ تم إيقاف الطيار الآلي فوراً (تم سحب $totalFoundThisRun رابط)")
                        }
                        true
                    }
                    else -> false
                }
            }

            try {
                wm.addView(btn, params)
                floatingStopView = btn
                floatingParams = params
            } catch (_: Exception) {}
        }
    }

    private fun updateFloatingCount() {
        handler.post {
            floatingStopView?.text = "⏹ إيقاف ($totalFoundThisRun)"
        }
    }

    private fun removeFloatingStopButton() {
        handler.post {
            val view = floatingStopView ?: return@post
            try {
                windowManager?.removeView(view)
            } catch (_: Exception) {}
            floatingStopView = null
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
        onStatusChanged?.invoke(true)
        currentRunId = System.currentTimeMillis()
        prefs().edit().putLong("last_run_id", currentRunId).apply()
        totalFoundThisRun = 0
        targetPackages.clear()
        targetPackages.addAll(installed)

        showFloatingStopButton()
        launchNextPackage()
    }

    private fun launchNextPackage() {
        if (!isRunning) return
        if (targetPackages.isEmpty()) {
            SmartEngine.retryPendingNames(db)
            stopAutopilot("✅ اكتملت الجولة الشاملة! تم استخراج $totalFoundThisRun رابط جديد.")
            return
        }

        currentPackage = targetPackages.removeFirst()
        inArchivedMode = false
        returnedToAllTab = false
        archiveSearchSwipes = 0
        wrongPackageTicks = 0
        readMoreClicksOnScreen = 0
        visitedInPhase.clear()
        emptyListScrolls = 0
        scrollsInGroup = 0
        lastScreenSignature = ""
        unchangedScreenScrolls = 0
        firstFingerprintInGroup = ""
        phase = Phase.SELECT_GROUPS_TAB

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
        phase = Phase.IDLE
        targetPackages.clear()
        handler.removeCallbacksAndMessages(null)
        removeFloatingStopButton()
        if (wasRunning) onStatusChanged?.invoke(false)
        if (!msg.isNullOrBlank()) {
            handler.post { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }
        }
    }

    private fun tick() {
        if (!isRunning) return
        val root = rootInActiveWindow ?: run {
            handler.postDelayed({ tick() }, stepDelay())
            return
        }

        val activePkg = root.packageName?.toString() ?: ""
        if (activePkg != currentPackage) {
            wrongPackageTicks++
            if (wrongPackageTicks >= 4) {
                db.addAlert(
                    "توقف الطيار الآلي تلقائياً",
                    "تم الخروج من ${pkgLabel(currentPackage)} أثناء الجولة؛ تم الإيقاف لحماية شاشتك وسيُستكمل من نفس النقطة عند إعادة التشغيل."
                )
                stopAutopilot("⏸️ تم إيقاف الطيار الآلي تلقائياً بعد الخروج من واتساب")
                return
            }
            handler.postDelayed({ tick() }, 1000L)
            return
        }
        wrongPackageTicks = 0

        when (phase) {
            Phase.SELECT_GROUPS_TAB -> {
                // مطابقة شريحة "المجموعات" مع أو بدون عدّاد (مثل: المجموعات أو المجموعات 5) في أعلى الشاشة
                if (!clickByLabelWithOptionalCount(root, listOf("المجموعات", "Groups"), maxYRatio = 0.35f)) {
                    clickByLabelWithOptionalCount(root, listOf("المجموعات", "Groups"))
                }
                phase = Phase.LIST_SCAN
                handler.postDelayed({ tick() }, stepDelay())
            }

            Phase.LIST_SCAN -> {
                val next = findNextUnvisitedChat(root)
                if (next != null) {
                    val (node, title) = next
                    visitedInPhase.add(title)
                    currentGroupName = title
                    scrollsInGroup = 0
                    lastScreenSignature = ""
                    unchangedScreenScrolls = 0
                    readMoreClicksOnScreen = 0
                    firstFingerprintInGroup = ""
                    emptyListScrolls = 0
                    phase = Phase.IN_GROUP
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
                            // مطابقة تبويب "الدردشات" بالأسفل (مع أو بدون عدّاد غير مقروء) للعودة السريعة لأعلى القائمة
                            if (!clickByLabelWithOptionalCount(root, listOf("الدردشات", "Chats"), minYRatio = 0.75f)) {
                                clickByLabelWithOptionalCount(root, listOf("الدردشات", "Chats"))
                            }
                            handler.postDelayed({ tick() }, stepDelay())
                        } else {
                            performGlobalAction(GLOBAL_ACTION_BACK)
                            handler.postDelayed({ launchNextPackage() }, 900)
                        }
                    } else {
                        performSwipe(isUp = false, overlap = true) {
                            handler.postDelayed({ tick() }, stepDelay())
                        }
                    }
                }
            }

            Phase.PREPARE_ARCHIVED -> {
                // 1) مطابقة زر "المؤرشفة" (مع أو بدون عدّاد مثل: المؤرشفة 3)
                if (clickByLabelWithOptionalCount(root, listOf("المؤرشفة", "Archived"))) {
                    phase = Phase.LIST_SCAN
                    handler.postDelayed({ tick() }, stepDelay())
                    return
                }

                // 2) مطابقة شريحة "الكل" في أعلى الشاشة (تمنع الضغط الخاطئ على Calls أو أسماء القروبات)
                if (!returnedToAllTab) {
                    val switched = clickByLabelWithOptionalCount(root, listOf("الكل", "All"), maxYRatio = 0.35f) ||
                        clickByExactText(root, listOf("الكل", "All"))
                    if (switched) {
                        returnedToAllTab = true
                        handler.postDelayed({ tick() }, stepDelay())
                        return
                    }
                }

                // 3) التمرير السريع للأعلى لإظهار شريط الفلاتر وزر "المؤرشفة"
                archiveSearchSwipes++
                if (archiveSearchSwipes <= 8) {
                    performSwipe(isUp = true, overlap = false) {
                        handler.postDelayed({ tick() }, 650)
                    }
                } else {
                    launchNextPackage()
                }
            }

            Phase.IN_GROUP -> {
                if (isPrivateChatScreen(root)) {
                    db.saveCheckpoint(
                        GroupCheckpoint(
                            cpKey(currentGroupName),
                            System.currentTimeMillis(),
                            "",
                            true,
                            0,
                            isPrivateChat = true
                        )
                    )
                    phase = Phase.LIST_SCAN
                    performGlobalAction(GLOBAL_ACTION_BACK)
                    handler.postDelayed({ tick() }, 600)
                    return
                }

                // الضغط على "قراءة المزيد" ثم الانتظار 500ms حتى يتمدد النص قبل سحب الروابط
                if (readMoreClicksOnScreen < 2 && clickByExactOrContains(root, listOf("قراءة المزيد", "Read more"))) {
                    readMoreClicksOnScreen++
                    handler.postDelayed({ tick() }, 500L)
                    return
                }

                val cp = db.getCheckpoint(cpKey(currentGroupName))
                val scanResult = scanVisibleMessagesWithCheckpoint(root, cp?.lastFingerprint ?: "")
                if (scanResult.added > 0) {
                    totalFoundThisRun += scanResult.added
                    updateFloatingCount()
                }
                if ((scrollsInGroup == 0 || firstFingerprintInGroup.isEmpty()) && scanResult.latestFp.isNotEmpty()) {
                    firstFingerprintInGroup = scanResult.latestFp
                }

                // كشف الوصول الحقيقي لأول رسالة في القروب (عدم تغيّر محتوى الشاشة بعد التمرير أو ظهور رسالة التشفير/الإنشاء)
                if (scanResult.screenSignature.isNotEmpty() && scanResult.screenSignature == lastScreenSignature) {
                    unchangedScreenScrolls++
                } else {
                    lastScreenSignature = scanResult.screenSignature
                    unchangedScreenScrolls = 0
                }

                val reachedGroupTop = scanResult.reachedTopBanner || unchangedScreenScrolls >= 2
                if (scanResult.hitCheckpoint || reachedGroupTop) {
                    finishCurrentGroup(root)
                } else {
                    scrollsInGroup++
                    readMoreClicksOnScreen = 0
                    performSwipe(isUp = true, overlap = true) {
                        handler.postDelayed({ tick() }, stepDelay())
                    }
                }
            }

            Phase.IDLE -> {}
        }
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

        db.saveCheckpoint(
            GroupCheckpoint(
                groupName = key,
                lastChecked = now,
                lastFingerprint = firstFingerprintInGroup,
                isCompleted = true,
                closedSince = closedSince,
                isPrivateChat = false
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
            if (!isRunning) return@postDelayed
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
                if (!isRunning) return@postDelayed
                val subRoot = rootInActiveWindow ?: return@postDelayed exitGroupToList()
                if (!clickByExactText(subRoot, listOf("مسح محتوى الدردشة", "Clear chat"))) {
                    performGlobalAction(GLOBAL_ACTION_BACK)
                    handler.postDelayed({ exitGroupToList() }, 500)
                    return@postDelayed
                }
                handler.postDelayed({
                    if (!isRunning) return@postDelayed
                    val dlgRoot = rootInActiveWindow ?: return@postDelayed exitGroupToList()
                    // زر التأكيد فقط مع تجاهل مربعات الاختيار (يدعم الحجم المتغير مثل: مسح الدردشة (١٢ كيلوبايت))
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
                                isPrivateChat = false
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
                if (!isRunning) return@postDelayed
                val dlg = rootInActiveWindow
                if (dlg != null) {
                    // مطابقة تامة لزر التأكيد فقط وتجاهل مربع اختيار "حذف الوسائط من المعرض"
                    clickDialogConfirmButton(dlg, exactTargets = listOf("حذف المجموعة", "حذف", "Delete group", "Delete"))
                }
                handler.postDelayed({ exitGroupToList() }, 900)
            }, 700)
            return
        }

        if (!clickMoreOptionsMenu(root)) return exitGroupToList()
        handler.postDelayed({
            if (!isRunning) return@postDelayed
            val menuRoot = rootInActiveWindow ?: return@postDelayed exitGroupToList()
            if (!hasText(menuRoot, listOf("معلومات المجموعة", "Group info"))) {
                performGlobalAction(GLOBAL_ACTION_BACK)
                handler.postDelayed({ exitGroupToList() }, 500)
                return@postDelayed
            }
            if (clickByExactText(menuRoot, listOf("المزيد", "More"))) {
                handler.postDelayed({
                    if (!isRunning) return@postDelayed
                    val subRoot = rootInActiveWindow ?: return@postDelayed exitGroupToList()
                    if (clickByExactText(subRoot, listOf("مغادرة المجموعة", "Exit group", "حذف المجموعة", "Delete group"))) {
                        handler.postDelayed({
                            if (!isRunning) return@postDelayed
                            val dlg = rootInActiveWindow
                            if (dlg != null) {
                                // مطابقة تامة لزر التأكيد فقط وتجاهل مربعات الاختيار (مثل: حذف الوسائط)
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
        val root = rootInActiveWindow
        // إذا كان واتساب قد عاد تلقائياً لقائمة الدردشات أو المؤرشفة (مثلاً بعد حذف المجموعة)، لا نضغط رجوع مرة إضافية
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

    private fun findNextUnvisitedChat(root: AccessibilityNodeInfo): Pair<AccessibilityNodeInfo, String>? {
        val listNode = findScrollableList(root) ?: return null
        for (i in 0 until listNode.childCount) {
            val row = listNode.getChild(i) ?: continue
            if (!row.isClickable) continue
            val sb = StringBuilder()
            collectText(row, sb)
            val firstLine = sb.toString().lines().firstOrNull { it.isNotBlank() }?.trim() ?: continue
            if (matchesLabelWithOptionalCount(
                    firstLine,
                    listOf("المؤرشفة", "Archived", "الكل", "All", "غير مقروءة", "Unread", "المفضلة", "Favorites", "المجموعات", "Groups")
                )
            ) continue
            if (visitedInPhase.contains(firstLine)) continue
            val cp = db.getCheckpoint(cpKey(firstLine))
            if (cp != null && cp.isPrivateChat) continue
            return Pair(row, firstLine)
        }
        return null
    }

    private fun buildMessageFingerprint(raw: String): String {
        val clean = raw
            .replace("\u200E", "")
            .replace("\u200F", "")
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
        traverseMessages(root) { txt ->
            if (txt.contains("whatsapp.com", ignoreCase = true)) {
                added += SmartEngine.processMessageBlock(db, txt, runId)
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

    private fun scanVisibleMessagesWithCheckpoint(root: AccessibilityNodeInfo, targetFp: String): ScanResult {
        var added = 0
        var hit = false
        var latestFp = ""
        var reachedTop = false
        val sigBuilder = StringBuilder()

        traverseMessages(root) { txt ->
            if (isTopOfGroupBanner(txt)) reachedTop = true
            val compact = txt.replace(Regex("""\s+"""), " ").trim()
            if (compact.isNotEmpty()) {
                sigBuilder.append(compact.take(50)).append("|")
            }
            val fp = buildMessageFingerprint(txt)
            if (fp.isNotEmpty()) {
                // العناصر مرتبة من الأعلى (الأقدم) إلى الأسفل (الأحدث)، لذا التحديث المستمر يلتقط بصمة أحدث رسالة بالأسفل
                latestFp = fp
                if (targetFp.isNotEmpty() && fp == targetFp) hit = true
            }
            if (txt.contains("whatsapp.com", ignoreCase = true)) {
                added += SmartEngine.processMessageBlock(db, txt, currentRunId)
            }
        }
        return ScanResult(added, hit, latestFp, sigBuilder.toString(), reachedTop)
    }

    private fun traverseMessages(root: AccessibilityNodeInfo?, onBlock: (String) -> Unit) {
        val listNode = findScrollableList(root) ?: return
        for (i in 0 until listNode.childCount) {
            val item = listNode.getChild(i) ?: continue
            val sb = StringBuilder()
            collectText(item, sb)
            val txt = sb.toString()
            if (txt.isNotBlank()) onBlock(txt)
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

    // مطابقة تامة للنص أو الوصف (للتبويبات والقوائم الثابتة مثل الكل، المجموعات، الدردشات، المؤرشفة، المزيد)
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

    // مطابقة النص مع عدّاد اختياري (مثل: "المجموعات" أو "المجموعات 5" أو "المجموعات ٥" أو "Groups 12+")
    private fun matchesLabelWithOptionalCount(raw: String, labels: List<String>): Boolean {
        val clean = raw
            .replace("\u200E", "")
            .replace("\u200F", "")
            .replace("\u202A", "")
            .replace("\u202B", "")
            .replace("\u202C", "")
            .trim()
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

    // الضغط على زر التأكيد في النوافذ المنبثقة فقط مع تجاهل مربعات الاختيار (مثل: حذف الوسائط / المميزة بنجمة)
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

    // اختيار أطول قائمة عمودية على الشاشة (> 35% من الارتفاع) لتجاهل شريط الفلاتر الأفقي في أعلى واتساب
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

    private fun performSwipe(isUp: Boolean, overlap: Boolean, onDone: () -> Unit) {
        val dm = resources.displayMetrics
        val x = dm.widthPixels / 2f
        val startY = if (isUp) dm.heightPixels * 0.25f else dm.heightPixels * 0.75f
        val endY = if (isUp) {
            dm.heightPixels * (if (overlap) 0.72f else 0.85f)
        } else {
            dm.heightPixels * (if (overlap) 0.30f else 0.15f)
        }
        val path = Path().apply { moveTo(x, startY); lineTo(x, endY) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 380))
            .build()
        dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) { onDone() }
            override fun onCancelled(gestureDescription: GestureDescription?) { onDone() }
        }, null)
    }

    private fun collectAllText(root: AccessibilityNodeInfo): String {
        val sb = StringBuilder()
        collectText(root, sb)
        return sb.toString()
    }

    private fun collectText(node: AccessibilityNodeInfo?, sb: StringBuilder) {
        if (node == null) return
        if (!node.text.isNullOrBlank()) sb.append(node.text).append("\n")
        for (i in 0 until node.childCount) collectText(node.getChild(i), sb)
    }

    private fun collectAllContentDescriptions(root: AccessibilityNodeInfo): String {
        val sb = StringBuilder()
        collectContentDescriptions(root, sb)
        return sb.toString()
    }

    private fun collectContentDescriptions(node: AccessibilityNodeInfo?, sb: StringBuilder) {
        if (node == null) return
        if (!node.contentDescription.isNullOrBlank()) sb.append(node.contentDescription).append("\n")
        for (i in 0 until node.childCount) collectContentDescriptions(node.getChild(i), sb)
    }
}
