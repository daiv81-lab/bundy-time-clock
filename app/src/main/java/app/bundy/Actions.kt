package app.bundy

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
import android.graphics.drawable.Icon
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import java.util.Calendar

/** All writes to the shift table go through here so widget, reminders and UI stay in sync. */
object ClockOps {
    @Volatile
    var listener: (() -> Unit)? = null

    fun toggle(ctx: Context) {
        val db = Db.get(ctx)
        val now = System.currentTimeMillis()
        val o = db.open()
        if (o == null) db.clockIn(now) else db.clockOut(o.id, maxOf(now, o.start + 1000))
        changed(ctx)
    }

    fun clockInAt(ctx: Context, t: Long) {
        val db = Db.get(ctx)
        if (db.open() == null) db.clockIn(t)
        changed(ctx)
    }

    fun clockOutAt(ctx: Context, t: Long) {
        val db = Db.get(ctx)
        val o = db.open() ?: return
        val end = if (t > o.start) t else maxOf(System.currentTimeMillis(), o.start + 1000)
        db.clockOut(o.id, end)
        changed(ctx)
    }

    fun changed(ctx: Context) {
        ClockWidget.updateAll(ctx)
        Reminders.dismiss(ctx)
        Reminders.schedule(ctx)
        ReportMail.kick(ctx)
        ReportMail.scheduleCheck(ctx)
        WearBridge.push(ctx)
        listener?.invoke()
    }
}

class ClockWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) {
        mgr.updateAppWidget(ids, build(context))
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_TOGGLE) {
            ClockOps.toggle(context)
            return
        }
        super.onReceive(context, intent)
    }

    companion object {
        const val ACTION_TOGGLE = "app.bundy.TOGGLE"

        fun updateAll(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, ClockWidget::class.java))
            if (ids.isNotEmpty()) mgr.updateAppWidget(ids, build(ctx))
        }

        fun build(ctx: Context): RemoteViews {
            val rv = RemoteViews(ctx.packageName, R.layout.widget_clock)
            val db = Db.get(ctx)
            val prefs = Prefs(ctx)
            val now = System.currentTimeMillis()
            val open = db.open()

            val dayStart = Reports.trunc(Period.DAY, now, prefs.weekStart).timeInMillis
            val dayEnd = Reports.endOf(Period.DAY, dayStart)
            val today = Totals.sum(db.startedBetween(dayStart, dayEnd), dayStart, dayEnd, now)

            if (open != null) {
                rv.setTextViewText(R.id.w_state, "ON SHIFT · since " + Fmt.time(ctx, open.start))
                rv.setTextColor(R.id.w_state, C.LIME)
                rv.setViewVisibility(R.id.w_chrono, View.VISIBLE)
                rv.setViewVisibility(R.id.w_today, View.GONE)
                rv.setChronometer(R.id.w_chrono, SystemClock.elapsedRealtime() - (now - open.start), null, true)
                rv.setTextViewText(R.id.w_btn, "OUT")
                rv.setInt(R.id.w_btn, "setBackgroundResource", R.drawable.btn_out)
            } else {
                rv.setTextViewText(R.id.w_state, "OFF SHIFT · today")
                rv.setTextColor(R.id.w_state, C.MUTED)
                rv.setViewVisibility(R.id.w_chrono, View.GONE)
                rv.setViewVisibility(R.id.w_today, View.VISIBLE)
                rv.setChronometer(R.id.w_chrono, SystemClock.elapsedRealtime(), null, false)
                rv.setTextViewText(R.id.w_today, Fmt.hm(today, prefs.decimal))
                rv.setTextViewText(R.id.w_btn, "IN")
                rv.setInt(R.id.w_btn, "setBackgroundResource", R.drawable.btn_in)
            }

            val toggle = PendingIntent.getBroadcast(
                ctx, 1,
                Intent(ctx, ClockWidget::class.java).setAction(ACTION_TOGGLE),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val openApp = PendingIntent.getActivity(
                ctx, 2, Intent(ctx, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            rv.setOnClickPendingIntent(R.id.w_btn, toggle)
            rv.setOnClickPendingIntent(R.id.w_info, openApp)
            return rv
        }
    }
}

object Reminders {
    const val CHANNEL = "bundy_reminders"
    const val ACT_FIRE = "app.bundy.FIRE"
    const val ACT_IN = "app.bundy.IN"
    const val ACT_OUT = "app.bundy.OUT"
    private const val NOTIF_IN = 101
    private const val NOTIF_OUT = 102

    fun ensureChannel(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            val ch = NotificationChannel(CHANNEL, "Shift reminders", NotificationManager.IMPORTANCE_HIGH)
            ch.description = "Reminds you when you haven't clocked in or out on time"
            nm.createNotificationChannel(ch)
        }
    }

    private fun alarmIntent(ctx: Context, kind: String, nominal: Long): PendingIntent =
        PendingIntent.getBroadcast(
            ctx, 10,
            Intent(ctx, AlarmReceiver::class.java).setAction(ACT_FIRE)
                .putExtra("kind", kind).putExtra("nominal", nominal),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    /** Next reminder time + kind + nominal (the expected time without grace). */
    private fun next(prefs: Prefs, now: Long): Triple<Long, String, Long>? {
        if (!prefs.remind || (prefs.days and 127) == 0) return null
        val grace = prefs.grace * 60000L
        val dur = (prefs.shiftMs / 60000L).toInt()
        val day = Calendar.getInstance()
        day.timeInMillis = now
        day.set(Calendar.HOUR_OF_DAY, 0)
        day.set(Calendar.MINUTE, 0)
        day.set(Calendar.SECOND, 0)
        day.set(Calendar.MILLISECOND, 0)
        day.add(Calendar.DAY_OF_MONTH, -1) // yesterday's overnight shift can still end today
        var best: Triple<Long, String, Long>? = null
        for (i in 0..9) {
            if (prefs.isWorkDay(day.get(Calendar.DAY_OF_WEEK))) {
                val s = day.clone() as Calendar
                s.set(Calendar.HOUR_OF_DAY, prefs.startMin / 60)
                s.set(Calendar.MINUTE, prefs.startMin % 60)
                val e = s.clone() as Calendar
                e.add(Calendar.MINUTE, dur)
                val cands = listOf(
                    Triple(s.timeInMillis + grace, "in", s.timeInMillis),
                    Triple(e.timeInMillis + grace, "out", e.timeInMillis)
                )
                for (c in cands) {
                    if (c.first > now + 1000 && (best == null || c.first < best.first)) best = c
                }
            }
            day.add(Calendar.DAY_OF_MONTH, 1)
        }
        return best
    }

    fun schedule(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val prefs = Prefs(ctx)
        val n = next(prefs, System.currentTimeMillis())
        if (n == null) {
            am.cancel(alarmIntent(ctx, "", 0))
            return
        }
        val pi = alarmIntent(ctx, n.second, n.third)
        if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, n.first, pi)
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, n.first, pi)
        }
    }

    fun dismiss(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.cancel(NOTIF_IN)
        nm.cancel(NOTIF_OUT)
    }

    fun fire(ctx: Context, kind: String, nominal: Long) {
        val db = Db.get(ctx)
        val open = db.open()
        if (kind == "in") {
            if (open == null && !db.hasStartedSince(nominal - 2 * 3600_000L)) notifyIn(ctx, nominal)
        } else if (kind == "out") {
            if (open != null && open.start < nominal) notifyOut(ctx, nominal, open)
        }
        schedule(ctx)
        ClockWidget.updateAll(ctx)
    }

    private fun actionPi(ctx: Context, code: Int, action: String, t: Long): PendingIntent =
        PendingIntent.getBroadcast(
            ctx, code,
            Intent(ctx, AlarmReceiver::class.java).setAction(action).putExtra("t", t),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun base(ctx: Context, title: String, text: String): Notification.Builder {
        ensureChannel(ctx)
        val open = PendingIntent.getActivity(
            ctx, 30, Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText(text)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setContentIntent(open)
            .setAutoCancel(true)
    }

    private fun action(ctx: Context, label: String, pi: PendingIntent): Notification.Action =
        Notification.Action.Builder(Icon.createWithResource(ctx, R.drawable.ic_stat), label, pi).build()

    private fun notifyIn(ctx: Context, nominal: Long) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val at = Fmt.time(ctx, nominal)
        val n = base(ctx, "Not clocked in", "Your shift was due to start at $at.")
            .addAction(action(ctx, "Clock in now", actionPi(ctx, 21, ACT_IN, 0L)))
            .addAction(action(ctx, "Started $at", actionPi(ctx, 22, ACT_IN, nominal)))
            .build()
        nm.notify(NOTIF_IN, n)
    }

    private fun notifyOut(ctx: Context, nominal: Long, open: Shift) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val at = Fmt.time(ctx, nominal)
        val n = base(ctx, "Still clocked in", "Your shift was due to end at $at.")
            .addAction(action(ctx, "Clock out now", actionPi(ctx, 23, ACT_OUT, 0L)))
            .addAction(action(ctx, "Left $at", actionPi(ctx, 24, ACT_OUT, nominal)))
            .build()
        nm.notify(NOTIF_OUT, n)
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.action) {
            Reminders.ACT_FIRE ->
                Reminders.fire(ctx, intent.getStringExtra("kind") ?: "", intent.getLongExtra("nominal", 0L))
            Reminders.ACT_IN -> {
                val t = intent.getLongExtra("t", 0L)
                ClockOps.clockInAt(ctx, if (t <= 0L) System.currentTimeMillis() else t)
            }
            Reminders.ACT_OUT -> {
                val t = intent.getLongExtra("t", 0L)
                ClockOps.clockOutAt(ctx, if (t <= 0L) System.currentTimeMillis() else t)
            }
            ReportMail.ACT_CHECK -> {
                ReportMail.kick(ctx)
                ReportMail.scheduleCheck(ctx)
            }
            else -> {
                // boot, time or timezone change, app update
                Reminders.schedule(ctx)
                ClockWidget.updateAll(ctx)
                ReportMail.scheduleCheck(ctx)
                ReportMail.kick(ctx)
                WearBridge.push(ctx)
            }
        }
    }
}
