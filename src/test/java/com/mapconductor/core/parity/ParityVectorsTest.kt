package com.mapconductor.core.parity

import com.mapconductor.core.features.GeoPoint
import com.mapconductor.core.features.GeoRectBounds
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

/**
 * Runs the shared behaviour vectors of MapConductor/parity against this SDK.
 * The same JSON is run by ios-sdk-core, js-sdk-core and flatter-sdk-core; a
 * case that passes here and fails there (or the reverse) is a drift.
 *
 * The vectors live in the parity submodule of the umbrella repository
 * (android-sdk/parity, next to this module). From a lone checkout there are
 * none and the test is skipped; the system property `parity.vectors` points
 * elsewhere.
 */
@Suppress("UNCHECKED_CAST")
class ParityVectorsTest {
    /** Functions the manifest still marks `pending` for android. Remove a name when it lands. */
    private val pending = emptySet<String>()

    private val adapters: Map<String, (Map<String, Any?>) -> Any?> =
        mapOf(
            "resolveAttributionRules" to { i -> resolveAttributionRules(rules(i["rules"]), camera(i["camera"])) },
            "resolveMapAttributions" to { i ->
                resolveMapAttributions(rules(i["designRules"]), rasterLayers(i["rasterLayers"]), camera(i["camera"]))
            },
        )

    @Test
    fun vectors() {
        val dir = File(System.getProperty("parity.vectors") ?: "../parity/vectors")
        assumeTrue("no parity vectors at ${dir.absolutePath}", dir.isDirectory)
        val failures = mutableListOf<String>()
        var ran = 0
        var skipped = 0
        for (file in dir.listFiles { f -> f.name.endsWith(".json") }!!.sortedBy { it.name }) {
            val cases = (ParityJson.parse(file.readText()) as Map<String, Any?>)["cases"] as List<Map<String, Any?>>
            for (case in cases) {
                val name = "${file.name}: ${case["id"]}"
                val fn = case["fn"] as String
                val run = adapters[fn]
                if (run == null) {
                    if (fn in pending) skipped++ else failures += "$name: no adapter for $fn (add one, or list it as pending)"
                    continue
                }
                ran++
                val actual = run(case["input"] as Map<String, Any?>)
                if (actual != case["expected"]) failures += "$name: expected ${case["expected"]}, got $actual"
            }
        }
        println("parity vectors: $ran ran, $skipped pending, ${failures.size} failed")
        if (failures.isNotEmpty()) fail(failures.joinToString("\n"))
        assertEquals(true, ran > 0)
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
}
