package com.mapconductor.core.polyline

import com.mapconductor.core.InternalMapConductorApi

/** As [com.mapconductor.core.marker.syncMarkerState], for polylines. */
@InternalMapConductorApi
fun syncPolylineState(
    target: PolylineState,
    source: PolylineState,
) {
    target.points = source.points
    target.strokeColor = source.strokeColor
    target.strokeWidth = source.strokeWidth
    target.geodesic = source.geodesic
    target.clickable = source.clickable
    target.zIndex = source.zIndex
    target.extra = source.extra
    target.onClick = source.onClick
    target.onAdded = source.onAdded
}
