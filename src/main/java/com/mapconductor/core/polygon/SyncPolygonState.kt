package com.mapconductor.core.polygon

import com.mapconductor.core.InternalMapConductorApi

/** As [com.mapconductor.core.marker.syncMarkerState], for polygons. Holes are copied as given, not unioned here. */
@InternalMapConductorApi
fun syncPolygonState(
    target: PolygonState,
    source: PolygonState,
) {
    target.points = source.points
    target.holes = source.holes
    target.strokeColor = source.strokeColor
    target.strokeWidth = source.strokeWidth
    target.fillColor = source.fillColor
    target.geodesic = source.geodesic
    target.clickable = source.clickable
    target.zIndex = source.zIndex
    target.extra = source.extra
    target.onClick = source.onClick
    target.onAdded = source.onAdded
}
