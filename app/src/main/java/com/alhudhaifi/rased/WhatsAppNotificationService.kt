package com.alhudhaifi.rased

import android.app.Notification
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

        val extras = sbn.notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString() ?: ""

        val combined = "$title\n$bigText\n$text"
        if (combined.contains("whatsapp.com", ignoreCase = true)) {
            SmartEngine.processMessageBlock(db, combined)
        }

        val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
        if (lines != null) {
            for (line in lines) {
                val s = line.toString()
                if (s.contains("whatsapp.com", ignoreCase = true)) {
                    SmartEngine.processMessageBlock(db, "$title\n$s")
                }
            }
        }
    }
}
