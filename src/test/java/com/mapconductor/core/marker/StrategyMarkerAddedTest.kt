package com.mapconductor.core.marker

import com.mapconductor.core.InternalMapConductorApi
import com.mapconductor.core.OverlayAddedListeners
import com.mapconductor.core.features.GeoPoint
import com.mapconductor.core.features.GeoRectBounds
import com.mapconductor.core.map.MapCameraPosition
import com.mapconductor.core.map.MapViewHolderInterface
import com.mapconductor.core.map.VisibleRegion
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/**
 * [StrategyMarkerController.add] reports the states the strategy has taken
 * (`onAdded`, [OverlayAddedListeners]), even those a cluster swallows and that
 * have no entity of their own. The Compose collections inside a
 * MarkerClusterGroup end their add progress on it. js-sdk-core's
 * StrategyMarkerAdded test is the same.
 */
@OptIn(ExperimentalCoroutinesApi::class, InternalMapConductorApi::class)
class StrategyMarkerAddedTest {
    private val bounds = GeoRectBounds(GeoPoint(34.0, 138.0), GeoPoint(36.0, 140.0))
    private val camera =
        MapCameraPosition(
            position = GeoPoint(35.0, 139.0),
            zoom = 10.0,
            visibleRegion = VisibleRegion(bounds, null, null, null, null),
        )

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private class NoRenderer : MarkerOverlayRendererInterface<String> {
        override var animateStartListener: OnMarkerEventHandler? = null
        override var animateEndListener: OnMarkerEventHandler? = null
        override val holder: MapViewHolderInterface<*, *>
            get() = throw UnsupportedOperationException("not used")

        override suspend fun onAdd(data: List<MarkerOverlayRendererInterface.AddParamsInterface>) =
            data.map {
                it.state.id
            }

        override suspend fun onChange(data: List<MarkerOverlayRendererInterface.ChangeParamsInterface<String>>) =
            data.map { it.current.state.id }

        override suspend fun onRemove(data: List<MarkerEntityInterface<String>>) = Unit

        override suspend fun onAnimate(entity: MarkerEntityInterface<String>) = Unit

        override suspend fun onPostProcess() = Unit
    }

    /** Takes every state into one cluster: no state gets an entity. */
    private class OneClusterStrategy : MarkerRenderingStrategyInterface<String> {
        override val markerManager: MarkerManager<String> = MarkerManager.defaultManager()

        override fun clear() = markerManager.clear()

        override suspend fun onUpdate(
            state: MarkerState,
            viewport: GeoRectBounds,
            renderer: MarkerOverlayRendererInterface<String>,
        ): Boolean = true

        override suspend fun onAdd(
            data: List<MarkerState>,
            viewport: GeoRectBounds,
            renderer: MarkerOverlayRendererInterface<String>,
        ): Boolean = true

        override suspend fun onCameraChanged(
            cameraPosition: MapCameraPosition,
            renderer: MarkerOverlayRendererInterface<String>,
        ) = Unit
    }

    private fun marker(
        id: String,
        added: MutableList<String>,
    ) = MarkerState(position = GeoPoint(35.0, 139.0), id = id, onAdded = { added += it.id })

    @Test
    fun `states a cluster swallows are added once`() =
        runTest {
            val added = mutableListOf<String>()
            val heard = mutableListOf<String>()
            val remove = OverlayAddedListeners.add { states -> heard += states.map { it.id } }
            try {
                val controller = StrategyMarkerController(OneClusterStrategy(), NoRenderer())
                controller.onCameraChanged(camera)
                val m1 = marker("m1", added)
                val m2 = marker("m2", added)
                controller.add(listOf(m1, m2))
                assertEquals(listOf("m1", "m2"), added)
                assertEquals(listOf("m1", "m2"), heard)

                // The same list again (a recomposition) is not an add.
                controller.add(listOf(m1, m2))
                assertEquals(listOf("m1", "m2"), added)

                // A new id is; one that left and came back is again.
                controller.add(listOf(m2, marker("m3", added)))
                controller.add(listOf(m1, m2))
                assertEquals(listOf("m1", "m2", "m3", "m1"), added)
            } finally {
                remove()
            }
        }

    @Test
    fun `states held for the first camera are added when it comes`() =
        runTest {
            val added = mutableListOf<String>()
            val controller = StrategyMarkerController(OneClusterStrategy(), NoRenderer())
            controller.add(listOf(marker("m1", added)))
            assertEquals(emptyList<String>(), added)
            controller.onCameraChanged(camera)
            assertEquals(listOf("m1"), added)
        }

    @Test
    fun `clear calls nothing and adding again calls again`() =
        runTest {
            val added = mutableListOf<String>()
            val controller = StrategyMarkerController(OneClusterStrategy(), NoRenderer())
            controller.onCameraChanged(camera)
            val m1 = marker("m1", added)
            controller.add(listOf(m1))
            controller.clear()
            assertEquals(listOf("m1"), added)
            controller.add(listOf(m1))
            assertEquals(listOf("m1", "m1"), added)
        }
}
