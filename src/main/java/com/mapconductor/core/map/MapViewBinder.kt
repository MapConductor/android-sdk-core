package com.mapconductor.core.map

import com.mapconductor.core.InternalMapConductorApi
import com.mapconductor.core.controller.BaseMapViewController
import com.mapconductor.core.marker.MarkerRenderingSupportKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * What a map view does with its controller, without any UI: every provider's
 * view calls this instead of wiring the controller itself.
 *
 * Before it existed the same wiring was written four times (Compose
 * `MapViewBase`, Longdo's and MapTiler's own views, React Native's extension
 * layer) and the copies had drifted apart: two of them never connected the
 * marker animation host, one never let go of the services it registered.
 *
 * The UI layer still decides *when* (the map is loaded, the view leaves);
 * this decides *what*. It holds no map state: what it needs from one is
 * passed in, so a host without a `MapViewState` (React Native's view) uses
 * it the same way. ios-sdk-core / js-sdk-core / flatter-sdk-core have the
 * same class (MapConductor/parity manifest, `MapViewBinder`).
 *
 * @param registry what the content's overlays render through: the one the
 *   view hands its content (`LocalMapOverlayRegistry`), usually
 *   [MapViewScope.buildRegistry]. Fixed for the life of the view.
 * @param markers false when the host hands markers to the controller itself
 *   (React Native, for large marker sets; its registry then has no
 *   `MarkerOverlay`): marker updates are not routed and no marker animation
 *   host is set.
 */
@InternalMapConductorApi
class MapViewBinder(
    val scope: MapViewScope,
    val registry: MapOverlayRegistry,
    private val markers: Boolean = true,
) {
    private var bound: BaseMapViewController? = null
    private var rendering: Job? = null

    /**
     * The map is loaded and [controller] draws on it: render what the
     * collectors hold now and whenever it changes, send in-place state
     * changes to the controller, and show marker animations through
     * [MapViewScope.markerAnimationFlow]. Rendering runs in [coroutineScope]
     * (the UI layer's main-thread scope) until [unbindOverlays].
     */
    fun bindOverlays(
        controller: BaseMapViewController,
        coroutineScope: CoroutineScope,
    ) {
        unbindOverlays()
        bound = controller
        with(scope) {
            if (markers) {
                markerCollector.setUpdateHandler { if (controller.hasMarker(it)) controller.updateMarker(it) }
            }
            circleCollector.setUpdateHandler { if (controller.hasCircle(it)) controller.updateCircle(it) }
            polylineCollector.setUpdateHandler { if (controller.hasPolyline(it)) controller.updatePolyline(it) }
            polygonCollector.setUpdateHandler { if (controller.hasPolygon(it)) controller.updatePolygon(it) }
            groundImageCollector.setUpdateHandler {
                if (controller.hasGroundImage(it)) controller.updateGroundImage(it)
            }
            rasterLayerCollector.setUpdateHandler {
                if (controller.hasRasterLayer(it)) controller.updateRasterLayer(it)
            }
            if (markers) {
                controller.setMarkerAnimationOverlayHost { entry ->
                    markerAnimationFlow.update { it + (entry.id to entry) }
                }
            }
        }
        rendering =
            coroutineScope.launch {
                for (overlay in registry.getAll()) {
                    @Suppress("UNCHECKED_CAST")
                    val typed = overlay as MapOverlayInterface<Any>
                    // A newer list replaces one still being rendered.
                    launch { typed.flow.collectLatest { typed.render(it, controller) } }
                }
            }
    }

    /** Stops what [bindOverlays] started. The overlays stay on the map. */
    fun unbindOverlays() {
        rendering?.cancel()
        rendering = null
        val controller = bound ?: return
        bound = null
        with(scope) {
            if (markers) {
                controller.setMarkerAnimationOverlayHost(null)
                markerAnimationFlow.value = emptyMap()
                markerCollector.setUpdateHandler(null)
            }
            circleCollector.setUpdateHandler(null)
            polylineCollector.setUpdateHandler(null)
            polygonCollector.setUpdateHandler(null)
            groundImageCollector.setUpdateHandler(null)
            rasterLayerCollector.setUpdateHandler(null)
        }
    }

    /** The gesture flags, now. Call again whenever they change. */
    fun applyUISettings(
        controller: BaseMapViewController,
        settings: MapUISettings,
    ) {
        controller.applyUISettings(settings)
    }

    /** null lifts it. Call again whenever it changes: applying it only once left it in force. */
    fun applyCameraRestriction(
        controller: BaseMapViewController,
        restriction: CameraRestriction?,
    ) {
        controller.setCameraRestriction(restriction)
    }

    /**
     * The view is leaving: destroy [controller] (overlays first, while the map
     * still lives) and make the states let go of it. The state outlives the
     * map (apps keep it, for instance one per provider while switching);
     * holding the destroyed controller it would keep every overlay of the old
     * map. A state lets go only if this controller is the one attached to it.
     */
    fun destroy(
        controller: BaseMapViewController,
        vararg states: MapViewStateInterface<*>?,
    ) {
        unbindOverlays()
        controller.destroy()
        states.toSet().forEach { (it as? MapViewState<*>)?.detachController(controller) }
    }

    /**
     * Take back what the provider registered on the state for this map. The
     * registry belongs to the state, which outlives the view; a capability
     * left there holds the dead controller (and, for vector styles, the whole
     * old map). `remove`, not `clear`, so others' capabilities stay.
     */
    fun releaseServices(registry: MutableMapServiceRegistry) {
        registry.remove(MarkerRenderingSupportKey)
        registry.remove(VectorStyleSupportKey)
        registry.remove(VectorStyleMutationSupportKey)
    }
}
