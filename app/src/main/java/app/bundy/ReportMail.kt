package app.bundy

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Weekly + monthly emailed reports.
 *
 * A report is "due" on the period's report day (weekly: last work day of the week, monthly: last day of the
 * month) once the shift is over and nothing is running, or at midnight if no shift was worked that day.
 */
object ReportMail {
    const val ACT_CHECK = "app.bundy.REPORT_CHECK"
    private const val CH = "bundy_reports"
    private val busy = AtomicBoolean(false)

    private fun expectedEnd(prefs: Prefs, dayStart: Long): Long {
        val c = Calendar.getInstance()
        c.timeInMillis = dayStart
        c.set(Calendar.HOUR_OF_DAY, prefs.startMin / 60)
        c.set(Calendar.MINUTE, prefs.startMin % 60)
        c.add(Calendar.MINUTE, (prefs.shiftMs / 60000L).toInt())
        return c.timeInMillis
    }

    /** Midnight at the start of the report day for the period ending at pe. */
    private fun reportDay(prefs: Prefs, p: Period, pe: Long): Long {
        val c = Calendar.getInstance()
        c.timeInMillis = pe
        c.add(Calendar.DAY_OF_MONTH, -1)
        val lastDay = c.timeInMillis
        if (p == Period.MONTH) return lastDay
        for (i in 0 until 7) {
            if (prefs.isWorkDay(c.get(Calendar.DAY_OF_WEEK))) return c.timeInMillis
            c.add(Calendar.DAY_OF_MONTH, -1)
        }
        return lastDay
    }

    /** Reports that should go out right now, as (period type, period start). */
    fun due(ctx: Context, now: Long): List<Pair<Period, Long>> {
        val prefs = Prefs(ctx)
        val out = ArrayList<Pair<Period, Long>>()
        if (!prefs.mailOn || !prefs.mailReady()) return out
        val db = Db.get(ctx)
        for (p in listOf(Period.WEEK, Period.MONTH)) {
            if (p == Period.WEEK && !prefs.mailWeekly) continue
            if (p == Period.MONTH && !prefs.mailMonthly) continue
            val cur = Reports.trunc(p, now, prefs.weekStart)
            val prev = cur.clone() as Calendar
            Reports.step(prev, p, -1)
            for (c in listOf(prev, cur)) {
                val ps = c.timeInMillis
                val pe = Reports.endOf(p, ps)
                if (pe <= prefs.mailEnabledAt) continue
                if (ps <= prefs.sentFor(p)) continue
                val dayStart = reportDay(prefs, p, pe)
                if (now < dayStart) continue
                val dayEnd = Reports.endOf(Period.DAY, dayStart)
                val worked = db.startedBetween(dayStart, dayEnd).isNotEmpty()
                val ready = if (worked) now >= expectedEnd(prefs, dayStart) else now >= dayEnd
                val stillRunning = db.open() != null && now < dayEnd + 12 * 3600_000L
                if (ready && !stillRunning) out.add(Pair(p, ps))
            }
        }
        return out
    }

    private fun fileName(p: Period, ps: Long): String {
        val f = SimpleDateFormat(if (p == Period.WEEK) "yyyy-MM-dd" else "yyyy-MM", Locale.US)
        return "bundy_" + (if (p == Period.WEEK) "week_" else "month_") + f.format(Date(ps)) + ".xlsx"
    }

    private fun compose(ctx: Context, prefs: Prefs, p: Period, ps: Long, pe: Long): Pair<String, String> {
        val now = System.currentTimeMillis()
        val dec = prefs.decimal
        val shifts = Db.get(ctx).startedBetween(ps, pe)
        val total = Totals.sum(shifts, ps, pe, now)
        val exp = Reports.expected(prefs, ps, pe)
        val days = HashSet<Long>()
        for (s in shifts) days.add(Reports.trunc(Period.DAY, s.start, 1).timeInMillis)
        val range = if (p == Period.WEEK) {
            Fmt.dayShort(ps) + " – " + Fmt.dayShort(pe - 1) + " " + Fmt.year(ps)
        } else Fmt.month(ps)
        val label = if (p == Period.WEEK) "Weekly" else "Monthly"

        val sb = StringBuilder()
        sb.append(label).append(" report: ").append(range).append("\n\n")
        sb.append("Total: ").append(Fmt.hm(total, dec)).append(" h")
        if (exp > 0) {
            sb.append("  (expected ").append(Fmt.hm(exp, dec)).append(", ").append(Fmt.delta(total - exp, dec)).append(")")
        }
        sb.append("\nDays worked: ").append(days.size)
        if (days.isNotEmpty()) sb.append("   Average: ").append(Fmt.hm(total / days.size, dec))
        sb.append("\n\n")

        val todayEnd = Reports.endOf(Period.DAY, Reports.trunc(Period.DAY, now, 1).timeInMillis)
        val c = Calendar.getInstance()
        c.timeInMillis = ps
        while (c.timeInMillis < pe && c.timeInMillis < todayEnd) {
            val d = c.timeInMillis
            val dEnd = Reports.endOf(Period.DAY, d)
            val ds = shifts.filter { it.start >= d && it.start < dEnd }
            var dt = 0L
            for (s in ds) dt += Totals.dur(s, now)
            sb.append(String.format(Locale.getDefault(), "%-11s", Fmt.day(d)))
            sb.append(String.format(Locale.US, "%7s", if (dt > 0) Fmt.hm(dt, dec) else "-"))
            if (ds.isNotEmpty()) {
                sb.append("   ")
                sb.append(ds.joinToString(", ") { Fmt.time(ctx, it.start) + "-" + (if (it.end == null) "now" else Fmt.time(ctx, it.end)) })
            }
            sb.append("\n")
            c.add(Calendar.DAY_OF_MONTH, 1)
        }
        sb.append("\nThe full breakdown is attached as an Excel file.\n")
        return Pair("Bundy " + label.lowercase() + " report: " + range, sb.toString())
    }

    private fun stamp(): String = SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(Date())

    /** Sends one report. Returns null on success, otherwise an error message. */
    fun send(ctx: Context, p: Period, ps: Long, test: Boolean = false): String? {
        val prefs = Prefs(ctx)
        if (!busy.compareAndSet(false, true)) return "busy"
        try {
            val pe = Reports.endOf(p, ps)
            val msg = compose(ctx, prefs, p, ps, pe)
            val bos = ByteArrayOutputStream()
            Exporter.write(ctx, bos, ps, pe, true)
            Smtp.send(
                prefs.mailHost, prefs.mailPort, prefs.mailUser, prefs.mailPass(), prefs.toAddr(),
                msg.first, msg.second, fileName(p, ps), bos.toByteArray()
            )
            if (!test) {
                if (p == Period.WEEK) prefs.sentWeek = ps else prefs.sentMonth = ps
            }
            val what = if (test) "Test" else if (p == Period.WEEK) "Weekly" else "Monthly"
            prefs.mailStatus = what + " report sent " + stamp()
            if (!test) notice(ctx, 103, "Report emailed", what + " report sent to " + prefs.toAddr())
            return null
        } catch (e: Exception) {
            val m = e.message ?: e.javaClass.simpleName
            prefs.mailStatus = "Failed " + stamp() + ": " + m
            if (!test) notice(ctx, 104, "Couldn't email report", "Will retry. " + m)
            return m
        } finally {
            busy.set(false)
        }
    }

    private fun notice(ctx: Context, id: Int, title: String, text: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CH) == null) {
            nm.createNotificationChannel(NotificationChannel(CH, "Emailed reports", NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(
            ctx, 31, Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(ctx, CH)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        nm.notify(id, n)
    }

    /** If anything is due, queue a network job (it waits for connectivity and retries on failure). */
    fun kick(ctx: Context) {
        if (due(ctx, System.currentTimeMillis()).isEmpty()) return
        val js = ctx.getSystemService(JobScheduler::class.java)
        val job = JobInfo.Builder(77, ComponentName(ctx, ReportJobService::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setBackoffCriteria(300000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
            .setPersisted(true)
            .build()
        js.schedule(job)
    }

    /** Wakes the app at the next moment a report could become due (shift end or midnight). */
    fun scheduleCheck(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(
            ctx, 11, Intent(ctx, AlarmReceiver::class.java).setAction(ACT_CHECK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val prefs = Prefs(ctx)
        if (!prefs.mailOn) {
            am.cancel(pi)
            return
        }
        val now = System.currentTimeMillis()
        val day = Calendar.getInstance()
        day.timeInMillis = now
        day.set(Calendar.HOUR_OF_DAY, 0)
        day.set(Calendar.MINUTE, 0)
        day.set(Calendar.SECOND, 0)
        day.set(Calendar.MILLISECOND, 0)
        var best = Long.MAX_VALUE
        for (i in 0..3) {
            val d = day.timeInMillis
            val mid = d + 60000L
            val end = expectedEnd(prefs, d) + 60000L
            if (mid > now + 1000 && mid < best) best = mid
            if (end > now + 1000 && end < best) best = end
            day.add(Calendar.DAY_OF_MONTH, 1)
        }
        if (best == Long.MAX_VALUE) return
        if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, best, pi)
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, best, pi)
        }
    }
}

class ReportJobService : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Thread {
            var retry = false
            try {
                for (d in ReportMail.due(this, System.currentTimeMillis())) {
                    if (ReportMail.send(this, d.first, d.second) != null) retry = true
                }
            } catch (e: Exception) {
                retry = true
            }
            jobFinished(params, retry)
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = true
}
