package app.deltabudget

import android.app.Notification
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Bound by the system for as long as notification access is granted, which also keeps the app running. */
class PaymentListener : NotificationListenerService() {
    /** Brings the delta up to date the moment the phone is looked at, since alarms wait while it sleeps, and shows more once it is unlocked. */
    private val screenOn = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = Surfaces.refresh(context)
    }

    override fun onCreate() {
        super.onCreate()
        registerReceiver(screenOn, IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_USER_PRESENT) })
    }

    override fun onDestroy() {
        unregisterReceiver(screenOn)
        super.onDestroy()
    }

    override fun onListenerConnected() {
        // Catches what arrived while the app was not running.
        activeNotifications.orEmpty().sortedBy { it.postTime }.forEach(::handle)
        Surfaces.refresh(this)
    }

    override fun onListenerDisconnected() = requestRebind(component(this))

    override fun onNotificationPosted(sbn: StatusBarNotification) = handle(sbn)

    private fun handle(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val n = sbn.notification
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val extras = n.extras
        fun text(key: String) = extras.getCharSequence(key)?.toString()?.trim().orEmpty()
        val title = text(Notification.EXTRA_TITLE)
        val body = text(Notification.EXTRA_BIG_TEXT).ifEmpty { text(Notification.EXTRA_TEXT) }
        repo.onNotification(Note(sbn.packageName, appName(sbn.packageName), sbn.key, sbn.postTime, title, body))
    }

    private fun appName(pkg: String) = runCatching {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    companion object {
        fun component(context: Context) = ComponentName(context, PaymentListener::class.java)
    }
}
