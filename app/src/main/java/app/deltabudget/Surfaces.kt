package app.deltabudget

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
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
import androidx.core.net.toUri
import app.deltabudget.ui.MainActivity
import kotlin.math.roundToInt

/** The persistent notification and the widget. */
object Surfaces {
    private const val CHANNEL = "delta"
    private const val NOTIFICATION_ID = 1
    const val EXTRA_TX = "tx"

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

    fun isLocked(context: Context) = context.getSystemService(KeyguardManager::class.java).isDeviceLocked

    fun canNotify(context: Context) = Build.VERSION.SDK_INT < 33 ||
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun openApp(context: Context) = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
    )

    private fun today(s: Snapshot) = "${money(s.spentToday)} today"

    private fun status(s: Snapshot) = s.recovery?.let { "Back on budget $it" } ?: "Ahead of budget"

    /** Buttons for the latest payment: the likely thing to split out, or the likely categories if it has none. */
    private fun actions(context: Context, latest: Latest): List<Notification.Action> {
        val tx = latest.tx
        fun intent(action: String, category: String = "") = Intent(context, CategoryReceiver::class.java).setAction(action)
            // Different data keeps the buttons of one payment from replacing those of another.
            .setData("deltabudget:${tx.id}/$category".toUri()).putExtra(EXTRA_TX, tx.id).putExtra(CategoryReceiver.CATEGORY, category)
        fun action(label: String, intent: PendingIntent) = Notification.Action.Builder(null, label, intent)
        fun button(label: String, action: String, category: String = "") =
            action(label, PendingIntent.getBroadcast(context, 0, intent(action, category), PendingIntent.FLAG_IMMUTABLE)).build()

        if (latest.done) return if (latest.canUndo) listOf(button("Undo", CategoryReceiver.UNDO)) else emptyList()
        val categorizer = Categorizer(context.repo.settings.value, context.repo.ledger.value)
        val isKnown = categorizer.main(tx) != null
        val first = if (isKnown) {
            listOfNotNull(categorizer.splitOut(tx)).map { c ->
                // The reply is added to the intent, so this one has to be mutable.
                val reply = PendingIntent.getBroadcast(context, 0, intent(CategoryReceiver.SPLIT, c.id), PendingIntent.FLAG_MUTABLE)
                action("${c.name}…", reply)
                    .addRemoteInput(RemoteInput.Builder(CategoryReceiver.AMOUNT).setLabel("How much was ${c.name}? 45+39,90").build())
                    .setAllowGeneratedReplies(false).build()
            }
        } else {
            categorizer.likely.take(2).map { button(it.name, CategoryReceiver.SET, it.id) }
        }
        val open = Intent(context, MainActivity::class.java).setData("deltabudget:${tx.id}".toUri()).putExtra(EXTRA_TX, tx.id)
        return first + action(if (isKnown) "Change" else "Other", PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE)).build()
    }

    private fun notification(context: Context, s: Snapshot): Notification {
        val latest = context.repo.latest().takeIf { !isLocked(context) }
        val small = views(context, R.layout.notification_small, s)
        val big = views(context, R.layout.notification_big, s).apply {
            setViewVisibility(R.id.latest, if (latest == null) View.GONE else View.VISIBLE)
            setTextViewText(R.id.latest, latest?.text)
        }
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
            .apply { if (latest != null) actions(context, latest).forEach(::addAction) }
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

/** The buttons in the notification. Each says which payment it is for, since there may be a newer one by now. */
class CategoryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val repo = context.repo
        val category = intent.getStringExtra(CATEGORY).orEmpty()
        val tx = repo.ledger.value.txs.find { it.id == intent.getLongExtra(Surfaces.EXTRA_TX, -1) }
        when {
            // Left from before the phone was locked. Requiring it to be unlocked would close the shade at every tap.
            tx == null || Surfaces.isLocked(context) -> Unit
            intent.action == UNDO -> repo.undoLatest(tx)
            repo.settings.value.categories.none { it.id == category } || !Ledger.isPurchase(tx) -> Unit
            intent.action == SET -> repo.answered(tx, repo.categorise(tx, category))
            intent.action == SPLIT -> {
                val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(AMOUNT)?.toString().orEmpty().trim()
                val amount = parseSum(text)
                val change = amount?.let { repo.split(tx, category, it) }
                if (change != null) {
                    repo.answered(tx, change)
                } else {
                    val left = money(tx.amount - tx.parts.sumOf { it.amount }, ore = true)
                    repo.answered(tx, null, if (amount == null) "Not an amount: $text" else "Only $left to divide. Nothing was changed.")
                }
            }
        }
        // Also when nothing came of it, or the reply field would wait forever.
        Surfaces.refresh(context)
    }

    companion object {
        const val SET = "set"
        const val SPLIT = "split"
        const val UNDO = "undo"
        const val CATEGORY = "category"
        const val AMOUNT = "amount"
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
        context.repo.refresh()
        // Keeps the app running until it is saved.
        val pending = goAsync()
        context.repo.autoBackUp { pending?.finish() }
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
