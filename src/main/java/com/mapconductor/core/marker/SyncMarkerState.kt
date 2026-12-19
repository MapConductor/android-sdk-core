package com.mapconductor.core.marker

import com.mapconductor.core.InternalMapConductorApi

/**
 * Copies [source]'s values into [target], the marker already on the map with
 * the same id (see [com.mapconductor.core.OwnedOverlays]). js-sdk-core has the
 * same function. Equal values are left alone by the fields themselves.
 */
@InternalMapConductorApi
fun syncMarkerState(
    target: MarkerState,
    source: MarkerState,
) {
    target.position = source.position
    target.extra = source.extra
    target.icon = source.icon
    target.animate(source.getAnimation())
    target.clickable = source.clickable
    target.draggable = source.draggable
    target.zIndex = source.zIndex
    target.onClick = source.onClick
    target.onDragStart = source.onDragStart
    target.onDrag = source.onDrag
    target.onDragEnd = source.onDragEnd
    target.onAnimateStart = source.onAnimateStart
    target.onAnimateEnd = source.onAnimateEnd
    target.onAdded = source.onAdded
}
