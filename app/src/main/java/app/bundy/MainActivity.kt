package app.bundy

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.NotificationManager
import android.app.TimePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.text.format.DateFormat
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.CheckBox
import android.widget.Chronometer
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextClock
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var db: Db
    private lateinit var prefs: Prefs
    private lateinit var content: FrameLayout
    private lateinit var nav: LinearLayout

    private var tab = 0
    private var repPeriod = Period.WEEK
    private var logLimit = 60
    private val tabs = listOf("CLOCK", "LOG", "REPORT", "SETUP")

    // ---------------------------------------------------------------- lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = Db.get(this)
        prefs = Prefs(this)
        Reminders.ensureChannel(this)
        buildShell()
        render()
        askNotificationPermission()
        Reminders.schedule(this)
        ClockWidget.updateAll(this)
    }

    override fun onResume() {
        super.onResume()
        ClockOps.listener = { runOnUiThread { render() } }
        render()
    }

    override fun onPause() {
        super.onPause()
        ClockOps.listener = null
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 && prefs.remind &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7)
        }
    }

    // ---------------------------------------------------------------- shell

    private fun buildShell() {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(C.BG)

        root.addView(Hazard(this), lp(MATCH, dp(10)))

        val title = LinearLayout(this)
        title.orientation = LinearLayout.HORIZONTAL
        title.gravity = Gravity.CENTER_VERTICAL
        title.setPadding(dp(18), dp(14), dp(18), dp(6))
        title.addView(tv("BUNDY", 24f, C.TEXT, COND, 0.25f))
        title.addView(View(this), lp(0, 1, 1f))
        title.addView(tv("TIME CLOCK", 11f, C.MUTED, COND, 0.2f))
        root.addView(title, lp(MATCH, WRAP))

        content = FrameLayout(this)
        root.addView(content, lp(MATCH, 0, 1f))

        nav = LinearLayout(this)
        nav.orientation = LinearLayout.HORIZONTAL
        nav.setBackgroundColor(C.SURF)
        for ((i, name) in tabs.withIndex()) {
            val item = LinearLayout(this)
            item.orientation = LinearLayout.VERTICAL
            item.gravity = Gravity.CENTER_HORIZONTAL
            val bar = View(this)
            item.addView(bar, lp(MATCH, dp(3)))
            val label = tv(name, 13f, C.MUTED, COND, 0.15f)
            label.gravity = Gravity.CENTER
            item.addView(label, lp(MATCH, 0, 1f))
            item.setOnClickListener {
                tab = i
                render()
            }
            nav.addView(item, lp(0, dp(54), 1f))
        }
        root.addView(nav, lp(MATCH, WRAP))
        setContentView(root)
    }

    private fun render() {
        content.removeAllViews()
        content.addView(
            when (tab) {
                0 -> clockScreen()
                1 -> logScreen()
                2 -> reportScreen()
                else -> setupScreen()
            }
        )
        for (i in 0 until nav.childCount) {
            val item = nav.getChildAt(i) as LinearLayout
            val on = i == tab
            item.getChildAt(0).setBackgroundColor(if (on) C.YELLOW else 0)
            (item.getChildAt(1) as TextView).setTextColor(if (on) C.TEXT else C.MUTED)
        }
    }

    private fun scroller(): Pair<ScrollView, LinearLayout> {
        val sv = ScrollView(this)
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(18), dp(10), dp(18), dp(24))
        sv.addView(col, FrameLayout.LayoutParams(MATCH, WRAP))
        return Pair(sv, col)
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    // ---------------------------------------------------------------- CLOCK

    private fun clockScreen(): View {
        val now = System.currentTimeMillis()
        val open = db.open()
        val dec = prefs.decimal
        val (sv, col) = scroller()
        col.gravity = Gravity.CENTER_HORIZONTAL

        col.addView(tv(Fmt.day(now).uppercase(), 13f, C.MUTED, COND, 0.2f))

        val clock = TextClock(this)
        clock.format24Hour = "HH:mm"
        clock.format12Hour = "h:mm a"
        clock.textSize = 58f
        clock.setTextColor(C.TEXT)
        clock.typeface = MONO
        clock.includeFontPadding = false
        col.addView(clock, lp(WRAP, WRAP).m(0, dp(2), 0, dp(6)))

        val status = if (open != null) "● ON SHIFT · SINCE " + Fmt.time(this, open.start) else "○ OFF SHIFT"
        col.addView(tv(status, 13f, if (open != null) C.LIME else C.MUTED, COND, 0.15f))

        // the punch button
        val color = if (open != null) C.ORANGE else C.LIME
        val ring = FrameLayout(this)
        val ringBg = GradientDrawable()
        ringBg.shape = GradientDrawable.OVAL
        ringBg.setColor(0)
        ringBg.setStroke(dp(3), color)
        ring.background = ringBg
        val inner = tv(if (open != null) "CLOCK\nOUT" else "CLOCK\nIN", 32f, C.BG, COND, 0.1f)
        inner.gravity = Gravity.CENTER
        val fill = GradientDrawable()
        fill.shape = GradientDrawable.OVAL
        fill.setColor(color)
        inner.background = fill
        inner.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.95f).scaleY(0.95f).setDuration(60).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f).setDuration(90).start()
            }
            false
        }
        inner.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            ClockOps.toggle(this)
        }
        ring.addView(inner, FrameLayout.LayoutParams(dp(190), dp(190), Gravity.CENTER))
        col.addView(ring, lp(dp(210), dp(210)).m(0, dp(18), 0, dp(10)))

        // running timer
        if (open != null) {
            val chrono = Chronometer(this)
            chrono.base = SystemClock.elapsedRealtime() - (now - open.start)
            chrono.textSize = 34f
            chrono.setTextColor(C.LIME)
            chrono.typeface = MONO
            chrono.start()
            col.addView(chrono, lp(WRAP, WRAP).m(0, 0, 0, dp(2)))
            col.addView(tv("THIS SHIFT", 11f, C.MUTED, COND, 0.2f))
            chronoRef = chrono
        } else {
            chronoRef = null
        }

        // forgot to punch?
        val forgot = tv(
            if (open == null) "Forgot to clock in?  Set start time" else "Forgot to clock out?  Set end time",
            14f, C.YELLOW, COND, 0.05f
        )
        forgot.setPadding(dp(10), dp(14), dp(10), dp(14))
        forgot.setOnClickListener { forgotPunch(open) }
        col.addView(forgot)

        // today / week tiles
        val dayStart = Reports.trunc(Period.DAY, now, prefs.weekStart).timeInMillis
        val dayEnd = Reports.endOf(Period.DAY, dayStart)
        val wkStart = Reports.trunc(Period.WEEK, now, prefs.weekStart).timeInMillis
        val wkEnd = Reports.endOf(Period.WEEK, wkStart)
        val shifts = db.startedBetween(wkStart, wkEnd)
        val todayV = tv("", 28f, C.TEXT, MONO)
        val weekV = tv("", 28f, C.TEXT, MONO)
        fun refresh() {
            val t = System.currentTimeMillis()
            todayV.text = Fmt.hm(Totals.sum(shifts, dayStart, dayEnd, t), dec)
            weekV.text = Fmt.hm(Totals.sum(shifts, wkStart, wkEnd, t), dec)
        }
        refresh()
        if (open != null) {
            chronoRef?.setOnChronometerTickListener { refresh() }
        }
        val expDay = Reports.expected(prefs, dayStart, dayEnd)
        val expWeek = Reports.expected(prefs, wkStart, wkEnd)
        val tiles = LinearLayout(this)
        tiles.orientation = LinearLayout.HORIZONTAL
        tiles.addView(tile("TODAY", todayV, if (expDay > 0) "of " + Fmt.hm(expDay, dec) else "day off"), lp(0, WRAP, 1f).m(0, 0, dp(6), 0))
        tiles.addView(tile("THIS WEEK", weekV, "of " + Fmt.hm(expWeek, dec)), lp(0, WRAP, 1f).m(dp(6), 0, 0, 0))
        col.addView(tiles, lp(MATCH, WRAP).m(0, dp(6), 0, 0))

        col.addView(
            tv(
                "Shift " + Fmt.minOfDay(this, prefs.startMin) + " – " + Fmt.minOfDay(this, prefs.endMin) +
                    (if (prefs.remind) " · reminders on" else " · reminders off"),
                12f, C.MUTED, MONO_REG
            ),
            lp(WRAP, WRAP).m(0, dp(14), 0, 0)
        )
        return sv
    }

    private var chronoRef: Chronometer? = null

    private fun tile(label: String, value: TextView, sub: String): LinearLayout {
        val t = LinearLayout(this)
        t.orientation = LinearLayout.VERTICAL
        t.background = box(C.SURF, 12, C.LINE, 1)
        t.setPadding(dp(14), dp(12), dp(14), dp(12))
        t.addView(tv(label, 11f, C.MUTED, COND, 0.2f))
        t.addView(value, lp(WRAP, WRAP).m(0, dp(4), 0, dp(2)))
        t.addView(tv(sub, 12f, C.MUTED, MONO_REG))
        return t
    }

    private fun forgotPunch(open: Shift?) {
        val c = Calendar.getInstance()
        TimePickerDialog(
            this, R.style.PickerTheme,
            { _, h, m ->
                val t = Calendar.getInstance()
                t.set(Calendar.HOUR_OF_DAY, h)
                t.set(Calendar.MINUTE, m)
                t.set(Calendar.SECOND, 0)
                t.set(Calendar.MILLISECOND, 0)
                if (t.timeInMillis > System.currentTimeMillis()) t.add(Calendar.DAY_OF_MONTH, -1)
                val ms = t.timeInMillis
                if (open == null) {
                    val clash = db.overlapping(ms, System.currentTimeMillis(), -1).firstOrNull()
                    if (clash != null) toast("That overlaps a shift on " + Fmt.day(clash.start) + ". Fix it in LOG.")
                    else ClockOps.clockInAt(this, ms)
                } else {
                    if (ms <= open.start) toast("Must be after you clocked in (" + Fmt.time(this, open.start) + "). Use LOG for other days.")
                    else ClockOps.clockOutAt(this, ms)
                }
            },
            c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), DateFormat.is24HourFormat(this)
        ).show()
    }

    // ---------------------------------------------------------------- LOG

    private fun logScreen(): View {
        val now = System.currentTimeMillis()
        val dec = prefs.decimal
        val (sv, col) = scroller()

        val head = LinearLayout(this)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        head.addView(tv("LOG", 20f, C.TEXT, COND, 0.2f))
        head.addView(View(this), lp(0, 1, 1f))
        head.addView(chip("+ ADD SHIFT", true) { editShift(null) })
        col.addView(head, lp(MATCH, WRAP).m(0, 0, 0, dp(10)))

        val shifts = db.recent(logLimit)
        if (shifts.isEmpty()) {
            col.addView(tv("No shifts yet. Clock in, or add one by hand.", 14f, C.MUTED, MONO_REG))
            return sv
        }

        val keyFmt = SimpleDateFormat("yyyyMMdd", Locale.US)
        val groups = LinkedHashMap<String, MutableList<Shift>>()
        for (s in shifts) groups.getOrPut(keyFmt.format(java.util.Date(s.start))) { ArrayList() }.add(s)

        for ((_, list) in groups) {
            var total = 0L
            for (s in list) total += Totals.dur(s, now)
            val gh = LinearLayout(this)
            gh.orientation = LinearLayout.HORIZONTAL
            gh.addView(tv(Fmt.day(list[0].start).uppercase(), 12f, C.MUTED, COND, 0.15f), lp(0, WRAP, 1f))
            gh.addView(tv(Fmt.hm(total, dec), 12f, C.MUTED, MONO))
            col.addView(gh, lp(MATCH, WRAP).m(dp(2), dp(14), dp(2), dp(6)))

            for (s in list) {
                val row = LinearLayout(this)
                row.orientation = LinearLayout.HORIZONTAL
                row.gravity = Gravity.CENTER_VERTICAL
                row.background = box(C.SURF, 10)
                row.setPadding(dp(14), dp(14), dp(14), dp(14))
                val d = Totals.dur(s, now)
                val outText = if (s.end == null) "now" else Fmt.time(this, s.end)
                val range = tv(Fmt.time(this, s.start) + "  →  " + outText, 16f, C.TEXT, MONO_REG)
                row.addView(range, lp(0, WRAP, 1f))
                val long = d > 16 * 3600_000L
                if (s.end == null) row.addView(tv("RUNNING  ", 11f, C.LIME, COND, 0.15f))
                else if (long) row.addView(tv("CHECK  ", 11f, C.ORANGE, COND, 0.15f))
                row.addView(tv(Fmt.hm(d, dec), 16f, if (long) C.ORANGE else C.TEXT, MONO))
                row.setOnClickListener { editShift(s) }
                col.addView(row, lp(MATCH, WRAP).m(0, 0, 0, dp(6)))
            }
        }

        if (shifts.size >= logLimit) {
            val more = chip("LOAD OLDER", false) {
                logLimit += 60
                render()
            }
            col.addView(more, lp(MATCH, WRAP).m(0, dp(12), 0, 0))
        }
        return sv
    }

    private fun pickDate(cur: Long, cb: (Long) -> Unit) {
        val c = Calendar.getInstance()
        c.timeInMillis = cur
        DatePickerDialog(
            this, R.style.PickerTheme,
            { _, y, m, d ->
                val n = Calendar.getInstance()
                n.timeInMillis = cur
                n.set(y, m, d)
                cb(n.timeInMillis)
            },
            c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    private fun pickTime(cur: Long, cb: (Long) -> Unit) {
        val c = Calendar.getInstance()
        c.timeInMillis = cur
        TimePickerDialog(
            this, R.style.PickerTheme,
            { _, h, m ->
                val n = Calendar.getInstance()
                n.timeInMillis = cur
                n.set(Calendar.HOUR_OF_DAY, h)
                n.set(Calendar.MINUTE, m)
                n.set(Calendar.SECOND, 0)
                n.set(Calendar.MILLISECOND, 0)
                cb(n.timeInMillis)
            },
            c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), DateFormat.is24HourFormat(this)
        ).show()
    }

    /** Add (s == null) or edit a shift. */
    private fun editShift(s: Shift?) {
        val now = System.currentTimeMillis()
        var st: Long
        var en: Long
        var running: Boolean
        if (s != null) {
            st = s.start
            en = s.end ?: now
            running = s.end == null
        } else {
            val c = Calendar.getInstance()
            c.set(Calendar.HOUR_OF_DAY, prefs.startMin / 60)
            c.set(Calendar.MINUTE, prefs.startMin % 60)
            c.set(Calendar.SECOND, 0)
            c.set(Calendar.MILLISECOND, 0)
            if (c.timeInMillis + prefs.shiftMs > now) c.add(Calendar.DAY_OF_MONTH, -1)
            st = c.timeInMillis
            en = st + prefs.shiftMs
            running = false
        }

        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(8), dp(20), dp(4))

        val inDate = chip("", false) {}
        val inTime = chip("", false) {}
        val outDate = chip("", false) {}
        val outTime = chip("", false) {}
        val info = tv("", 14f, C.MUTED, MONO)
        val runBox = CheckBox(this)
        runBox.text = "Still running (no end yet)"
        runBox.setTextColor(C.TEXT)
        runBox.isChecked = running

        fun upd() {
            inDate.text = Fmt.day(st)
            inTime.text = Fmt.time(this, st)
            outDate.text = Fmt.day(en)
            outTime.text = Fmt.time(this, en)
            val on = !running
            outDate.alpha = if (on) 1f else 0.35f
            outTime.alpha = if (on) 1f else 0.35f
            info.text = if (running) "RUNNING" else "= " + Fmt.hm(maxOf(0L, en - st), prefs.decimal) + " h"
        }

        fun row(label: String, a: TextView, b: TextView): LinearLayout {
            val r = LinearLayout(this)
            r.orientation = LinearLayout.HORIZONTAL
            r.gravity = Gravity.CENTER_VERTICAL
            r.addView(tv(label, 13f, C.MUTED, COND, 0.15f), lp(dp(40), WRAP))
            r.addView(a, lp(0, WRAP, 1.3f).m(0, 0, dp(6), 0))
            r.addView(b, lp(0, WRAP, 1f))
            return r
        }

        inDate.setOnClickListener { pickDate(st) { st = it; upd() } }
        inTime.setOnClickListener { pickTime(st) { st = it; upd() } }
        outDate.setOnClickListener { if (!running) pickDate(en) { en = it; upd() } }
        outTime.setOnClickListener { if (!running) pickTime(en) { en = it; upd() } }
        runBox.setOnCheckedChangeListener { _, checked ->
            running = checked
            upd()
        }
        upd()

        box.addView(row("IN", inDate, inTime), lp(MATCH, WRAP).m(0, dp(8), 0, dp(8)))
        box.addView(row("OUT", outDate, outTime), lp(MATCH, WRAP).m(0, 0, 0, dp(6)))
        box.addView(runBox)
        box.addView(info, lp(WRAP, WRAP).m(dp(4), dp(8), 0, dp(4)))

        val b = AlertDialog.Builder(this, R.style.DialogTheme)
            .setTitle(if (s == null) "Add shift" else "Edit shift")
            .setView(box)
            .setPositiveButton("SAVE", null)
            .setNegativeButton("CANCEL", null)
        if (s != null) b.setNeutralButton("DELETE", null)
        val dlg = b.create()
        dlg.show()

        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val t = System.currentTimeMillis()
            val endV: Long? = if (running) null else en
            val myId = s?.id ?: -1L
            if (endV != null && endV <= st) {
                toast("OUT must be after IN")
            } else if (endV != null && endV > t + 60000) {
                toast("OUT is in the future")
            } else if (endV == null && st > t) {
                toast("A running shift can't start in the future")
            } else {
                val other = db.open()
                val clash = db.overlapping(st, endV ?: t, myId).firstOrNull()
                if (endV == null && other != null && other.id != myId) {
                    toast("Another shift is still running")
                } else if (clash != null) {
                    val ce = clash.end?.let { Fmt.time(this, it) } ?: "now"
                    toast("Overlaps " + Fmt.day(clash.start) + " " + Fmt.time(this, clash.start) + "–" + ce)
                } else {
                    if (s == null) db.insert(st, endV) else db.update(s.id, st, endV)
                    dlg.dismiss()
                    ClockOps.changed(this)
                }
            }
        }
        if (s != null) {
            dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                AlertDialog.Builder(this, R.style.DialogTheme)
                    .setTitle("Delete this shift?")
                    .setPositiveButton("DELETE") { _, _ ->
                        db.delete(s.id)
                        dlg.dismiss()
                        ClockOps.changed(this)
                    }
                    .setNegativeButton("KEEP", null)
                    .show()
            }
        }
    }

    // ---------------------------------------------------------------- REPORT

    private fun reportScreen(): View {
        val now = System.currentTimeMillis()
        val dec = prefs.decimal
        val (sv, col) = scroller()

        col.addView(tv("REPORT", 20f, C.TEXT, COND, 0.2f), lp(WRAP, WRAP).m(0, 0, 0, dp(10)))

        val seg = LinearLayout(this)
        seg.orientation = LinearLayout.HORIZONTAL
        for (p in Period.values()) {
            seg.addView(
                chip(p.name, p == repPeriod) {
                    repPeriod = p
                    render()
                },
                lp(0, WRAP, 1f).m(dp(3), 0, dp(3), 0)
            )
        }
        col.addView(seg, lp(MATCH, WRAP).m(-dp(3), 0, -dp(3), dp(14)))

        val buckets = Reports.buckets(db, prefs, repPeriod, now)
        val b0 = buckets[0]

        // summary card
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        card.background = box(C.SURF, 14, C.LINE, 1)
        card.setPadding(dp(18), dp(16), dp(18), dp(16))
        card.addView(tv(Reports.title(repPeriod, b0).uppercase(), 12f, C.YELLOW, COND, 0.2f))
        card.addView(tv(Reports.range(repPeriod, b0), 12f, C.MUTED, MONO_REG), lp(WRAP, WRAP).m(0, dp(2), 0, dp(8)))
        card.addView(tv(Fmt.hm(b0.total, dec), 46f, C.LIME, MONO))
        if (b0.expected > 0) {
            val line = LinearLayout(this)
            line.orientation = LinearLayout.HORIZONTAL
            line.addView(tv("of " + Fmt.hm(b0.expected, dec) + " expected   ", 13f, C.MUTED, MONO_REG))
            val d = b0.total - b0.expected
            line.addView(tv(Fmt.delta(d, dec), 13f, if (d >= 0) C.LIME else C.ORANGE, MONO))
            card.addView(line, lp(WRAP, WRAP).m(0, dp(4), 0, 0))
        }
        if (repPeriod != Period.DAY) {
            val avg = if (b0.days > 0) Fmt.hm(b0.total / b0.days, dec) else "–"
            card.addView(
                tv(b0.days.toString() + (if (b0.days == 1) " day" else " days") + " worked · avg " + avg, 13f, C.MUTED, MONO_REG),
                lp(WRAP, WRAP).m(0, dp(6), 0, 0)
            )
        }
        col.addView(card, lp(MATCH, WRAP).m(0, 0, 0, dp(16)))

        // history rows
        var maxV = 1L
        for (b in buckets) maxV = maxOf(maxV, b.total, b.expected)
        for (b in buckets) {
            val r = LinearLayout(this)
            r.orientation = LinearLayout.VERTICAL
            r.setPadding(dp(2), dp(8), dp(2), dp(8))
            val top = LinearLayout(this)
            top.orientation = LinearLayout.HORIZONTAL
            top.gravity = Gravity.CENTER_VERTICAL
            top.addView(tv(Reports.rowLabel(repPeriod, b), 14f, if (b.index == 0) C.TEXT else C.MUTED, COND, 0.05f), lp(0, WRAP, 1f))
            if (b.expected > 0 && b.total > 0) {
                val d = b.total - b.expected
                top.addView(tv(Fmt.delta(d, dec) + "  ", 12f, if (d >= 0) C.LIME else C.ORANGE, MONO_REG))
            }
            top.addView(tv(if (b.total > 0) Fmt.hm(b.total, dec) else "–", 15f, C.TEXT, MONO))
            r.addView(top)
            r.addView(BarView(this, b.total.toFloat() / maxV, if (b.index == 0) C.LIME else C.MUTED), lp(MATCH, dp(6)).m(0, dp(6), 0, 0))
            col.addView(r)
        }
        return sv
    }

    // ---------------------------------------------------------------- SETUP

    private fun afterSettings() {
        Reminders.schedule(this)
        ClockWidget.updateAll(this)
        render()
    }

    private fun card(title: String): LinearLayout {
        val c = LinearLayout(this)
        c.orientation = LinearLayout.VERTICAL
        c.background = box(C.SURF, 14, C.LINE, 1)
        c.setPadding(dp(16), dp(14), dp(16), dp(14))
        c.addView(tv(title, 12f, C.YELLOW, COND, 0.2f), lp(WRAP, WRAP).m(0, 0, 0, dp(10)))
        return c
    }

    private fun timeBox(label: String, minutes: Int, onSet: (Int) -> Unit): LinearLayout {
        val b = LinearLayout(this)
        b.orientation = LinearLayout.VERTICAL
        b.background = box(C.SURF2, 10)
        b.setPadding(dp(14), dp(10), dp(14), dp(10))
        b.addView(tv(label, 11f, C.MUTED, COND, 0.2f))
        b.addView(tv(Fmt.minOfDay(this, minutes), 24f, C.TEXT, MONO), lp(WRAP, WRAP).m(0, dp(4), 0, 0))
        b.setOnClickListener {
            TimePickerDialog(
                this, R.style.PickerTheme,
                { _, h, m -> onSet(h * 60 + m) },
                minutes / 60, minutes % 60, DateFormat.is24HourFormat(this)
            ).show()
        }
        return b
    }

    private fun narrowDay(dow: Int): String {
        val c = Calendar.getInstance()
        c.set(Calendar.DAY_OF_WEEK, dow)
        return SimpleDateFormat("EEEEE", Locale.getDefault()).format(c.time)
    }

    private fun switchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit): LinearLayout {
        val r = LinearLayout(this)
        r.orientation = LinearLayout.HORIZONTAL
        r.gravity = Gravity.CENTER_VERTICAL
        r.addView(tv(label, 14f, C.TEXT, COND, 0.03f), lp(0, WRAP, 1f))
        val sw = Switch(this)
        sw.isChecked = checked
        sw.setOnCheckedChangeListener { _, v -> onChange(v) }
        r.addView(sw)
        return r
    }

    private fun setupScreen(): View {
        val (sv, col) = scroller()
        col.addView(tv("SETUP", 20f, C.TEXT, COND, 0.2f), lp(WRAP, WRAP).m(0, 0, 0, dp(10)))

        // standard shift
        val c1 = card("STANDARD SHIFT")
        val times = LinearLayout(this)
        times.orientation = LinearLayout.HORIZONTAL
        times.addView(timeBox("START", prefs.startMin) { prefs.startMin = it; afterSettings() }, lp(0, WRAP, 1f).m(0, 0, dp(6), 0))
        times.addView(timeBox("END", prefs.endMin) { prefs.endMin = it; afterSettings() }, lp(0, WRAP, 1f).m(dp(6), 0, 0, 0))
        c1.addView(times)
        val night = if (prefs.endMin <= prefs.startMin) "  (overnight)" else ""
        c1.addView(tv("= " + Fmt.hm(prefs.shiftMs, false) + " per day" + night, 12f, C.MUTED, MONO_REG), lp(WRAP, WRAP).m(0, dp(8), 0, dp(14)))
        c1.addView(tv("WORK DAYS", 11f, C.MUTED, COND, 0.2f), lp(WRAP, WRAP).m(0, 0, 0, dp(8)))
        val days = LinearLayout(this)
        days.orientation = LinearLayout.HORIZONTAL
        for (k in 0 until 7) {
            val dow = (prefs.weekStart - 1 + k) % 7 + 1
            val on = prefs.isWorkDay(dow)
            days.addView(
                chip(narrowDay(dow), on) {
                    prefs.days = prefs.days xor (1 shl (dow - 1))
                    afterSettings()
                },
                lp(0, WRAP, 1f).m(dp(2), 0, dp(2), 0)
            )
        }
        c1.addView(days, lp(MATCH, WRAP).m(-dp(2), 0, -dp(2), 0))
        col.addView(c1, lp(MATCH, WRAP).m(0, 0, 0, dp(14)))

        // reminders
        val c2 = card("REMINDERS")
        c2.addView(switchRow("Notify me if I miss clocking in or out", prefs.remind) {
            prefs.remind = it
            if (it) askNotificationPermission()
            afterSettings()
        })
        val g = LinearLayout(this)
        g.orientation = LinearLayout.HORIZONTAL
        g.gravity = Gravity.CENTER_VERTICAL
        g.addView(tv("Wait this long past the time", 14f, C.TEXT, COND, 0.03f), lp(0, WRAP, 1f))
        g.addView(chip("−", false) {
            prefs.grace = maxOf(0, prefs.grace - 5)
            afterSettings()
        })
        val gv = tv(prefs.grace.toString() + " min", 14f, C.TEXT, MONO)
        gv.gravity = Gravity.CENTER
        g.addView(gv, lp(dp(70), WRAP))
        g.addView(chip("+", false) {
            prefs.grace = minOf(120, prefs.grace + 5)
            afterSettings()
        })
        c2.addView(g, lp(MATCH, WRAP).m(0, dp(14), 0, 0))
        val nm = getSystemService(NotificationManager::class.java)
        if (prefs.remind && !nm.areNotificationsEnabled()) {
            val warn = tv("Notifications are blocked for this app. Tap to open settings.", 13f, C.ORANGE, COND, 0.03f)
            warn.setPadding(0, dp(14), 0, 0)
            warn.setOnClickListener {
                startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                )
            }
            c2.addView(warn)
        }
        col.addView(c2, lp(MATCH, WRAP).m(0, 0, 0, dp(14)))

        // display
        val c3 = card("DISPLAY")
        c3.addView(switchRow("Decimal hours (7.75 instead of 7:45)", prefs.decimal) {
            prefs.decimal = it
            afterSettings()
        })
        val wk = LinearLayout(this)
        wk.orientation = LinearLayout.HORIZONTAL
        wk.gravity = Gravity.CENTER_VERTICAL
        wk.addView(tv("Week starts on", 14f, C.TEXT, COND, 0.03f), lp(0, WRAP, 1f))
        wk.addView(chip("SUN", prefs.weekStart == Calendar.SUNDAY) {
            prefs.weekStart = Calendar.SUNDAY
            afterSettings()
        }, lp(WRAP, WRAP).m(0, 0, dp(6), 0))
        wk.addView(chip("MON", prefs.weekStart == Calendar.MONDAY) {
            prefs.weekStart = Calendar.MONDAY
            afterSettings()
        })
        c3.addView(wk, lp(MATCH, WRAP).m(0, dp(14), 0, 0))
        col.addView(c3, lp(MATCH, WRAP).m(0, 0, 0, dp(14)))

        col.addView(
            tv("Add the widget: long-press your home screen → Widgets → Bundy.", 12f, C.MUTED, MONO_REG),
            lp(WRAP, WRAP).m(0, dp(4), 0, 0)
        )
        return sv
    }
}
