package com.mapconductor.core.info

import com.mapconductor.core.marker.sortByMarkerDrawOrder

/**
 * 吹き出しを奥から手前の順に並べる。各吹き出しは付いているマーカーとして重ねるので、
 * 手前のマーカーの吹き出しが手前に来る（座標に出す吹き出しは、その地点の `zIndex`
 * 未指定のマーカーとして）。同じ順のものは [bubbles] の順を保つ。
 *
 * [headingDegrees] と [originLongitude] はカメラのもので、
 * [com.mapconductor.core.marker.MarkerDrawOrder.of] と同じ規約。UI 層はこの順で描く。
 *
 * js-sdk-core の `sortInfoBubblesForStacking` と同じもの。
 */
fun <B : InfoBubbleEntry> sortInfoBubblesForStacking(
    bubbles: Iterable<B>,
    headingDegrees: Double = 0.0,
    originLongitude: Double = 0.0,
): List<B> =
    sortByMarkerDrawOrder(
        items = bubbles,
        zIndexOf = { it.zIndexProvider?.invoke() },
        positionOf = { it.positionProvider() },
        headingDegrees = headingDegrees,
        originLongitude = originLongitude,
    )
