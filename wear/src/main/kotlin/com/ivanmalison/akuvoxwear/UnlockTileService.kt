package com.ivanmalison.akuvoxwear

import android.content.ComponentName
import androidx.wear.protolayout.ActionBuilders.booleanExtra
import androidx.wear.protolayout.ActionBuilders.launchAction
import androidx.wear.protolayout.ActionBuilders.stringExtra
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.DimensionBuilders.weight
import androidx.wear.protolayout.LayoutElementBuilders.Column
import androidx.wear.protolayout.TimelineBuilders.Timeline
import androidx.wear.protolayout.material3.ButtonDefaults.filledTonalButtonColors
import androidx.wear.protolayout.material3.ButtonGroupDefaults.DEFAULT_SPACER_BETWEEN_BUTTON_GROUPS
import androidx.wear.protolayout.material3.MaterialScope
import androidx.wear.protolayout.material3.buttonGroup
import androidx.wear.protolayout.material3.primaryLayout
import androidx.wear.protolayout.material3.text
import androidx.wear.protolayout.material3.textButton
import androidx.wear.protolayout.modifiers.clickable
import androidx.wear.protolayout.types.layoutString
import androidx.wear.tiles.Material3TileService
import androidx.wear.tiles.RequestBuilders.TileRequest
import androidx.wear.tiles.TileBuilders.Tile
import androidx.wear.tiles.tile
import com.ivanmalison.akuvoxwear.protocol.WireProtocol.PinChoice

class UnlockTileService : Material3TileService() {
    override suspend fun MaterialScope.tileResponse(requestParams: TileRequest): Tile {
        fun openAndUnlock(pin: PinChoice) = clickable(
            action = launchAction(
                ComponentName(this@UnlockTileService, MainActivity::class.java),
                mapOf(
                    MainActivity.EXTRA_REQUEST_UNLOCK to booleanExtra(true),
                    MainActivity.EXTRA_PIN to stringExtra(pin.wire),
                ),
            ),
            id = "unlock-${pin.wire}",
        )
        val layout = primaryLayout(
            titleSlot = { text("SmartPlus".layoutString) },
            mainSlot = {
                Column.Builder()
                    .setWidth(expand())
                    .setHeight(expand())
                    .addContent(
                        textButton(
                            onClick = openAndUnlock(PinChoice.DEFAULT),
                            labelContent = { text("Unlock".layoutString) },
                            width = expand(),
                            height = weight(1f),
                        ),
                    )
                    .addContent(DEFAULT_SPACER_BETWEEN_BUTTON_GROUPS)
                    .addContent(
                        buttonGroup(width = expand(), height = weight(1f)) {
                            for ((pin, label) in listOf(PinChoice.PIN to "+ Pin", PinChoice.NO_PIN to "No pin")) {
                                buttonGroupItem {
                                    textButton(
                                        onClick = openAndUnlock(pin),
                                        colors = filledTonalButtonColors(),
                                        labelContent = { text(label.layoutString) },
                                        width = expand(),
                                        height = expand(),
                                    )
                                }
                            }
                        },
                    )
                    .build()
            },
        )
        return tile(Timeline.fromLayoutElement(layout))
    }
}
