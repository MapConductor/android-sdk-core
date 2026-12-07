package com.mapconductor.core.rectangle

import com.mapconductor.core.InternalMapConductorApi
import com.mapconductor.core.polygon.PolygonState

/**
 * The polygon that draws [state]: `Rectangle` and `Rectangles` hand it to
 * the map as a polygon. The same object for as long as the state lives.
 *
 * Kept out of [RectangleState] so that the state stays in the frozen API:
 * the surface check leaves out every class that mentions this annotation.
 */
@InternalMapConductorApi
fun polygonOf(state: RectangleState): PolygonState = state.polygon
