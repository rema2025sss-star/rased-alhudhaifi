package com.alhudhaifi.rased

import android.app.Notification
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class WhatsAppNotificationService : NotificationListenerService() {

    private lateinit var db: DatabaseHelper

    override fun onCreate() {
        super.onCreate()
        db = DatabaseHelper.getInstance(this)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        if (sbn.packageName != "com.whatsapp" && sbn.packageName != "com.whatsapp.w4b") return

        val prefs = getSharedPreferences("rased_prefs", Context.MODE_PRIVATE)
        val saudiOnly = prefs.getBoolean("saudi_only_filter", true)
        val whitelistEnabled = prefs.getBoolean("whitelist_enabled", false)

        val extras = sbn.notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString() ?: ""

        if (title.isNotBlank() && db.isGroupIgnored(title)) return

        val combined = "$title\n$bigText\n$text"
        if (SmartEngine.containsWhatsAppLink(combined)) {
            SmartEngine.processMessageBlock(db, combined, runId = 0, saudiOnly = saudiOnly, sourceGroup = title, whitelistEnabled = whitelistEnabled)
        }

        val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
        if (lines != null) {
            for (line in lines) {
                val s = line.toString()
                if (SmartEngine.containsWhatsAppLink(s)) {
                    SmartEngine.processMessageBlock(db, "$title\n$s", runId = 0, saudiOnly = saudiOnly, sourceGroup = title, whitelistEnabled = whitelistEnabled)
                }
            }
        }
    }
}
