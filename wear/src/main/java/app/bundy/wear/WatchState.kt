package app.bundy.wear

import android.content.Context
import android.net.Uri
import androidx.wear.tiles.TileService
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable

const val PATH_STATE = "/bundy/state"
const val PATH_TOGGLE = "/bundy/toggle"
const val PATH_SYNC = "/bundy/sync"

/** Last state pushed by the phone (cached so the Tile and app work instantly). */
object WatchState {
    @Volatile
    var listener: (() -> Unit)? = null

    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences("w", Context.MODE_PRIVATE)

    /** Start time of the running shift, 0 if off shift. */
    fun open(ctx: Context): Long = sp(ctx).getLong("open", 0L)

    /** Hours already finished today (ms), not counting a running shift. */
    fun today(ctx: Context): Long = sp(ctx).getLong("today", 0L)

    fun dayStart(ctx: Context): Long = sp(ctx).getLong("dayStart", 0L)
    fun decimal(ctx: Context): Boolean = sp(ctx).getBoolean("dec", false)

    fun save(ctx: Context, m: DataMap) {
        sp(ctx).edit()
            .putLong("open", m.getLong("open"))
            .putLong("today", m.getLong("today"))
            .putLong("dayStart", m.getLong("dayStart"))
            .putBoolean("dec", m.getBoolean("dec"))
            .apply()
    }

    /** Today's total including a running shift (shifts count toward the day they started). */
    fun todayTotal(ctx: Context, now: Long): Long {
        val o = open(ctx)
        return today(ctx) + if (o > 0L && o >= dayStart(ctx)) maxOf(0L, now - o) else 0L
    }

    fun changed(ctx: Context) {
        listener?.invoke()
        try {
            TileService.getUpdater(ctx).requestUpdate(BundyTile::class.java)
        } catch (e: Exception) {
        }
    }

    fun send(ctx: Context, path: String) {
        Wearable.getNodeClient(ctx).connectedNodes.addOnSuccessListener { nodes ->
            for (n in nodes) Wearable.getMessageClient(ctx).sendMessage(n.id, path, ByteArray(0))
        }
    }

    /** Flip locally right away, then ask the phone to do the real thing. */
    fun toggle(ctx: Context) {
        val now = System.currentTimeMillis()
        val o = open(ctx)
        val e = sp(ctx).edit()
        if (o > 0L) {
            if (o >= dayStart(ctx)) e.putLong("today", today(ctx) + maxOf(0L, now - o))
            e.putLong("open", 0L)
        } else {
            e.putLong("open", now)
        }
        e.apply()
        send(ctx, PATH_TOGGLE)
        changed(ctx)
    }

    /** Read the latest stored state from the Data Layer. */
    fun pull(ctx: Context) {
        val uri = Uri.Builder().scheme("wear").path(PATH_STATE).build()
        Wearable.getDataClient(ctx).getDataItems(uri).addOnSuccessListener { buf ->
            for (item in buf) {
                save(ctx, DataMapItem.fromDataItem(item).dataMap)
            }
            buf.release()
            changed(ctx)
        }
    }

    fun hm(ms: Long, decimal: Boolean): String {
        val a = Math.abs(ms)
        if (decimal) return String.format(java.util.Locale.US, "%.2f", a / 3600000.0)
        val m = (a + 30000) / 60000
        return (m / 60).toString() + ":" + String.format(java.util.Locale.US, "%02d", m % 60)
    }
}
