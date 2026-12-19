package com.mapconductor.core.map

import com.mapconductor.core.circle.CircleState
import com.mapconductor.core.controller.BaseMapViewController
import com.mapconductor.core.features.GeoPoint
import com.mapconductor.core.features.GeoRectBounds
import com.mapconductor.core.marker.MarkerAnimationOverlayHost
import com.mapconductor.core.marker.MarkerOverlay
import com.mapconductor.core.marker.MarkerState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

/**
 * MapViewBinder: what every provider view does with its controller. The four
 * copies it replaced had drifted (two never connected the marker animation
 * host), so the cases pin down what a view gets by calling it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MapViewBinderTest {
    private val scheduler = TestCoroutineScheduler()
    private val dispatcher = StandardTestDispatcher(scheduler)
    private val main = CoroutineScope(dispatcher)

    // The collectors debounce on Dispatchers.Main.
    init {
        Dispatchers.setMain(dispatcher)
    }

    private val state = TestState()
    private val scope = MapViewScope()

    @After
    fun tearDown() = Dispatchers.resetMain()

    private val here = GeoPoint.fromLatLong(35.0, 139.0)

    @Test
    fun `bound, what the collectors hold reaches the controller now and on every change`() {
        val controller = RecordingController()
        val binder = MapViewBinder(state, scope, scope.buildRegistry())
        val c1 = CircleState(id = "c1", center = here, radiusMeters = 5.0)
        scope.circleCollector.flow.value = mutableMapOf("c1" to c1)

        binder.bindOverlays(controller, main)
        scheduler.runCurrent()
        assertEquals(listOf(listOf("c1")), controller.circles)

        val c2 = CircleState(id = "c2", center = here, radiusMeters = 5.0)
        scope.circleCollector.flow.value = mutableMapOf("c1" to c1, "c2" to c2)
        scheduler.runCurrent()
        assertEquals(listOf("c1", "c2"), controller.circles.last())
    }

    @Test
    fun `unbound, changes no longer reach the controller`() {
        val controller = RecordingController()
        val binder = MapViewBinder(state, scope, scope.buildRegistry())
        binder.bindOverlays(controller, main)
        scheduler.runCurrent()
        val before = controller.circles.size

        binder.unbindOverlays()
        scope.circleCollector.flow.value =
            mutableMapOf("c1" to CircleState(id = "c1", center = here, radiusMeters = 5.0))
        scheduler.runCurrent()
        assertEquals(before, controller.circles.size)
        assertNull("the animation host is taken back", controller.animationHost)
    }

    @Test
    fun `every view connects the marker animation host to the scope`() {
        val controller = RecordingController()
        MapViewBinder(state, scope, scope.buildRegistry()).bindOverlays(controller, main)
        assertTrue(controller.animationHost != null)
    }

    @Test
    fun `a host that hands markers over itself gets no marker rendering and no animation host`() {
        val controller = RecordingController()
        val registry = MapOverlayRegistry()
        scope
            .buildRegistry()
            .getAll()
            .filterNot { it is MarkerOverlay }
            .forEach(registry::register)
        scope.markerCollector.flow.value = mutableMapOf("m" to MarkerState(position = here, id = "m"))

        MapViewBinder(state, scope, registry, markers = false).bindOverlays(controller, main)
        scheduler.runCurrent()
        assertEquals(emptyList<List<String>>(), controller.markers)
        assertNull(controller.animationHost)
    }

    @Test
    fun `destroy destroys the controller and every state lets go of it`() {
        val controller = RecordingController()
        val other = TestState()
        state.attach(controller)
        other.attach(controller)
        val binder = MapViewBinder(state, scope, scope.buildRegistry())
        binder.bindOverlays(controller, main)

        binder.destroy(controller, other, null)
        assertTrue(controller.destroyed)
        assertNull(state.attached)
        assertNull(other.attached)
    }

    @Test
    fun `destroy leaves a state that has moved on to another controller`() {
        val old = RecordingController()
        val current = RecordingController()
        state.attach(current)
        MapViewBinder(state, scope, scope.buildRegistry()).destroy(old)
        assertSame(current, state.attached)
    }

    @Test
    fun `ui settings and the camera restriction come from the state and the caller`() {
        val controller = RecordingController()
        val binder = MapViewBinder(state, scope, scope.buildRegistry())
        binder.applyUISettings(controller)
        binder.applyCameraRestriction(controller, null)
        assertSame(state.uiSettings, controller.uiSettings)
        assertEquals(1, controller.restrictions)
    }

    private class TestState : MapViewState<String>(MapCameraPosition.Default) {
        override val id: String = "test"
        override var mapDesignType: String = "design"
        val attached get() = attachedMapController

        fun attach(controller: BaseMapViewController) = attachController(controller, false)
    }

    private class RecordingController : BaseMapViewController() {
        val circles = mutableListOf<List<String>>()
        val markers = mutableListOf<List<String>>()
        var animationHost: MarkerAnimationOverlayHost? = null
        var uiSettings: MapUISettings? = null
        var restrictions = 0
        var destroyed = false

        override val holder get() = throw UnsupportedOperationException()
        override val defaultCoroutine = CoroutineScope(Dispatchers.Unconfined)
        override val mainCoroutine = defaultCoroutine

        override suspend fun compositionCircles(data: List<CircleState>) {
            circles += data.map { it.id }
        }

        override suspend fun compositionMarkers(data: List<MarkerState>) {
            markers += data.map { it.id }
        }

        override fun setMarkerAnimationOverlayHost(host: MarkerAnimationOverlayHost?) {
            animationHost = host
        }

        override fun applyUISettings(settings: MapUISettings) {
            uiSettings = settings
        }

        override fun setCameraRestriction(restriction: CameraRestriction?) {
            restrictions++
        }

        override fun destroy() {
            destroyed = true
        }

        override fun moveCamera(position: MapCameraPosition) = Unit

        override fun animateCamera(
            position: MapCameraPosition,
            duration: Long,
        ) = Unit

        override fun fitBounds(
            bounds: GeoRectBounds,
            padding: Int,
        ) = Unit

        override suspend fun clearOverlays() = Unit
    }
}
