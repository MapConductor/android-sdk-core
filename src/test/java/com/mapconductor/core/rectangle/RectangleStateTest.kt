package com.mapconductor.core.rectangle

import androidx.compose.ui.graphics.Color
import com.mapconductor.core.features.GeoPoint
import com.mapconductor.core.features.GeoRectBounds
import com.mapconductor.core.polygon.PolygonEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RectangleStateTest {
    private val tokyo = GeoRectBounds(GeoPoint(35.67, 139.75), GeoPoint(35.69, 139.78))

    @Test
    fun theCornersAreThePolygonsRing() {
        val rectangle = RectangleState(tokyo)
        assertEquals(
            listOf(
                GeoPoint(35.67, 139.75),
                GeoPoint(35.67, 139.78),
                GeoPoint(35.69, 139.78),
                GeoPoint(35.69, 139.75),
            ),
            rectangle.polygon.points,
        )
        assertEquals("rectangle:${rectangle.id}", rectangle.polygon.id)
    }

    @Test
    fun newBoundsReshapeTheSamePolygon() {
        val rectangle = RectangleState(tokyo, id = "area")
        val polygon = rectangle.polygon
        rectangle.bounds = GeoRectBounds(GeoPoint(35.0, 139.0), GeoPoint(36.0, 140.0))
        assertSame(polygon, rectangle.polygon)
        assertEquals(GeoPoint(36.0, 140.0), polygon.points[2])
        assertEquals("area", rectangle.id)
    }

    @Test
    fun theBoundsAreCopied() {
        val bounds = GeoRectBounds(GeoPoint(35.67, 139.75), GeoPoint(35.69, 139.78))
        val rectangle = RectangleState(bounds)
        bounds.extend(GeoPoint(40.0, 145.0))
        assertEquals(GeoPoint(35.69, 139.78), rectangle.bounds.northEast)
        rectangle.bounds.extend(GeoPoint(40.0, 145.0))
        assertEquals(GeoPoint(35.69, 139.78), rectangle.bounds.northEast)
    }

    @Test
    fun acrossThe180thMeridianTheShortWay() {
        val rectangle = RectangleState(GeoRectBounds(GeoPoint(-20.0, 170.0), GeoPoint(-10.0, -170.0)))
        assertEquals(190.0, rectangle.polygon.points[1].longitude, 0.0)
    }

    @Test
    fun emptyBoundsDrawNothing() {
        assertTrue(RectangleState(GeoRectBounds()).polygon.points.isEmpty())
    }

    @Test
    fun aTapOnThePolygonIsATapOnTheRectangle() {
        var tapped: RectangleEvent? = null
        val rectangle = RectangleState(tokyo, onClick = { tapped = it })
        rectangle.polygon.onClick!!(PolygonEvent(rectangle.polygon, GeoPoint(35.68, 139.76)))
        assertSame(rectangle, tapped!!.state)
        assertEquals(GeoPoint(35.68, 139.76), tapped!!.clicked)
    }

    @Test
    fun propertiesGoToThePolygon() {
        val rectangle = RectangleState(tokyo)
        rectangle.fillColor = Color.Red
        rectangle.zIndex = 7
        rectangle.clickable = false
        assertEquals(Color.Red, rectangle.polygon.fillColor)
        assertEquals(7, rectangle.polygon.zIndex)
        assertEquals(false, rectangle.polygon.clickable)
    }

    @Test
    fun aCopyIsAnotherRectangle() {
        val rectangle = RectangleState(tokyo, id = "a")
        val copy = rectangle.copy(fillColor = Color.Blue)
        assertNotEquals("a", copy.id)
        assertEquals("a", rectangle.copy(id = "a").id)
        assertEquals(Color.Blue, copy.fillColor)
    }
}
