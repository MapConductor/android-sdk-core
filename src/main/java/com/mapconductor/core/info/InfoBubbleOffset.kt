package com.mapconductor.core.info

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import com.mapconductor.core.InternalMapConductorApi

/**
 * The top-left corner of an info bubble on screen, so that its tail touches
 * the point of the icon it belongs to.
 *
 * @param position the marker's point on screen.
 * @param iconSize the icon as drawn; [Size.Zero] for a bubble at a bare position.
 * @param iconAnchor where on the icon the map point is (0..1); with
 *   (0.5, 0.5) the icon's centre is on [position].
 * @param infoAnchor where on the icon the bubble attaches (0..1).
 * @param tailOffset where on the bubble that point is (0..1); (0.5, 1) is
 *   the middle of its bottom edge.
 * @param bubbleSize the bubble as measured; before it is measured the
 *   result is not where the bubble will be, so do not show it yet.
 *
 * The same arithmetic as js-sdk-core / ios-sdk-core / flatter-sdk-core; the
 * shared cases are MapConductor/parity `vectors/info-bubble.json`.
 */
@InternalMapConductorApi
fun infoBubbleOffset(
    position: Offset,
    iconSize: Size,
    iconAnchor: Offset,
    infoAnchor: Offset,
    tailOffset: Offset,
    bubbleSize: Size,
): Offset {
    fun axis(
        point: Float,
        tail: Float,
        bubble: Float,
        anchor: Float,
        info: Float,
        icon: Float,
    ): Float =
        (
            point +
                (-tail * bubble) + // tail 0.5: the bubble's middle on the point
                ((0.5 - anchor) * icon) + // anchor 0.5: the icon's middle on the map point
                ((info - 0.5) * icon) // info 0.5: the bubble at the icon's middle
        ).toFloat()
    return Offset(
        axis(position.x, tailOffset.x, bubbleSize.width, iconAnchor.x, infoAnchor.x, iconSize.width),
        axis(position.y, tailOffset.y, bubbleSize.height, iconAnchor.y, infoAnchor.y, iconSize.height),
    )
}
