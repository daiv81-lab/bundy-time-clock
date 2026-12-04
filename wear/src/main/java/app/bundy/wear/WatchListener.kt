package app.bundy.wear

import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.WearableListenerService

/** Receives state pushes from the phone, even when the watch app isn't open. */
class WatchListener : WearableListenerService() {
    override fun onDataChanged(events: DataEventBuffer) {
        for (e in events) {
            if (e.type == DataEvent.TYPE_CHANGED && e.dataItem.uri.path == PATH_STATE) {
                WatchState.save(this, DataMapItem.fromDataItem(e.dataItem).dataMap)
                WatchState.changed(this)
            }
        }
    }
}
