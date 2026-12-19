package com.mapconductor.core.parity

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import com.mapconductor.core.AddProgressTracker
import com.mapconductor.core.ComponentState
import com.mapconductor.core.OwnedOverlays
import com.mapconductor.core.StateMutationSignal
import com.mapconductor.core.features.GeoPoint
import com.mapconductor.core.features.GeoRectBounds
import com.mapconductor.core.info.infoBubbleOffset
import com.mapconductor.core.map.AttributionRule
import com.mapconductor.core.map.MapCameraPosition
import com.mapconductor.core.map.VisibleRegion
import com.mapconductor.core.map.resolveAttributionRules
import com.mapconductor.core.map.resolveMapAttributions
import com.mapconductor.core.raster.RasterLayerSource
import com.mapconductor.core.raster.RasterLayerState
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler

/**
 * Runs the shared behaviour vectors of MapConductor/parity against this SDK.
 * The same JSON is run by ios-sdk-core, js-sdk-core and flatter-sdk-core; a
 * case that passes here and fails there (or the reverse) is a drift.
 *
 * The vectors and the manifest live in the parity submodule of the umbrella
 * repository (android-sdk/parity, next to this module). From a lone checkout
 * there are none and the test is skipped; the system property `parity.dir`
 * points elsewhere.
 *
 * Which cases run is the manifest's call, not this file's: a case whose unit
 * is `pending` for android, or `"behaviour": "pending"`, is skipped and
 * reported; every other case must pass, and one without an adapter fails.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Suppress("UNCHECKED_CAST")
class ParityVectorsTest {
    private val platform = "android"

    private val adapters: Map<String, (Map<String, Any?>) -> Any?> =
        mapOf(
            "resolveAttributionRules" to { i -> resolveAttributionRules(rules(i["rules"]), camera(i["camera"])) },
            "resolveMapAttributions" to { i ->
                resolveMapAttributions(rules(i["designRules"]), rasterLayers(i["rasterLayers"]), camera(i["camera"]))
            },
            "AddProgressTracker" to ::addProgress,
            "OwnedOverlays" to ::ownedOverlays,
            "infoBubbleOffset" to { i ->
                infoBubbleOffset(
                    position = offset(i["position"]),
                    iconSize = size(i["iconSize"]),
                    iconAnchor = offset(i["iconAnchor"]),
                    infoAnchor = offset(i["infoAnchor"]),
                    tailOffset = offset(i["tailOffset"]),
                    bubbleSize = size(i["bubbleSize"]),
                ).let { mapOf("x" to it.x.toDouble(), "y" to it.y.toDouble()) }
            },
        )

    @Test
    fun vectors() {
        val parity = File(System.getProperty("parity.dir") ?: "../parity")
        val dir = File(parity, "vectors")
        assumeTrue("no parity at ${parity.absolutePath}", dir.isDirectory)
        val pending = pendingUnits(File(parity, "manifest"))
        val skippedNames = mutableListOf<String>()
        val failures = mutableListOf<String>()
        var ran = 0
        var skipped = 0
        for (file in dir.listFiles { f -> f.name.endsWith(".json") }!!.sortedBy { it.name }) {
            val cases = (ParityJson.parse(file.readText()) as Map<String, Any?>)["cases"] as List<Map<String, Any?>>
            for (case in cases) {
                val name = "${file.name}: ${case["id"]}"
                val fn = case["fn"] as String
                pending[fn]?.let { why ->
                    skipped++
                    skippedNames += "$name ($fn $why)"
                    continue
                }
                val run = adapters[fn]
                if (run == null) {
                    failures +=
                        "$name: $fn is ok on $platform in the parity manifest, but this runner has no adapter for it"
                    continue
                }
                ran++
                val actual = run(case["input"] as Map<String, Any?>)
                if (actual != case["expected"]) failures += "$name: expected ${case["expected"]}, got $actual"
            }
        }
        println("parity vectors: $ran ran, $skipped pending, ${failures.size} failed")
        skippedNames.forEach { println("  skipped: $it") }
        if (failures.isNotEmpty()) fail(failures.joinToString("\n"))
        assertEquals(true, ran > 0)
    }

    /** unit name -> why its cases are skipped on this platform (absent: they must pass). */
    private fun pendingUnits(dir: File): Map<String, String> {
        val pending = mutableMapOf<String, String>()
        for (file in dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty()) {
            val units = (ParityJson.parse(file.readText()) as Map<String, Any?>)["units"] as List<Map<String, Any?>>
            for (unit in units) {
                val entry = unit[platform] as Map<String, Any?>? ?: continue
                val name = unit["name"] as String
                if (entry["status"] == "pending") {
                    pending[name] = "pending on $platform: ${entry["note"] ?: ""}"
                } else if (entry["behaviour"] == "pending") {
                    pending[name] = "behaviour pending on $platform: ${entry["behaviourNote"] ?: ""}"
                }
            }
        }
        return pending
    }

    private fun offset(v: Any?): Offset {
        val m = v as Map<String, Any?>
        return Offset((m["x"] as Double).toFloat(), (m["y"] as Double).toFloat())
    }

    private fun size(v: Any?): Size {
        val m = v as Map<String, Any?>
        return Size((m["width"] as Double).toFloat(), (m["height"] as Double).toFloat())
    }

    private fun point(v: Any?): GeoPoint {
        val m = v as Map<String, Any?>
        return GeoPoint(m["latitude"] as Double, m["longitude"] as Double)
    }

    private fun bounds(v: Any?): GeoRectBounds {
        val m = v as Map<String, Any?>
        return GeoRectBounds(point(m["southWest"]), point(m["northEast"]))
    }

    private fun rules(v: Any?): List<AttributionRule> =
        (v as List<Map<String, Any?>>).map { r ->
            AttributionRule(
                attribution = r["attribution"] as String,
                minZoom = (r["minZoom"] as Double?)?.toInt(),
                maxZoom = (r["maxZoom"] as Double?)?.toInt(),
                bounds = r["bounds"]?.let(::bounds),
            )
        }

    private fun camera(v: Any?): MapCameraPosition {
        val m = v as Map<String, Any?>
        return MapCameraPosition(
            position = point(m["position"]),
            zoom = m["zoom"] as Double,
            visibleRegion = m["visibleBounds"]?.let { VisibleRegion(bounds(it), null, null, null, null) },
        )
    }

    private fun rasterLayers(v: Any?): List<RasterLayerState> =
        (v as List<Map<String, Any?>>).map { layer ->
            val s = layer["source"] as Map<String, Any?>
            val source =
                when (s["type"]) {
                    "UrlTemplate" ->
                        RasterLayerSource.UrlTemplate(
                            template = s["template"] as String,
                            minZoom = (s["minZoom"] as Double?)?.toInt(),
                            maxZoom = (s["maxZoom"] as Double?)?.toInt(),
                            attributionRules = rules(s["attributionRules"] ?: emptyList<Any?>()),
                        )
                    "TileJson" -> RasterLayerSource.TileJson(s["url"] as String)
                    else -> error("unknown source type ${s["type"]}")
                }
            RasterLayerState(source = source, visible = layer["visible"] as Boolean)
        }

    /** One object per vector ref: the same ref is the same object, a new ref with an old id is a new object. */
    private class VectorState(
        override val id: String,
    ) : ComponentState {
        override val mutations = StateMutationSignal()
    }

    /**
     * The vector's steps against the tracker, as a collection drives it, on a
     * clock that only moves when a step says so (from 10000 ms, as fill-expected).
     */
    private fun addProgress(input: Map<String, Any?>): List<String> {
        val scheduler = TestCoroutineScheduler()
        val calls = mutableListOf<String>()
        val tracker =
            AddProgressTracker(
                CoroutineScope(StandardTestDispatcher(scheduler)),
                now = { 10_000 + scheduler.currentTime },
            ).apply {
                onAddStart = { calls += "start $it" }
                onAddProgress = { added, total -> calls += "progress $added/$total" }
                onAddEnd = { calls += "end $it" }
            }
        val objects = mutableMapOf<String, VectorState>()
        var lastIds = emptySet<String>()
        for (step in input["steps"] as List<Map<String, Any?>>) {
            when {
                "set" in step -> {
                    val list =
                        (step["set"] as List<Map<String, Any?>>).map { s ->
                            objects.getOrPut(s["ref"] as String) { VectorState(s["id"] as String) }
                        }
                    val ids = list.mapTo(HashSet()) { it.id }
                    tracker.track(list, ids, tracker.newStates(list, lastIds, wanted = true))
                    lastIds = ids
                }
                "arrived" in step -> tracker.arrived((step["arrived"] as List<String>).map { objects.getValue(it) })
                "drawing" in step -> tracker.drawingChanged(step["drawing"] as Boolean)
                "advance" in step -> {
                    scheduler.advanceTimeBy((step["advance"] as Double).toLong())
                    scheduler.runCurrent()
                }
                else -> error("unknown step $step")
            }
        }
        tracker.dispose()
        return calls
    }

    /** A vector state: [value] stands for every property a syncXxxState copies. */
    private class VectorOverlay(
        override val id: String,
        val ref: String,
        value: Double,
    ) : ComponentState {
        override val mutations = StateMutationSignal()
        var value: Double by mutations.notifying(value)
    }

    /**
     * The vector's lists through OwnedOverlays into a map standing for the
     * collector, as the bulk composables hand them over (removed ids out, the
     * resulting list in), with [others] there from other overlays.
     */
    private fun ownedOverlays(input: Map<String, Any?>): List<Map<String, Any?>> {
        val objects = mutableMapOf<String, VectorOverlay>()

        fun obj(s: Map<String, Any?>) =
            objects.getOrPut(s["ref"] as String) {
                VectorOverlay(s["id"] as String, s["ref"] as String, s["value"] as Double)
            }
        val held = sortedMapOf<String, VectorOverlay>()
        for (s in input["others"] as List<Map<String, Any?>>? ?: emptyList()) obj(s).let { held[it.id] = it }
        val owned = OwnedOverlays<VectorOverlay> { target, source -> target.value = source.value }
        return (input["steps"] as List<Map<String, Any?>>).map { step ->
            val added: List<String>
            val removedIds: List<String>
            if (step["clear"] == true) {
                removedIds = owned.clear().sorted()
                removedIds.forEach(held::remove)
                added = emptyList()
            } else {
                val change = owned.set((step["set"] as List<Map<String, Any?>>).map(::obj))
                change.removedIds.forEach(held::remove)
                change.states.forEach { held[it.id] = it }
                added = change.added.map { it.ref }
                removedIds = change.removedIds.sorted()
            }
            mapOf(
                "added" to added,
                "removedIds" to removedIds,
                "holds" to held.mapValues { (_, s) -> mapOf("ref" to s.ref, "value" to s.value) },
            )
        }
    }
}
