package com.mapconductor.core.info

import androidx.compose.ui.geometry.Offset
import com.mapconductor.core.features.GeoPointInterface
import com.mapconductor.core.marker.MarkerIconInterface

/**
 * A bubble on a map: what it is attached to and what it shows.
 *
 * [content] is the UI layer's own handle for the bubble's content (the
 * Compose layer keeps a `@Composable () -> Unit` here); core never looks
 * inside it. js-sdk-core's `InfoBubbleEntry` has the same fields.
 */
class InfoBubbleEntry(
    val id: String,
    /** Read whenever the bubble is placed, so it follows a moving marker. */
    val positionProvider: () -> GeoPointInterface,
    val icon: MarkerIconInterface? = null,
    val tailOffset: Offset = Offset(0.5f, 1.0f),
    val content: Any,
    /**
     * 吹き出しが付いているマーカーの `zIndex`。重ねるとき（[sortInfoBubblesForStacking]）に
     * 読むので、後から変わっても追う。座標に出す吹き出しでは null。
     */
    val zIndexProvider: (() -> Int?)? = null,
)
