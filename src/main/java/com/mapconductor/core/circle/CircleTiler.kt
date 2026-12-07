package com.mapconductor.core.circle

import com.mapconductor.core.normalizeLng
import com.mapconductor.core.projection.Earth
import com.mapconductor.core.raster.RasterLayerSource
import com.mapconductor.core.raster.RasterLayerState
import com.mapconductor.core.shapetile.ShapeTiler
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sin
import kotlinx.coroutines.flow.StateFlow

/** The id of the raster layer that shows tiled circles. */
const val CIRCLE_TILE_LAYER_ID: String = "mc-circle-tiles"

/** The raster layer state for tiled circles at [template]. */
fun circleTileRasterLayerState(
    template: String,
    tileSize: Int = 256,
): RasterLayerState =
    RasterLayerState(
        id = CIRCLE_TILE_LAYER_ID,
        source = RasterLayerSource.UrlTemplate(template = template, tileSize = tileSize),
    )

/**
 * Decides which of a map's circles are drawn as tiles, keeps them registered
 * with the local tile server, and tells the provider where the tiles are.
 * Used exactly as [com.mapconductor.core.polyline.PolylineTiler]:
 *
 * 1. [route] with the full list on every composition. It returns the ids now
 *    in tiles; the controller keeps those in its [CircleManager] (taps are
 *    resolved there, against the original circles) but gives the map SDK
 *    nothing for them, and removes any native circle it had drawn for one.
 * 2. [update] for an in-place change of a tiled circle, or [remove] when the
 *    change means it can no longer be tiled (it moved onto the antimeridian,
 *    say).
 * 3. [onTemplate] is how the tiles reach the map: a URL template to show as a
 *    raster layer, or null to remove it. A provider with a RasterLayer
 *    controller hands [circleTileRasterLayerState] to its `upsert`, and
 *    removes it with `removeById(CIRCLE_TILE_LAYER_ID)`. The layer belongs to
 *    the circle band: over polygons (and their tiles), under native circles,
 *    polylines (and their tiles) and markers.
 *
 * [options] is read at every [route]: setting it decides again the next time
 * the circles are handed over.
 *
 * Same as js-sdk-core's and ios-sdk-core's `CircleTiler`.
 */
class CircleTiler(
    options: CircleTilingOptions = CircleTilingOptions.Default,
) {
    @Volatile
    var options: CircleTilingOptions = options

    var onTemplate: (suspend (template: String?, tileSize: Int) -> Unit)? = null

    private val tileSet = CircleTileSet()

    private val tiler =
        ShapeTiler(
            tileSet = tileSet.shapes,
            canTile = CircleTileSet::canTile,
            vertexCount = { 0 },
            shouldUseTiles = { count, _ -> this.options.shouldUseTiles(count) },
            idOf = { it.id },
            onTemplate = { template, tileSize -> onTemplate?.invoke(template, tileSize) },
        )

    /** Busy while this tiler takes a list or its tiles are drawn. See [com.mapconductor.core.controller.overlayTileActivity]. */
    internal val activity: StateFlow<Boolean> get() = tileSet.shapes.activity.active

    /** Re-decides tiling for [data] and returns the ids drawn as tiles. */
    suspend fun route(data: List<CircleState>): Set<String> = tiler.route(data)

    /** The states drawn as tiles, as of the last [route]. */
    fun tiledStates(): List<CircleState> = tiler.tiledStates()

    fun isTiled(id: String): Boolean = tiler.isTiled(id)

    internal fun state(id: String): CircleState? = tileSet.shapes.source(id)

    internal fun visitStates(action: (CircleState) -> Unit) = tileSet.shapes.visitSources(action)

    /**
     * The tiled circles a tap at [latitude]/[longitude] can hit: those whose
     * extent (the box the tiles index them by) comes within reach of the point.
     * Found through the tiles' index, so a tap reads a handful of states, not
     * every one; [CircleManager.find] then decides on those states as before.
     *
     * The reach allows for half the widest stroke (pixels, at [metersPerPixel];
     * at least [TAP_STROKE_SLACK_PX], since a stroke that is not drawn, such as a
     * transparent one, still counts for a tap) plus [TAP_SLACK_METERS], for a
     * planar circle's box (along the parallel) against the great-circle distance
     * the tap is decided with.
     */
    internal fun states(
        latitude: Double,
        longitude: Double,
        metersPerPixel: Double,
    ): List<CircleState> {
        val lat = latitude.coerceIn(-MAX_LATITUDE, MAX_LATITUDE)
        val s = sin(lat * PI / 180.0)
        val x = (normalizeLng(longitude) + 180.0) / 360.0
        val y = 0.5 - ln((1 + s) / (1 - s)) / (4 * PI)
        // Mercator units per metre at this latitude.
        val perMeter = 1.0 / (Earth.CIRCUMFERENCE_METERS * max(cos(lat * PI / 180.0), 1e-6))
        val stroke = max(TAP_STROKE_SLACK_PX, tileSet.shapes.maxStroke.toDouble())
        val pad = (metersPerPixel * stroke / 2.0 + TAP_SLACK_METERS) * perMeter
        return tileSet.shapes.sources(x - pad, y - pad, x + pad, y + pad)
    }

    /** An in-place change of a tiled circle; only the tiles it touches are drawn again. */
    fun update(state: CircleState) = tiler.update(state)

    /**
     * Takes one circle out of the tiles, for a change that left it no longer
     * [CircleTileSet.canTile]; only the tiles it was in are drawn again. The
     * controller then hands it to the map SDK.
     */
    fun remove(id: String) = tiler.remove(id)

    /**
     * Releases the tiles when the map goes away. Unlike [clear], it does not
     * call [onTemplate]: there is no map left to remove the layer from.
     */
    fun dispose() = tiler.dispose()

    suspend fun clear() = tiler.clear()

    /** The tile set, for tests that look at the pixels. */
    internal val tiles: CircleTileSet get() = tileSet

    private companion object {
        const val MAX_LATITUDE = 85.05112878
        const val TAP_STROKE_SLACK_PX = 64.0
        const val TAP_SLACK_METERS = 100.0
    }
}
