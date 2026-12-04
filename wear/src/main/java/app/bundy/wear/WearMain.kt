package app.bundy.wear

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.SystemClock
import android.text.format.DateFormat
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.Chronometer
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Date

class WearMain : Activity() {

    private val bg = Color.parseColor("#12161B")
    private val lime = Color.parseColor("#C6F135")
    private val orange = Color.parseColor("#FF5A36")
    private val muted = Color.parseColor("#8793A0")
    private val text = Color.parseColor("#E9EDF0")
    private lateinit var root: FrameLayout

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        root = FrameLayout(this)
        root.setBackgroundColor(bg)
        setContentView(root)
        render()
    }

    override fun onResume() {
        super.onResume()
        WatchState.listener = { runOnUiThread { render() } }
        WatchState.send(this, PATH_SYNC)
        WatchState.pull(this)
        render()
    }

    override fun onPause() {
        WatchState.listener = null
        super.onPause()
    }

    private fun label(s: String, sizeSp: Float, color: Int, bold: Boolean): TextView {
        val t = TextView(this)
        t.text = s
        t.textSize = sizeSp
        t.setTextColor(color)
        t.typeface = if (bold) Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) else Typeface.create("sans-serif-condensed", Typeface.BOLD)
        t.gravity = Gravity.CENTER
        t.includeFontPadding = false
        return t
    }

    private fun render() {
        root.removeAllViews()
        val now = System.currentTimeMillis()
        val open = WatchState.open(this)
        val on = open > 0L
        val dec = WatchState.decimal(this)

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.CENTER
        col.setPadding(dp(14), dp(10), dp(14), dp(10))

        val status = if (on) "ON SHIFT · " + DateFormat.getTimeFormat(this).format(Date(open)) else "OFF SHIFT"
        col.addView(label(status, 12f, if (on) lime else muted, false))

        val color = if (on) orange else lime
        val btn = label(if (on) "OUT" else "IN", 30f, bg, false)
        val fill = GradientDrawable()
        fill.shape = GradientDrawable.OVAL
        fill.setColor(color)
        btn.background = fill
        btn.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            WatchState.toggle(this)
        }
        val lp = LinearLayout.LayoutParams(dp(104), dp(104))
        lp.setMargins(0, dp(6), 0, dp(6))
        col.addView(btn, lp)

        if (on) {
            val ch = Chronometer(this)
            ch.base = SystemClock.elapsedRealtime() - (now - open)
            ch.textSize = 22f
            ch.setTextColor(text)
            ch.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            ch.gravity = Gravity.CENTER
            ch.start()
            col.addView(ch)
        } else {
            col.addView(label("TODAY " + WatchState.hm(WatchState.todayTotal(this, now), dec), 18f, text, true))
        }

        root.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }
}
