package com.mapconductor.core.marker

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mapconductor.core.features.GeoPoint
import com.mapconductor.core.map.MapViewHolderInterface
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.lang.reflect.Proxy
import android.graphics.Bitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/**
 * A marker hidden for an overlay animation is shown again when its last
 * animation ends, whatever happened to it meanwhile: a newer animation started
 * (the older one does not show it under the newer one), or the state changed
 * and the controller replaced the marker's entity. The renderer below keeps
 * visibility on the entity, as MapLibre's does. js-sdk-core's
 * MarkerAnimationVisibility test is the same.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MarkerAnimationVisibilityTest {
    private val dispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    /** The store never looks at the image; android.jar's Bitmap has no constructor to call on the JVM. */
    private val bitmap: Bitmap =
        Class
            .forName("sun.misc.Unsafe")
            .getDeclaredField("theUnsafe")
            .apply { isAccessible = true }
            .get(null)
            .let { unsafe ->
                val allocate = unsafe.javaClass.getMethod("allocateInstance", Class::class.java)
                allocate.invoke(unsafe, Bitmap::class.java) as Bitmap
            }

    private inner class Icon : MarkerIconInterface {
        override val scale: Float = 1f
        override val anchor: Offset = Offset.Zero
        override val iconSize: Dp = 24.dp
        override val infoAnchor: Offset = Offset.Zero
        override val debug: Boolean = false

        override fun toBitmapIcon() = BitmapIcon(bitmap, Offset.Zero, Size.Zero)
    }

    private val holder =
        Proxy.newProxyInstance(
            MapViewHolderInterface::class.java.classLoader,
            arrayOf(MapViewHolderInterface::class.java),
        ) { _, _, _ -> throw UnsupportedOperationException("not used") } as MapViewHolderInterface<*, *>

    /** Visibility lives on the entity, as in MapLibre's renderer. */
    private class Renderer(
        holder: MapViewHolderInterface<*, *>,
        scope: CoroutineScope,
    ) : AbstractMarkerOverlayRenderer<MapViewHolderInterface<*, *>, String>(holder, scope) {
        override val supportsAnimationOverlay: Boolean = true

        override fun setMarkerVisible(
            markerEntity: MarkerEntityInterface<String>,
            visible: Boolean,
        ) {
            markerEntity.visible = visible
        }

        override fun setMarkerPosition(
            markerEntity: MarkerEntityInterface<String>,
            position: GeoPoint,
        ) = Unit

        override suspend fun onAdd(data: List<MarkerOverlayRendererInterface.AddParamsInterface>) =
            data.map {
                it.state.id
            }

        override suspend fun onChange(data: List<MarkerOverlayRendererInterface.ChangeParamsInterface<String>>) =
            data.map { it.current.state.id }

        override suspend fun onRemove(data: List<MarkerEntityInterface<String>>) = Unit

        override suspend fun onPostProcess() = Unit
    }

    private class Controller(
        manager: MarkerManager<String>,
        renderer: Renderer,
    ) : AbstractMarkerController<String>(manager, renderer)

    private class Map(
        scope: TestScope,
    ) {
        val store = MarkerAnimationStore()
        val manager = MarkerManager.defaultManager<String>()
        val renderer = Renderer(holder = proxyHolder, scope = scope).also { it.animationOverlayHost = store }
        val controller = Controller(manager, renderer)
        val ends = mutableListOf<String>()

        /** What the Compose collection does: a state that changes is handed to the controller. */
        fun watch(
            scope: TestScope,
            state: MarkerState,
        ) {
            state.mutations.listen { scope.launch { controller.update(state) } }
        }

        fun shown(id: String) = manager.getEntity(id)?.visible

        /** The overlay view of the running animation reaches its end. */
        fun finishRunning(id: String) =
            store.entries.value
                .getValue(id)
                .onFinished()

        companion object {
            lateinit var proxyHolder: MapViewHolderInterface<*, *>
        }
    }

    private fun marker(map: Map) =
        MarkerState(
            position = GeoPoint(35.0, 139.0),
            id = "m",
            icon = Icon(),
            onAnimateEnd = { map.ends += "end" },
        )

    private fun TestScope.newMap(): Pair<Map, MarkerState> {
        Map.proxyHolder = holder
        val map = Map(this)
        val m = marker(map)
        map.watch(this, m)
        return map to m
    }

    @Test
    fun `one animation hides the marker and shows it at its end`() =
        runTest(dispatcher) {
            val (map, m) = newMap()
            map.controller.add(listOf(m))
            m.animate(MarkerAnimation.Bounce)
            assertEquals(false, map.shown("m"))
            map.finishRunning("m")
            assertEquals(true, map.shown("m"))
            assertEquals(null, m.getAnimation())
            assertEquals(listOf("end"), map.ends)
        }

    @Test
    fun `a newer animation keeps it hidden, and its end shows it`() =
        runTest(dispatcher) {
            val (map, m) = newMap()
            map.controller.add(listOf(m))
            m.animate(MarkerAnimation.Bounce)
            m.animate(MarkerAnimation.Drop)
            // The Bounce is over (finished by the store), but the Drop runs.
            assertEquals(false, map.shown("m"))
            assertEquals(MarkerAnimation.Drop, m.getAnimation())
            map.finishRunning("m")
            assertEquals(true, map.shown("m"))
            assertEquals(null, m.getAnimation())
            assertEquals(listOf("end", "end"), map.ends)
        }

    @Test
    fun `a change during the animation does not leave it hidden`() =
        runTest(dispatcher) {
            val (map, m) = newMap()
            map.controller.add(listOf(m))
            m.animate(MarkerAnimation.Bounce)
            m.position = GeoPoint(35.001, 139.001)
            assertEquals(false, map.shown("m"))
            map.finishRunning("m")
            assertEquals(true, map.shown("m"))
        }
}
