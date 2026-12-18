package dev.androidshortcut.triggers

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Fires `on.notification({ app?, contains? })` once the user grants notification access. */
class NotificationTriggerService : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName || sbn.isOngoing) return
        val extras = sbn.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString() ?: ""
        TriggerManager.fire(this, "notification", mapOf("app" to sbn.packageName, "title" to title, "text" to text)) { t ->
            val app = t.str("app")
            val contains = t.str("contains")
            (app == null || app == sbn.packageName) &&
                (contains == null || title.contains(contains, ignoreCase = true) || text.contains(contains, ignoreCase = true))
        }
    }
}
