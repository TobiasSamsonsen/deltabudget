package app.deltabudget

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import app.deltabudget.ui.MainActivity
import kotlin.math.roundToInt

/** The persistent notification and the widget. */
object Surfaces {
    private const val CHANNEL = "delta"
    private const val NOTIFICATION_ID = 1

    fun createChannel(context: Context) {
        val channel = NotificationChannel(CHANNEL, "Budget delta", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Always shows how far ahead of or behind your budget you are"
            setShowBadge(false)
        }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    fun refresh(context: Context) {
        val settings = context.repo.settings.value
        val s = context.repo.snapshot()
        val manager = context.getSystemService(NotificationManager::class.java)
        if (settings.showNotification && s.monthBudget > 0) {
            if (canNotify(context)) manager.notify(NOTIFICATION_ID, notification(context, s))
        } else {
            manager.cancel(NOTIFICATION_ID)
        }
        val widgets = AppWidgetManager.getInstance(context)
        val ids = widgets.getAppWidgetIds(ComponentName(context, DeltaWidget::class.java))
        if (ids.isNotEmpty()) widgets.updateAppWidget(ids, widget(context, s))
    }

    fun canNotify(context: Context) = Build.VERSION.SDK_INT < 33 ||
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun openApp(context: Context) = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
    )

    private fun today(s: Snapshot) = "${money(s.spentToday)} today"

    private fun status(s: Snapshot) = s.recovery?.let { "Back on budget $it" } ?: "Ahead of budget"

    private fun notification(context: Context, s: Snapshot): Notification {
        val small = views(context, R.layout.notification_small, s)
        val big = views(context, R.layout.notification_big, s)
        return Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_delta)
            .setColor(context.getColor(if (s.delta < 0) R.color.negative else R.color.positive))
            .setContentTitle(money(s.delta, sign = true))
            .setContentText("${status(s)} · ${today(s)}")
            .setCustomContentView(small)
            .setCustomBigContentView(big)
            .setStyle(Notification.DecoratedCustomViewStyle())
            .setContentIntent(openApp(context))
            .setCategory(Notification.CATEGORY_STATUS)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .build()
    }

    private fun widget(context: Context, s: Snapshot): RemoteViews {
        fun build(layout: Int) = views(context, layout, s).apply { setOnClickPendingIntent(R.id.root, openApp(context)) }
        return RemoteViews(
            mapOf(
                SizeF(100f, 40f) to build(R.layout.widget_small),
                SizeF(180f, 120f) to build(R.layout.widget_big),
            ),
        )
    }

    /** Fills in the views the layouts share, and the extra lines of the big ones. */
    private fun views(context: Context, layout: Int, s: Snapshot) = RemoteViews(context.packageName, layout).apply {
        if (s.monthBudget == 0L) {
            setTextViewText(R.id.delta, "Set a budget")
            setTextViewText(R.id.today, "")
        } else {
            setTextViewText(R.id.delta, money(s.delta, sign = true))
            setTextViewText(R.id.today, today(s))
            val color = if (s.delta < 0) R.color.negative_text else R.color.positive_text
            setColor(R.id.delta, "setTextColor", color)
        }
        val level = (s.barFraction * 1000).roundToInt()
        setProgressBar(R.id.bar_negative, 1000, (-level).coerceAtLeast(0), false)
        setProgressBar(R.id.bar_positive, 1000, level.coerceAtLeast(0), false)
        if (layout == R.layout.notification_big || layout == R.layout.widget_big) {
            setTextViewText(R.id.status, if (s.monthBudget == 0L) "Tap to open" else status(s))
            setTextViewText(R.id.month, "${money(s.spent)} of ${money(s.monthBudget)} this month")
            setViewVisibility(R.id.month, if (s.monthBudget == 0L) View.GONE else View.VISIBLE)
        }
    }
}

class DeltaWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = Surfaces.refresh(context)
}

/** Fires every quarter of an hour, and after a boot, an update or a change of the clock. */
class TickReceiver : BroadcastReceiver() {
    @SuppressLint("UnsafeProtectedBroadcastReceiver") // Not exported, and every action means the same.
    override fun onReceive(context: Context, intent: Intent) {
        schedule(context)
        Surfaces.refresh(context)
    }

    companion object {
        /** Does not wake the phone: a tick that falls due while it sleeps comes when it next wakes up. */
        fun schedule(context: Context) {
            val next = (System.currentTimeMillis() / TICK_MS + 1) * TICK_MS
            val tick = PendingIntent.getBroadcast(
                context, 0, Intent(context, TickReceiver::class.java), PendingIntent.FLAG_IMMUTABLE,
            )
            context.getSystemService(AlarmManager::class.java).set(AlarmManager.RTC, next, tick)
        }
    }
}
