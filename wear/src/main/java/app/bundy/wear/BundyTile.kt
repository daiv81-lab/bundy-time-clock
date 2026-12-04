package app.bundy.wear

import android.graphics.Color
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders
import androidx.wear.protolayout.DimensionBuilders
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/** One-tap clock in/out from the watch face carousel. */
class BundyTile : TileService() {

    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> {
        if (requestParams.currentState.lastClickableId == "toggle") {
            WatchState.toggle(this)
        }
        val tile = TileBuilders.Tile.Builder()
            .setResourcesVersion("1")
            .setFreshnessIntervalMillis(60000L)
            .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(layout()))
            .build()
        return Futures.immediateFuture(tile)
    }

    override fun onTileResourcesRequest(requestParams: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> =
        Futures.immediateFuture(ResourceBuilders.Resources.Builder().setVersion("1").build())

    private fun argb(hex: String): ColorBuilders.ColorProp =
        ColorBuilders.argb(Color.parseColor(hex))

    private fun layout(): LayoutElementBuilders.LayoutElement {
        val now = System.currentTimeMillis()
        val on = WatchState.open(this) > 0L
        val dec = WatchState.decimal(this)
        val bg = "#12161B"
        val color = if (on) "#FF5A36" else "#C6F135"

        val click = ModifiersBuilders.Clickable.Builder()
            .setId("toggle")
            .setOnClick(ActionBuilders.LoadAction.Builder().build())
            .build()

        val button = LayoutElementBuilders.Box.Builder()
            .setWidth(DimensionBuilders.dp(110f))
            .setHeight(DimensionBuilders.dp(110f))
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder()
                    .setBackground(
                        ModifiersBuilders.Background.Builder()
                            .setColor(argb(color))
                            .setCorner(ModifiersBuilders.Corner.Builder().setRadius(DimensionBuilders.dp(55f)).build())
                            .build()
                    )
                    .setClickable(click)
                    .build()
            )
            .addContent(
                LayoutElementBuilders.Text.Builder()
                    .setText(if (on) "OUT" else "IN")
                    .setFontStyle(
                        LayoutElementBuilders.FontStyle.Builder()
                            .setColor(argb(bg))
                            .setSize(DimensionBuilders.sp(30f))
                            .build()
                    )
                    .build()
            )
            .build()

        val status = if (on) "ON SHIFT" else "OFF · TODAY " + WatchState.hm(WatchState.todayTotal(this, now), dec)
        val label = LayoutElementBuilders.Text.Builder()
            .setText(status)
            .setFontStyle(
                LayoutElementBuilders.FontStyle.Builder()
                    .setColor(argb(if (on) "#C6F135" else "#8793A0"))
                    .setSize(DimensionBuilders.sp(13f))
                    .build()
            )
            .build()

        return LayoutElementBuilders.Box.Builder()
            .setWidth(DimensionBuilders.expand())
            .setHeight(DimensionBuilders.expand())
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .addContent(
                LayoutElementBuilders.Column.Builder()
                    .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
                    .addContent(label)
                    .addContent(LayoutElementBuilders.Spacer.Builder().setHeight(DimensionBuilders.dp(8f)).build())
                    .addContent(button)
                    .build()
            )
            .build()
    }
}
