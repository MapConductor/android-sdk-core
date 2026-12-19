package com.mapconductor.core.circle

import com.mapconductor.core.InternalMapConductorApi

/** As [com.mapconductor.core.marker.syncMarkerState], for circles. */
@InternalMapConductorApi
fun syncCircleState(
    target: CircleState,
    source: CircleState,
) {
    target.center = source.center
    target.radiusMeters = source.radiusMeters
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
