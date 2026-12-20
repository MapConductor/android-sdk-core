package com.mapconductor.core.marker

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import com.mapconductor.core.features.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import android.graphics.Bitmap

/** The rules of ios-sdk-core's / flatter-sdk-core's MarkerAnimationStore (MapConductor/parity). */
class MarkerAnimationStoreTest {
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

    private fun entry(
        id: String,
        onFinished: () -> Unit,
    ) = MarkerAnimationOverlayEntry(
        id = id,
        state = MarkerState(position = GeoPoint(0.0, 0.0), id = id),
        icon = BitmapIcon(bitmap, Offset.Zero, Size.Zero),
        animation = MarkerAnimation.Bounce,
        durationMillis = 2000,
        onFinished = onFinished,
    )

    @Test
    fun `an animation leaves when it finishes, once`() {
        val store = MarkerAnimationStore()
        var finished = 0
        store.start(entry("a") { finished++ })
        assertEquals(
            listOf("a"),
            store.entries.value.keys
                .toList(),
        )
        val running = store.entries.value.getValue("a")
        running.onFinished()
        running.onFinished()
        assertTrue(store.entries.value.isEmpty())
        assertEquals(1, finished)
    }

    @Test
    fun `a new animation of a marker finishes the old one first`() {
        val store = MarkerAnimationStore()
        val finished = mutableListOf<String>()
        store.start(entry("a") { finished += "old" })
        val old = store.entries.value.getValue("a")
        store.start(entry("a") { finished += "new" })
        assertEquals(listOf("old"), finished)
        assertEquals(1, store.entries.value.size)

        // The old one's view finishing late does not take the new one off.
        old.onFinished()
        assertEquals(1, store.entries.value.size)
        assertEquals(listOf("old"), finished)
    }

    @Test
    fun `clear takes them off without finishing them, finishAll finishes every one`() {
        val store = MarkerAnimationStore()
        val finished = mutableListOf<String>()
        store.start(entry("a") { finished += "a" })
        store.clear()
        assertTrue(store.entries.value.isEmpty())
        assertEquals(emptyList<String>(), finished)

        store.start(entry("a") { finished += "a" })
        store.start(entry("b") { finished += "b" })
        store.finishAll()
        assertEquals(listOf("a", "b"), finished)
        assertTrue(store.entries.value.isEmpty())
    }
}
