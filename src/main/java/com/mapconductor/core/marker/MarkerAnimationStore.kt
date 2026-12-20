package com.mapconductor.core.marker

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The marker animations running on one map, as the marker renderers start
 * them: ios-sdk-core's, js-sdk-core's and flatter-sdk-core's
 * `MarkerAnimationStore` (MapConductor/parity manifest).
 *
 * [MapViewBinder][com.mapconductor.core.map.MapViewBinder] hands it to the
 * renderers as their [MarkerAnimationOverlayHost]; the UI layer's
 * `MarkerAnimationOverlayLayer` shows [entries].
 *
 * An animation leaves when its `onFinished` is called, by whoever shows it.
 * A new animation for a marker that is still animating finishes the old one
 * first, so its side effects (showing the native marker again) still happen,
 * and the old one finishing late does not take the new one off.
 *
 * Main thread, as the renderers start animations and the UI layer finishes
 * them.
 */
class MarkerAnimationStore : MarkerAnimationOverlayHost {
    internal val flow = MutableStateFlow<Map<String, MarkerAnimationOverlayEntry>>(emptyMap())

    /** The running animations by marker id, in the order they started. */
    val entries: StateFlow<Map<String, MarkerAnimationOverlayEntry>> = flow.asStateFlow()

    override fun start(entry: MarkerAnimationOverlayEntry) {
        flow.value[entry.id]?.onFinished?.invoke()
        lateinit var running: MarkerAnimationOverlayEntry
        var finished = false
        running =
            entry.copy(onFinished = {
                if (!finished) {
                    finished = true
                    remove(running)
                    entry.onFinished()
                }
            })
        flow.value = flow.value + (entry.id to running)
    }

    /** Takes every animation off without finishing it (the map is unbound). */
    fun clear() {
        flow.value = emptyMap()
    }

    /** Finishes every running animation now (calling its `onFinished`). */
    fun finishAll() {
        for (entry in flow.value.values.toList()) entry.onFinished()
    }

    /** Takes [entry] off unless a newer animation of its marker replaced it. */
    private fun remove(entry: MarkerAnimationOverlayEntry) {
        val running = flow.value
        if (running[entry.id] === entry) flow.value = running - entry.id
    }
}
