package com.alhudhaifi.rased

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper

/**
 * نافذة شفافة فائقة السرعة لقراءة رابط بطاقة الدعوة من الحافظة بشكل نظامي على أندرويد 10+
 * ثم الإغلاق الفوري والعودة لواتساب لإكمال الفحص.
 */
class ClipboardBridgeActivity : Activity() {

    private var handled = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // مهلة أمان قصوى للإغلاق حتى لو لم يحصل التركيز
        Handler(Looper.getMainLooper()).postDelayed({
            if (!isFinishing) finish()
        }, 700L)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || handled) return
        handled = true

        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clipText = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString() ?: ""
            if (clipText.isNotBlank() && SmartEngine.containsWhatsAppLink(clipText)) {
                val db = DatabaseHelper.getInstance(this)
                val runId = intent.getLongExtra("run_id", 0L)
                val sourceGroup = intent.getStringExtra("source_group") ?: ""
                val saudiOnly = intent.getBooleanExtra("saudi_only", true)
                val whitelistEnabled = intent.getBooleanExtra("whitelist_enabled", false)
                val added = SmartEngine.processMessageBlock(
                    db = db,
                    blockText = clipText,
                    runId = runId,
                    saudiOnly = saudiOnly,
                    sourceGroup = sourceGroup,
                    whitelistEnabled = whitelistEnabled
                )
                if (added > 0) {
                    WhatsAppAccessibilityService.instance?.onExternalLinksAdded(added)
                }
            }
        } catch (_: Exception) {
        } finally {
            finish()
            overridePendingTransition(0, 0)
        }
    }
}
