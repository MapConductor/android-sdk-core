package com.mapconductor.core.marker

import com.mapconductor.core.InternalMapConductorApi
import com.mapconductor.core.OverlayAddedListeners
import com.mapconductor.core.controller.OnCameraChangeReceiverInterface
import com.mapconductor.core.controller.OverlayHit
import com.mapconductor.core.controller.OverlayKind
import com.mapconductor.core.controller.SlottedOverlayController
import com.mapconductor.core.features.GeoPointInterface
import com.mapconductor.core.features.GeoRectBounds
import com.mapconductor.core.map.MapCameraPosition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

class StrategyMarkerController<ActualMarker>(
    private val strategy: MarkerRenderingStrategyInterface<ActualMarker>,
    override val renderer: MarkerOverlayRendererInterface<ActualMarker>,
) : SlottedOverlayController<
        MarkerState,
        MarkerEntityInterface<ActualMarker>,
    >,
    OnCameraChangeReceiverInterface,
    MarkerEventHostInterface<ActualMarker>,
    MarkerDrawOrderReceiver {
    override val markerManager: MarkerManager<ActualMarker> = strategy.markerManager
    override val zIndex: Int = 10
    private var mapCameraPosition: MapCameraPosition? = null
    private var lastKnownBounds: GeoRectBounds? = null
    private val semaphore = Semaphore(1)
    private var pendingStates: List<MarkerState>? = null

    /** The ids of the last [add], all of which the strategy has (see [add]). */
    private var handed: Set<String> = emptySet()

    override var dragStartListener: OnMarkerEventHandler? = null
    override var dragListener: OnMarkerEventHandler? = null
    override var dragEndListener: OnMarkerEventHandler? = null
    override var animateStartListener: OnMarkerEventHandler? = null
    override var animateEndListener: OnMarkerEventHandler? = null
    override var clickListener: OnMarkerEventHandler? = null

    init {
        renderer.animateStartListener = { state -> dispatchAnimateStart(state) }
        renderer.animateEndListener = { state -> dispatchAnimateEnd(state) }
        (renderer as? AbstractMarkerOverlayRenderer<*, ActualMarker>)?.currentEntity =
            { id -> markerManager.getEntity(id) }
    }

    /**
     * クリックを配送する。
     *
     * `clickable=false` のマーカーには配送しない。マーカーのヒットテスト
     * （[find]）はドラッグの開始判定にも使われるため、そちらでは `clickable` を
     * 見られない（`clickable=false` かつ `draggable=true` のマーカーがドラッグ
     * 不能になってしまう）。判定をここに置くことで、ドラッグを保ったまま
     * どのプロバイダでも同じ挙動になる。
     */
    override fun dispatchClick(state: MarkerState) {
        if (!state.clickable) return
        state.onClick?.invoke(state)
        clickListener?.invoke(state)
    }

    override fun dispatchDragStart(state: MarkerState) {
        state.onDragStart?.invoke(state)
        dragStartListener?.invoke(state)
    }

    override fun dispatchDrag(state: MarkerState) {
        state.onDrag?.invoke(state)
        dragListener?.invoke(state)
    }

    override fun dispatchDragEnd(state: MarkerState) {
        state.onDragEnd?.invoke(state)
        dragEndListener?.invoke(state)
    }

    fun dispatchAnimateStart(state: MarkerState) {
        state.onAnimateStart?.invoke(state)
        animateStartListener?.invoke(state)
    }

    fun dispatchAnimateEnd(state: MarkerState) {
        state.onAnimateEnd?.invoke(state)
        animateEndListener?.invoke(state)
    }

    override suspend fun add(data: List<MarkerState>) {
        val bounds = mapCameraPosition?.visibleRegion?.bounds ?: lastKnownBounds
        if (bounds == null) {
            pendingStates = data
            return
        }
        var added: List<MarkerState> = emptyList()
        semaphore.withPermit {
            strategy.onAdd(
                data = data,
                viewport = bounds,
                renderer = renderer,
            )
            val previous = handed
            added = data.filter { it.id !in previous }
            handed = data.mapTo(HashSet(data.size * 2)) { it.id }
        }
        notifyAdded(added)
    }

    /**
     * A state is on the map once the strategy has it: a clustering strategy
     * draws it as itself or inside a cluster, and the members of a cluster
     * have no entity of their own, so the entities cannot tell. The states new
     * since the last [add] get `onAdded`, and the Compose collections hear of
     * them (their onAddEnd); js-sdk-core / flatter-sdk-core do the same. An
     * id that leaves the list is forgotten, so adding it again calls again;
     * [clear] calls nothing.
     */
    @OptIn(InternalMapConductorApi::class)
    private suspend fun notifyAdded(states: List<MarkerState>) {
        if (states.isEmpty()) return
        if (!OverlayAddedListeners.active && states.none { it.onAdded != null }) return
        // add() runs off the main thread (MarkerRenderingGroup); the callbacks run on it.
        withContext(Dispatchers.Main.immediate) {
            OverlayAddedListeners.notifyAdded(states) { it.onAdded }
        }
    }

    override suspend fun update(state: MarkerState) {
        val bounds = mapCameraPosition?.visibleRegion?.bounds ?: lastKnownBounds ?: return
        semaphore.withPermit {
            strategy.onUpdate(
                state = state,
                viewport = bounds,
                renderer = renderer,
            )
        }
    }

    /**
     * 他の 5 種類・[AbstractMarkerController] の clear() と同じく
     * 「onRemove(全部) → 空にする → onPostProcess」の順に呼ぶ。
     *
     * 以前は strategy.clear() で manager を空にするだけだった。GL 系の描画担当は
     * onRemove では地図に触らず onPostProcess で manager から描き直すので、
     * 呼ばないと clear() の後もマーカーが地図に残る。onRemove はアイコン等の
     * 描画側の資源を返すため。空にするのは strategy.clear() のままにして、
     * ストラテジ固有の後片付け（クラスタの状態など）を保つ。
     * add / update と同じ permit の中で行い、ストラテジの処理と交錯させない。
     */
    override suspend fun clear() {
        semaphore.withPermit {
            val entities = markerManager.allEntities()
            if (entities.isNotEmpty()) renderer.onRemove(entities)
            strategy.clear()
            handed = emptySet()
            // 最初のカメラ待ちで保留していたものも消す。残すと次のカメラで描かれてしまう。
            pendingStates = null
            renderer.onPostProcess()
        }
    }

    override fun getEntity(id: String): MarkerEntityInterface<ActualMarker>? = strategy.markerManager.getEntity(id)

    @OptIn(InternalMapConductorApi::class)
    override fun find(position: GeoPointInterface): MarkerEntityInterface<ActualMarker>? {
        val holder = renderer.holder
        val touchScreen = holder.toScreenOffset(position) ?: return null
        val bounds = MarkerHitPick.searchBounds(position, touchScreen, holder::toScreenOffset) ?: return null
        return MarkerHitPick
            .pick(touchScreen, strategy.markerManager.findMarkersInBounds(bounds), holder::toScreenOffset)
    }

    override suspend fun onCameraChanged(mapCameraPosition: MapCameraPosition) {
        this.mapCameraPosition = mapCameraPosition
        mapCameraPosition.visibleRegion?.bounds?.let { lastKnownBounds = it }
        semaphore.withPermit {
            strategy.onCameraChanged(mapCameraPosition, renderer)
        }
        val pending = pendingStates ?: return
        pendingStates = null
        add(pending)
    }

    override suspend fun onDrawOrderFrameChanged(frame: MarkerDrawOrder.Frame) {
        semaphore.withPermit { renderer.onDrawOrderFrameChanged(frame, markerManager.allEntities()) }
    }

    override fun destroy() {
        strategy.clear()
    }

    override val kind: OverlayKind = OverlayKind.Marker

    /** マーカーは別経路（[com.mapconductor.core.controller.BaseMapViewController.dispatchMarkerTap]）。 */
    override fun resolveTap(position: GeoPointInterface): OverlayHit? = null

    override fun has(id: String): Boolean = markerManager.hasEntity(id)
}
