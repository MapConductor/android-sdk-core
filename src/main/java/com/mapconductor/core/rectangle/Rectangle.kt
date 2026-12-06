package com.mapconductor.core.rectangle

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mapconductor.core.features.GeoPoint
import com.mapconductor.core.features.GeoPointInterface
import com.mapconductor.core.features.GeoRectBounds
import com.mapconductor.core.polygon.PolygonEvent
import com.mapconductor.core.polygon.PolygonState
import java.io.Serializable

/**
 * A rectangle between two corners: edges along a meridian and a parallel.
 *
 * Unlike a polygon made from the corners once, the rectangle keeps its
 * [bounds]: assign new bounds and the rectangle on the map changes shape in
 * place, which is what an area being chosen by dragging two markers needs.
 *
 * A rectangle whose east edge is west of its west edge crosses the 180th
 * meridian and is drawn the short way across it. Empty bounds draw nothing.
 *
 * It is drawn as a polygon, so it sits where polygons sit among the
 * overlays and is tiled with them.
 */
class RectangleState(
    bounds: GeoRectBounds,
    id: String? = null,
    strokeColor: Color = Color.Black,
    strokeWidth: Dp = 1.dp,
    fillColor: Color = Color.Transparent,
    clickable: Boolean = true,
    zIndex: Int = 0,
    extra: Serializable? = null,
    onClick: OnRectangleEventHandler? = null,
    onAdded: OnRectangleAddedHandler? = null,
) {
    val id: String =
        id ?: listOf(
            boundsHashCode(bounds),
            strokeColor.hashCode(),
            strokeWidth.hashCode(),
            fillColor.hashCode(),
            clickable.hashCode(),
            extra?.hashCode() ?: 0,
        ).reduce { result, hash -> 31 * result + hash }.toString()

    /**
     * The polygon that draws this rectangle, for the map components through
     * [polygonOf]. Its id is this rectangle's id with `rectangle:` in front,
     * so it never takes the place of a polygon.
     */
    internal val polygon: PolygonState =
        PolygonState(
            points = corners(bounds),
            id = "rectangle:${this.id}",
            strokeColor = strokeColor,
            strokeWidth = strokeWidth,
            fillColor = fillColor,
            geodesic = false,
            clickable = clickable,
            zIndex = zIndex,
            extra = extra,
            onClick = { event: PolygonEvent -> this.onClick?.invoke(RectangleEvent(this, event.clicked)) },
            onAdded = { this.onAdded?.invoke(this) },
        )

    private var _bounds: GeoRectBounds = copyOf(bounds)

    /**
     * The corners. A copy is kept: extending the bounds that were assigned
     * does not change the rectangle; assign them again.
     */
    var bounds: GeoRectBounds
        get() = copyOf(_bounds)
        set(value) {
            _bounds = copyOf(value)
            polygon.points = corners(value)
        }

    var strokeColor: Color
        get() = polygon.strokeColor
        set(value) {
            polygon.strokeColor = value
        }
    var strokeWidth: Dp
        get() = polygon.strokeWidth
        set(value) {
            polygon.strokeWidth = value
        }
    var fillColor: Color
        get() = polygon.fillColor
        set(value) {
            polygon.fillColor = value
        }

    /** Whether taps stop here; `false` lets them through, as for a polygon. */
    var clickable: Boolean
        get() = polygon.clickable
        set(value) {
            polygon.clickable = value
        }
    var zIndex: Int
        get() = polygon.zIndex
        set(value) {
            polygon.zIndex = value
        }
    var extra: Serializable?
        get() = polygon.extra
        set(value) {
            polygon.extra = value
        }

    var onClick: OnRectangleEventHandler? = onClick

    /** Called as `PolygonState.onAdded` is, with this rectangle. */
    var onAdded: OnRectangleAddedHandler? = onAdded

    /**
     * Copies this state, carrying every property over unless overridden.
     * As for the other states, [id] is recomputed unless one is passed.
     */
    fun copy(
        bounds: GeoRectBounds = this.bounds,
        id: String? = null,
        strokeColor: Color = this.strokeColor,
        strokeWidth: Dp = this.strokeWidth,
        fillColor: Color = this.fillColor,
        clickable: Boolean = this.clickable,
        zIndex: Int = this.zIndex,
        extra: Serializable? = this.extra,
        onClick: OnRectangleEventHandler? = this.onClick,
        onAdded: OnRectangleAddedHandler? = this.onAdded,
    ): RectangleState =
        RectangleState(
            bounds = bounds,
            id = id,
            strokeColor = strokeColor,
            strokeWidth = strokeWidth,
            fillColor = fillColor,
            clickable = clickable,
            zIndex = zIndex,
            extra = extra,
            onClick = onClick,
            onAdded = onAdded,
        )

    override fun equals(other: Any?): Boolean {
        val that = other as? RectangleState ?: return false
        return polygon == that.polygon
    }

    override fun hashCode(): Int = polygon.hashCode()
}

class RectangleEvent(
    val state: RectangleState,
    /** Where it was tapped, already wrapped into [-180, 180] by the polygon event. */
    val clicked: GeoPointInterface,
)

typealias OnRectangleEventHandler = (RectangleEvent) -> Unit

/** Receives the state whose rectangle was just added to the map. */
typealias OnRectangleAddedHandler = (RectangleState) -> Unit

private fun copyOf(bounds: GeoRectBounds): GeoRectBounds = GeoRectBounds(bounds.southWest, bounds.northEast)

private fun boundsHashCode(bounds: GeoRectBounds): Int =
    31 * (bounds.southWest?.hashCode() ?: 0) + (bounds.northEast?.hashCode() ?: 0)

/**
 * The ring, from the south-west corner anticlockwise. Across the 180th
 * meridian the east edge goes past 180 so the ring takes the short way.
 */
private fun corners(bounds: GeoRectBounds): List<GeoPointInterface> {
    val sw = bounds.southWest ?: return emptyList()
    val ne = bounds.northEast ?: return emptyList()
    val west = sw.longitude
    val east = if (ne.longitude < west) ne.longitude + 360.0 else ne.longitude
    return listOf(
        GeoPoint.fromLatLong(sw.latitude, west),
        GeoPoint.fromLatLong(sw.latitude, east),
        GeoPoint.fromLatLong(ne.latitude, east),
        GeoPoint.fromLatLong(ne.latitude, west),
    )
}
