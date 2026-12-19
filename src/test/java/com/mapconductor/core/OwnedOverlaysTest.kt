package com.mapconductor.core

import com.mapconductor.core.circle.CircleState
import com.mapconductor.core.circle.syncCircleState
import com.mapconductor.core.features.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * What the shared vectors (parity owned-overlays) do not cover: the list
 * that goes to the map, and that the copy is not reported write by write.
 */
class OwnedOverlaysTest {
    private val here = GeoPoint.fromLatLong(35.0, 139.0)

    private fun circle(
        id: String,
        radius: Double = 10.0,
    ) = CircleState(center = here, radiusMeters = radius, id = id)

    @Test
    fun `the handed list holds the first objects, in the order of the new list`() {
        val owned = OwnedOverlays<CircleState>(::syncCircleState)
        val a1 = circle("a")
        val b1 = circle("b")
        owned.set(listOf(a1, b1))

        val change = owned.set(listOf(circle("b", 20.0), circle("c"), circle("a", 30.0)))
        assertEquals(listOf("b", "c", "a"), change.states.map { it.id })
        assertSame(b1, change.states[0])
        assertSame(a1, change.states[2])
        assertEquals(20.0, b1.radiusMeters, 0.0)
        assertEquals(30.0, a1.radiusMeters, 0.0)
    }

    @Test
    fun `an unchanged list is handed over as the same list`() {
        val owned = OwnedOverlays<CircleState>(::syncCircleState)
        val list = listOf(circle("a"), circle("b"))
        owned.set(list)
        assertSame(list, owned.set(list).states)
    }

    @Test
    fun `the copy is not reported to whoever listens to the first object`() {
        val owned = OwnedOverlays<CircleState>(::syncCircleState)
        val a1 = circle("a")
        owned.set(listOf(a1))
        var reported = 0
        a1.mutations.listen { reported++ }

        owned.set(listOf(circle("a", 50.0)))
        assertEquals(0, reported)
        // A write of the app's own is reported again afterwards.
        a1.radiusMeters = 60.0
        assertEquals(1, reported)
    }
}
