package app.bundy

import android.content.Context
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService

/** Phone side of the watch link: pushes the current state, and obeys toggle/sync messages from the watch. */
object WearBridge {
    const val PATH_STATE = "/bundy/state"
    const val PATH_TOGGLE = "/bundy/toggle"
    const val PATH_SYNC = "/bundy/sync"

    fun push(ctx: Context) {
        try {
            val db = Db.get(ctx)
            val prefs = Prefs(ctx)
            val now = System.currentTimeMillis()
            val dayStart = Reports.trunc(Period.DAY, now, prefs.weekStart).timeInMillis
            val dayEnd = Reports.endOf(Period.DAY, dayStart)
            var closed = 0L
            for (s in db.startedBetween(dayStart, dayEnd)) {
                val e = s.end
                if (e != null) closed += maxOf(0L, e - s.start)
            }
            val open = db.open()
            val req = PutDataMapRequest.create(PATH_STATE)
            req.dataMap.putLong("open", open?.start ?: 0L)
            req.dataMap.putLong("today", closed)
            req.dataMap.putLong("dayStart", dayStart)
            req.dataMap.putBoolean("dec", prefs.decimal)
            req.dataMap.putLong("ts", now)
            Wearable.getDataClient(ctx).putDataItem(req.asPutDataRequest().setUrgent())
        } catch (e: Exception) {
            // no Play Services or no watch: ignore
        }
    }
}

class PhoneWearService : WearableListenerService() {
    override fun onMessageReceived(event: MessageEvent) {
        when (event.path) {
            WearBridge.PATH_TOGGLE -> ClockOps.toggle(this)
            WearBridge.PATH_SYNC -> WearBridge.push(this)
        }
    }
}
