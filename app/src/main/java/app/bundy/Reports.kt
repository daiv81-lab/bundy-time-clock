package app.bundy

import android.content.Context
import android.text.format.DateFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

enum class Period { DAY, WEEK, MONTH, YEAR }

class Bucket(
    val index: Int,
    val from: Long,
    val to: Long,
    val total: Long,
    val expected: Long,
    val days: Int
)

object Fmt {
    /** "7:45" or, in decimal mode, "7.75". */
    fun hm(ms: Long, decimal: Boolean): String {
        val a = Math.abs(ms)
        val s = if (decimal) {
            String.format(Locale.US, "%.2f", a / 3600000.0)
        } else {
            val m = (a + 30000) / 60000
            "${m / 60}:${String.format(Locale.US, "%02d", m % 60)}"
        }
        return if (ms < 0) "−$s" else s
    }

    fun delta(ms: Long, decimal: Boolean): String =
        if (ms >= 0) "+" + hm(ms, decimal) else hm(ms, decimal)

    fun time(ctx: Context, ms: Long): String = DateFormat.getTimeFormat(ctx).format(Date(ms))

    fun minOfDay(ctx: Context, min: Int): String {
        val c = Calendar.getInstance()
        c.set(Calendar.HOUR_OF_DAY, min / 60)
        c.set(Calendar.MINUTE, min % 60)
        return time(ctx, c.timeInMillis)
    }

    private fun fmt(pattern: String, ms: Long): String =
        SimpleDateFormat(pattern, Locale.getDefault()).format(Date(ms))

    fun day(ms: Long): String = fmt("EEE d MMM", ms)
    fun dayYear(ms: Long): String = fmt("EEE d MMM yyyy", ms)
    fun dayShort(ms: Long): String = fmt("d MMM", ms)
    fun month(ms: Long): String = fmt("MMMM yyyy", ms)
    fun year(ms: Long): String = fmt("yyyy", ms)
}

object Totals {
    fun dur(s: Shift, now: Long): Long = maxOf(0L, (s.end ?: now) - s.start)

    /** Sum of shifts that started inside [from, to). */
    fun sum(list: List<Shift>, from: Long, to: Long, now: Long): Long {
        var t = 0L
        for (s in list) if (s.start >= from && s.start < to) t += dur(s, now)
        return t
    }
}

object Reports {
    fun trunc(p: Period, t: Long, weekStart: Int): Calendar {
        val c = Calendar.getInstance()
        c.timeInMillis = t
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        when (p) {
            Period.DAY -> {}
            Period.WEEK -> {
                val diff = (c.get(Calendar.DAY_OF_WEEK) - weekStart + 7) % 7
                c.add(Calendar.DAY_OF_MONTH, -diff)
            }
            Period.MONTH -> c.set(Calendar.DAY_OF_MONTH, 1)
            Period.YEAR -> {
                c.set(Calendar.MONTH, Calendar.JANUARY)
                c.set(Calendar.DAY_OF_MONTH, 1)
            }
        }
        return c
    }

    fun step(c: Calendar, p: Period, n: Int) {
        when (p) {
            Period.DAY -> c.add(Calendar.DAY_OF_MONTH, n)
            Period.WEEK -> c.add(Calendar.DAY_OF_MONTH, 7 * n)
            Period.MONTH -> c.add(Calendar.MONTH, n)
            Period.YEAR -> c.add(Calendar.YEAR, n)
        }
    }

    fun endOf(p: Period, startMs: Long): Long {
        val c = Calendar.getInstance()
        c.timeInMillis = startMs
        step(c, p, 1)
        return c.timeInMillis
    }

    fun rowLabel(p: Period, b: Bucket): String = when (p) {
        Period.DAY -> when (b.index) {
            0 -> "Today"
            1 -> "Yesterday"
            else -> Fmt.day(b.from)
        }
        Period.WEEK -> when (b.index) {
            0 -> "This week"
            1 -> "Last week"
            else -> Fmt.dayShort(b.from) + " – " + Fmt.dayShort(b.to - 1)
        }
        Period.MONTH -> if (b.index == 0) "This month" else Fmt.month(b.from)
        Period.YEAR -> if (b.index == 0) "This year" else Fmt.year(b.from)
    }

    fun title(p: Period, b: Bucket): String = when (p) {
        Period.DAY -> when (b.index) {
            0 -> "Today"
            1 -> "Yesterday"
            else -> Fmt.day(b.from)
        }
        Period.WEEK -> when (b.index) {
            0 -> "This week"
            1 -> "Last week"
            else -> "Week"
        }
        Period.MONTH -> if (b.index == 0) "This month" else Fmt.month(b.from)
        Period.YEAR -> if (b.index == 0) "This year" else Fmt.year(b.from)
    }

    fun range(p: Period, b: Bucket): String = when (p) {
        Period.DAY -> Fmt.dayYear(b.from)
        Period.WEEK -> Fmt.dayShort(b.from) + " – " + Fmt.dayShort(b.to - 1) + " " + Fmt.year(b.from)
        Period.MONTH -> Fmt.month(b.from)
        Period.YEAR -> Fmt.year(b.from)
    }

    fun expected(prefs: Prefs, from: Long, to: Long): Long {
        val c = Calendar.getInstance()
        c.timeInMillis = from
        var n = 0
        while (c.timeInMillis < to) {
            if (prefs.isWorkDay(c.get(Calendar.DAY_OF_WEEK))) n++
            c.add(Calendar.DAY_OF_MONTH, 1)
        }
        return n * prefs.shiftMs
    }

    /** Newest first. Never goes back past the first recorded shift. */
    fun buckets(db: Db, prefs: Prefs, p: Period, now: Long): List<Bucket> {
        val maxRows = when (p) {
            Period.DAY -> 14
            Period.WEEK -> 12
            Period.MONTH -> 12
            Period.YEAR -> 5
        }
        val cur = trunc(p, now, prefs.weekStart)
        val firstFloor = db.firstStart()?.let { trunc(p, it, prefs.weekStart).timeInMillis } ?: cur.timeInMillis

        // collect bucket bounds first
        val bounds = ArrayList<LongArray>()
        val c = cur.clone() as Calendar
        for (i in 0 until maxRows) {
            val s = c.timeInMillis
            if (i > 0 && s < firstFloor) break
            bounds.add(longArrayOf(s, endOf(p, s)))
            step(c, p, -1)
        }

        val oldest = bounds.last()[0]
        val newest = bounds.first()[1]
        val shifts = db.startedBetween(oldest, newest)

        val out = ArrayList<Bucket>()
        for ((i, b) in bounds.withIndex()) {
            val total = Totals.sum(shifts, b[0], b[1], now)
            val dayKeys = HashSet<Long>()
            for (s in shifts) {
                if (s.start >= b[0] && s.start < b[1]) {
                    dayKeys.add(trunc(Period.DAY, s.start, prefs.weekStart).timeInMillis)
                }
            }
            out.add(Bucket(i, b[0], b[1], total, expected(prefs, b[0], b[1]), dayKeys.size))
        }
        return out
    }
}
