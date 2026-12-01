package app.bundy

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView

/** Palette: shop-floor graphite, hi-vis lime for "on the clock", signal orange for "stop", caution yellow for chrome. */
object C {
    val BG = Color.parseColor("#12161B")
    val SURF = Color.parseColor("#1B2128")
    val SURF2 = Color.parseColor("#252E38")
    val LINE = Color.parseColor("#2C353F")
    val TEXT = Color.parseColor("#E9EDF0")
    val MUTED = Color.parseColor("#8793A0")
    val LIME = Color.parseColor("#C6F135")
    val ORANGE = Color.parseColor("#FF5A36")
    val YELLOW = Color.parseColor("#FFC400")
}

val MONO: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
val MONO_REG: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
val COND: Typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

fun lp(w: Int, h: Int, weight: Float = 0f): LinearLayout.LayoutParams = LinearLayout.LayoutParams(w, h, weight)

fun LinearLayout.LayoutParams.m(l: Int, t: Int, r: Int, b: Int): LinearLayout.LayoutParams {
    setMargins(l, t, r, b)
    return this
}

fun Context.tv(s: CharSequence, sizeSp: Float, color: Int, face: Typeface? = null, spacing: Float = 0f): TextView {
    val t = TextView(this)
    t.text = s
    t.textSize = sizeSp
    t.setTextColor(color)
    if (face != null) t.typeface = face
    t.letterSpacing = spacing
    t.includeFontPadding = false
    return t
}

fun Context.box(color: Int, radiusDp: Int, strokeColor: Int = 0, strokeDp: Int = 0): GradientDrawable {
    val g = GradientDrawable()
    g.setColor(color)
    g.cornerRadius = dp(radiusDp).toFloat()
    if (strokeDp > 0) g.setStroke(dp(strokeDp), strokeColor)
    return g
}

fun Context.chip(label: String, active: Boolean, onClick: () -> Unit): TextView {
    val t = tv(label, 13f, if (active) C.BG else C.TEXT, COND, 0.1f)
    t.gravity = Gravity.CENTER
    t.setPadding(dp(12), dp(11), dp(12), dp(11))
    t.background = box(if (active) C.YELLOW else C.SURF2, 8)
    t.setOnClickListener { onClick() }
    return t
}

/** Caution-tape strip. */
class Hazard(ctx: Context) : View(ctx) {
    private val yellow = Paint().apply { color = C.YELLOW }
    private val black = Paint().apply { color = Color.BLACK; isAntiAlias = true }
    private val path = Path()

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.drawRect(0f, 0f, w, h, yellow)
        var x = -h
        while (x < w) {
            path.reset()
            path.moveTo(x, h)
            path.lineTo(x + h, 0f)
            path.lineTo(x + h * 2f, 0f)
            path.lineTo(x + h, h)
            path.close()
            canvas.drawPath(path, black)
            x += h * 3f
        }
    }
}

/** Horizontal progress bar with a rounded track. */
class BarView(ctx: Context, private val frac: Float, private val color: Int) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat()
        val r = h / 2f
        p.color = C.LINE
        canvas.drawRoundRect(0f, 0f, width.toFloat(), h, r, r, p)
        val w = width * frac.coerceIn(0f, 1f)
        if (w > 0f) {
            p.color = color
            canvas.drawRoundRect(0f, 0f, maxOf(w, h), h, r, r, p)
        }
    }
}
