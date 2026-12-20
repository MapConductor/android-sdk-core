package com.mapconductor.core.map

import com.mapconductor.core.OverlayCollector
import com.mapconductor.core.circle.CircleOverlay
import com.mapconductor.core.circle.CircleState
import com.mapconductor.core.circle.CircleTilingOptions
import com.mapconductor.core.groundimage.GroundImageOverlay
import com.mapconductor.core.groundimage.GroundImageState
import com.mapconductor.core.info.InfoBubbleEntry
import com.mapconductor.core.marker.MarkerAnimationOverlayEntry
import com.mapconductor.core.marker.MarkerAnimationStore
import com.mapconductor.core.marker.MarkerOverlay
import com.mapconductor.core.marker.MarkerState
import com.mapconductor.core.polygon.PolygonOverlay
import com.mapconductor.core.polygon.PolygonState
import com.mapconductor.core.polyline.PolylineOverlay
import com.mapconductor.core.polyline.PolylineState
import com.mapconductor.core.polyline.PolylineTilingOptions
import com.mapconductor.core.raster.RasterLayerOverlay
import com.mapconductor.core.raster.RasterLayerState
import com.mapconductor.settings.Settings
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * What one map collects from its content: a collector per overlay kind, the
 * info bubbles, the running marker animations and the tiling options, plus
 * [buildRegistry] to render them. Every UI layer fills the same one (the
 * Compose content, React Native's view); the provider's scope subclasses it.
 *
 * The same class as ios-sdk-core / js-sdk-core / flatter-sdk-core
 * (MapConductor/parity manifest, `MapViewScope`).
 */
open class MapViewScope {
    val markerCollector =
        OverlayCollector<MarkerState>(
            updateDebounce = Settings.Default.composeEventDebounce,
        )
    val bubbleFlow = MutableStateFlow<MutableMap<String, InfoBubbleEntry>>(mutableMapOf())

    /** The screen-space marker animations running on this map. */
    val markerAnimations = MarkerAnimationStore()

    /** Active screen-space marker animations, keyed by marker id. */
    @Deprecated(
        "Read markerAnimations.entries; an animation leaves when its onFinished is called.",
        ReplaceWith("markerAnimations.entries"),
    )
    val markerAnimationFlow: MutableStateFlow<Map<String, MarkerAnimationOverlayEntry>>
        get() = markerAnimations.flow
    val polylineCollector =
        OverlayCollector<PolylineState>(
            updateDebounce = Settings.Default.composeEventDebounce,
        )

    /**
     * This map's polyline tiling, set by `PolylineTiling`;
     * null keeps the provider's default ([PolylineTilingOptions.Default]).
     */
    val polylineTilingOptions = MutableStateFlow<PolylineTilingOptions?>(null)
    val circleCollector =
        OverlayCollector<CircleState>(
            updateDebounce = Settings.Default.composeEventDebounce,
        )

    /**
     * This map's circle tiling, set by `CircleTiling`;
     * null keeps the provider's default ([CircleTilingOptions.Default]).
     */
    val circleTilingOptions = MutableStateFlow<CircleTilingOptions?>(null)
    val polygonCollector =
        OverlayCollector<PolygonState>(
            updateDebounce = Settings.Default.composeEventDebounce,
        )
    val groundImageCollector =
        OverlayCollector<GroundImageState>(
            updateDebounce = Settings.Default.composeEventDebounce,
        )
    val rasterLayerCollector =
        OverlayCollector<RasterLayerState>(
            updateDebounce = Settings.Default.composeEventDebounce,
        )

    fun buildRegistry(): MapOverlayRegistry {
        val registry = MapOverlayRegistry()
        registry.register(MarkerOverlay(markerCollector.flow))
        registry.register(CircleOverlay(circleCollector.flow, circleTilingOptions))
        registry.register(PolylineOverlay(polylineCollector.flow, polylineTilingOptions))
        registry.register(PolygonOverlay(polygonCollector.flow))
        registry.register(GroundImageOverlay(groundImageCollector.flow))
        registry.register(RasterLayerOverlay(rasterLayerCollector.flow))
        return registry
    }
}
