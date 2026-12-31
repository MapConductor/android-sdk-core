package com.mapconductor.core.info

import com.mapconductor.core.features.GeoPoint
import com.mapconductor.core.marker.sortByMarkerDrawOrder
import org.junit.Assert.assertEquals
import org.junit.Test

// 吹き出しの重なり順は、付いているマーカーの重なり順と同じ。
class InfoBubbleStackingTest {
    private fun bubble(
        id: String,
        latitude: Double,
        longitude: Double,
        zIndexProvider: (() -> Int?)? = null,
    ) = InfoBubbleEntry(
        id = id,
        positionProvider = { GeoPoint(latitude, longitude, 0.0) },
        content = Unit,
        zIndexProvider = zIndexProvider,
    )

    private fun ids(list: List<InfoBubbleEntry>) = list.map { it.id }

    @Test
    fun bubbleOfMarkerLowerOnScreenIsInFrontWhateverTheAddOrder() {
        // Pier 39 は最後に足すが Coit Tower より北なので奥。
        val bridge = bubble("golden-gate-bridge", 37.8199, -122.4783) { null }
        val tower = bubble("coit-tower", 37.8024, -122.4058) { null }
        val pier = bubble("pier-39", 37.8087, -122.4098) { null }
        val expected = listOf("golden-gate-bridge", "pier-39", "coit-tower")
        assertEquals(expected, ids(sortInfoBubblesForStacking(listOf(bridge, tower, pier))))
        assertEquals(expected, ids(sortInfoBubblesForStacking(listOf(tower, pier, bridge))))
    }

    @Test
    fun followsMarkerZIndexFirstReadWhenSorted() {
        var z: Int? = 1
        val north = bubble("north", 36.0, 139.0) { z }
        val south = bubble("south", 35.0, 139.0) { null }
        assertEquals(listOf("south", "north"), ids(sortInfoBubblesForStacking(listOf(north, south))))
        z = null
        assertEquals(listOf("north", "south"), ids(sortInfoBubblesForStacking(listOf(north, south))))
    }

    @Test
    fun bubbleAtPositionStacksAsMarkerWithNoZIndexThere() {
        val atPoint = bubble("point", 35.0, 139.0)
        val marker = bubble("marker", 36.0, 139.0) { 0 }
        assertEquals(listOf("marker", "point"), ids(sortInfoBubblesForStacking(listOf(atPoint, marker))))
    }

    @Test
    fun turnsWithTheMapAtHeading180NorthernOneIsLowerOnScreen() {
        val north = bubble("north", 36.0, 139.0) { null }
        val south = bubble("south", 35.0, 139.0) { null }
        assertEquals(
            listOf("south", "north"),
            ids(sortInfoBubblesForStacking(listOf(north, south), headingDegrees = 180.0, originLongitude = 139.0)),
        )
    }

    @Test
    fun sortByMarkerDrawOrderKeepsGivenOrderForSameDrawOrder() {
        val items = listOf("a", "b", "c")
        assertEquals(items, sortByMarkerDrawOrder(items, { null }, { GeoPoint(35.0, 139.0, 0.0) }))
    }

    @Test
    fun sortByMarkerDrawOrderPutsLargerZIndexInFront() {
        val items = listOf("front" to 2, "back" to -1, "middle" to null)
        val sorted = sortByMarkerDrawOrder(items, { it.second }, { GeoPoint(35.0, 139.0, 0.0) })
        assertEquals(listOf("back", "middle", "front"), sorted.map { it.first })
    }
}
