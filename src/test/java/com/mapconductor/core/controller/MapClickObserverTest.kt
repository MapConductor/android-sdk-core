package com.mapconductor.core.controller

import com.mapconductor.core.features.GeoPoint
import com.mapconductor.core.features.GeoPointInterface
import com.mapconductor.core.features.GeoRectBounds
import com.mapconductor.core.map.MapCameraPosition
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers

/**
 * 地図クリックを横で聞く口（addMapClickObserver）。
 *
 * js-sdk-core の `MapClickObserver.test.mjs`、ios-sdk の `MapClickObserverTests` と 1 対 1 で対応する。
 *
 * - アプリのリスナーの後に、登録順で全員に届く（emitMapClick / dispatchTap のどちらでも）。
 * - オーバーレイが取ったクリックは届かない（アプリのリスナーと同じ）。
 * - 返り値の関数で聞くのをやめる。
 */
class MapClickObserverTest {
    private class Controller : BaseMapViewController() {
        override val holder get() = throw UnsupportedOperationException()
        override val defaultCoroutine = CoroutineScope(Dispatchers.Unconfined)
        override val mainCoroutine = defaultCoroutine

        /** Whether a marker takes the tap. */
        var markerTakes = false

        override fun dispatchMarkerTap(position: GeoPointInterface): Boolean = markerTakes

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

    @Test
    fun observersHearMapClicksAfterTheAppAndStopWhenTold() {
        val c = Controller()
        val heard = mutableListOf<Pair<String, Double>>()
        c.setMapClickListener { heard.add("app" to it.latitude) }
        val stopA = c.addMapClickObserver { heard.add("a" to it.latitude) }
        c.addMapClickObserver { heard.add("b" to it.latitude) }
        c.emitMapClick(GeoPoint(latitude = 1.0, longitude = 0.0))
        c.dispatchTap(GeoPoint(latitude = 2.0, longitude = 0.0))
        stopA()
        c.emitMapClick(GeoPoint(latitude = 3.0, longitude = 0.0))
        assertEquals(
            listOf(
                "app" to 1.0,
                "a" to 1.0,
                "b" to 1.0,
                "app" to 2.0,
                "a" to 2.0,
                "b" to 2.0,
                "app" to 3.0,
                "b" to 3.0,
            ),
            heard,
        )
    }

    @Test
    fun aClickAnOverlayTakesIsNotAMapClickForTheObserversEither() {
        val c = Controller()
        val heard = mutableListOf<Double>()
        c.addMapClickObserver { heard.add(it.latitude) }
        c.markerTakes = true
        c.dispatchTap(GeoPoint(latitude = 1.0, longitude = 0.0))
        c.markerTakes = false
        c.dispatchTap(GeoPoint(latitude = 2.0, longitude = 0.0))
        assertEquals(listOf(2.0), heard)
    }
}
