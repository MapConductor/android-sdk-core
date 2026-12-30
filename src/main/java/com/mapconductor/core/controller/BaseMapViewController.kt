package com.mapconductor.core.controller

import com.mapconductor.core.OnCameraMoveHandler
import com.mapconductor.core.OnMapEventHandler
import com.mapconductor.core.OnMapInitializedHandler
import com.mapconductor.core.circle.CircleCapableInterface
import com.mapconductor.core.circle.CircleController
import com.mapconductor.core.circle.CircleState
import com.mapconductor.core.circle.CircleTiler
import com.mapconductor.core.circle.OnCircleEventHandler
import com.mapconductor.core.features.GeoPoint
import com.mapconductor.core.features.GeoPointInterface
import com.mapconductor.core.groundimage.GroundImageCapableInterface
import com.mapconductor.core.groundimage.GroundImageState
import com.mapconductor.core.groundimage.OnGroundImageEventHandler
import com.mapconductor.core.map.CameraRestriction
import com.mapconductor.core.map.MapCameraPosition
import com.mapconductor.core.map.MapDiagnostics
import com.mapconductor.core.map.MapViewHolderInterface
import com.mapconductor.core.marker.MarkerAnimationOverlayHost
import com.mapconductor.core.marker.MarkerCapableInterface
import com.mapconductor.core.marker.MarkerDrawOrder
import com.mapconductor.core.marker.MarkerDrawOrderReceiver
import com.mapconductor.core.marker.MarkerDrawOrderTracker
import com.mapconductor.core.marker.MarkerState
import com.mapconductor.core.marker.OnMarkerEventHandler
import com.mapconductor.core.marker.StrategyMarkerController
import com.mapconductor.core.polygon.OnPolygonEventHandler
import com.mapconductor.core.polygon.PolygonCapableInterface
import com.mapconductor.core.polygon.PolygonController
import com.mapconductor.core.polygon.PolygonState
import com.mapconductor.core.polygon.PolygonTiler
import com.mapconductor.core.polyline.OnPolylineEventHandler
import com.mapconductor.core.polyline.PolylineCapableInterface
import com.mapconductor.core.polyline.PolylineController
import com.mapconductor.core.polyline.PolylineState
import com.mapconductor.core.polyline.PolylineTiler
import com.mapconductor.core.raster.RasterLayerCapableInterface
import com.mapconductor.core.raster.RasterLayerController
import com.mapconductor.core.raster.RasterLayerState
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

abstract class BaseMapViewController :
    MapViewControllerInterface,
    MarkerCapableInterface,
    PolylineCapableInterface,
    PolygonCapableInterface,
    CircleCapableInterface,
    GroundImageCapableInterface,
    RasterLayerCapableInterface {
    abstract override val holder: MapViewHolderInterface<*, *>
    abstract val defaultCoroutine: CoroutineScope

    /** 直近に notifyMapCameraPosition で配ったカメラ。後から登録されたコントローラへの再送用。 */
    private var lastNotifiedCameraPosition: MapCameraPosition? = null
    abstract val mainCoroutine: CoroutineScope
    private val overlayControllers = CopyOnWriteArrayList<OverlayControllerInterface<*, *>>()

    /**
     * 同じ zIndex のマーカーを地図の向きに合わせて並べ直させる（画面で下ほど手前）。
     * 回転が止まってから、登録されたマーカーのコントローラ全部へ一度だけ配る。
     */
    private val markerDrawOrder by lazy {
        MarkerDrawOrderTracker(defaultCoroutine) { frame ->
            overlayControllers.forEach { (it as? MarkerDrawOrderReceiver)?.onDrawOrderFrameChanged(frame) }
        }
    }
    protected var cameraMoveStartCallback: OnCameraMoveHandler? = null
    protected var cameraMoveCallback: OnCameraMoveHandler? = null
    protected var cameraMoveEndCallback: OnCameraMoveHandler? = null
    protected var mapClickCallback: OnMapEventHandler? = null
    protected var mapLongClickCallback: OnMapEventHandler? = null

    protected var mapInitializedCallback: OnMapInitializedHandler? = null
    private var mapInitialized: Boolean = false
    private var mapInitializedCallbackDelivered: Boolean = false

    /**
     * ネイティブ SDK に直接のカメラ範囲制限 API を持たないプロバイダ（HERE/ArcGIS/TomTom）が
     * クランプ方式で使う制限設定。ネイティブ API を持つプロバイダ（Google/Mapbox/MapLibre）は
     * [setCameraRestriction] をオーバーライドして直接適用するため、この値は使わない。
     */
    private var cameraRestriction: CameraRestriction? = null

    override fun setCameraRestriction(restriction: CameraRestriction?) {
        cameraRestriction = restriction?.takeUnless { it.isEmpty }
    }

    protected fun hasCameraRestriction(): Boolean = cameraRestriction != null

    /**
     * カメラ位置が [setCameraRestriction] の制限に違反していれば補正後の位置を返す。違反が無ければ null。
     *
     * ズームは統一ズーム（Google 準拠）前提。範囲制限はネイティブの
     * `setLatLngBoundsForCameraTarget` 相当（カメラ中心を矩形内へクランプ）のセマンティクスに揃える。
     * クランプ方式のプロバイダはカメラ停止時にこれを呼び、返り値があれば [moveCamera] で再適用する。
     * ε を用いて微小な誤差では補正しないことで、再適用 → イベント → 再補正の無限ループを防ぐ。
     */
    protected fun cameraRestrictionCorrection(current: MapCameraPosition): MapCameraPosition? {
        val restriction = cameraRestriction ?: return null

        var lat = current.position.latitude
        var lng = current.position.longitude
        var zoom = current.zoom
        var changed = false

        restriction.minZoom?.let { min ->
            if (zoom < min - ZOOM_EPS) {
                zoom = min
                changed = true
            }
        }
        restriction.maxZoom?.let { max ->
            if (zoom > max + ZOOM_EPS) {
                zoom = max
                changed = true
            }
        }

        val bounds = restriction.bounds
        val sw = bounds?.southWest
        val ne = bounds?.northEast
        if (sw != null && ne != null) {
            val south = minOf(sw.latitude, ne.latitude)
            val north = maxOf(sw.latitude, ne.latitude)
            val west = minOf(sw.longitude, ne.longitude)
            val east = maxOf(sw.longitude, ne.longitude)
            val clampedLat = lat.coerceIn(south, north)
            val clampedLng = lng.coerceIn(west, east)
            if (abs(clampedLat - lat) > COORD_EPS) {
                lat = clampedLat
                changed = true
            }
            if (abs(clampedLng - lng) > COORD_EPS) {
                lng = clampedLng
                changed = true
            }
        }

        if (!changed) return null
        return current.copy(position = GeoPoint(lat, lng), zoom = zoom)
    }

    fun setCameraMoveStartListener(listener: OnCameraMoveHandler?) {
        this.cameraMoveStartCallback = listener
    }

    fun setCameraMoveListener(listener: OnCameraMoveHandler?) {
        this.cameraMoveCallback = listener
    }

    fun setCameraMoveEndListener(listener: OnCameraMoveHandler?) {
        this.cameraMoveEndCallback = listener
    }

    fun setMapClickListener(listener: OnMapEventHandler?) {
        this.mapClickCallback = listener
    }

    fun setMapLongClickListener(listener: OnMapEventHandler?) {
        this.mapLongClickCallback = listener
    }

    override fun registerOverlayController(controller: OverlayControllerInterface<*, *>) {
        if (overlayControllers.contains(controller)) return
        overlayControllers.add(controller)
        // 地図が回った後に登録されたら、今の向きで並べ直させる。
        val frame = markerDrawOrder.frame
        if (controller is MarkerDrawOrderReceiver && frame != MarkerDrawOrder.Frame.NorthUp) {
            defaultCoroutine.launch { controller.onDrawOrderFrameChanged(frame) }
        }
        // 登録が初期カメラ確定より後になることがある（RN の拡張レンダラや遅延マウントの
        // クラスタリングなど）。ユーザー操作までカメライベントを出さないプロバイダ
        // （HERE）では次のイベントが永遠に来ず、「登録したのに一度も計算されない」型の
        // 沈黙になるため、直近に通知したカメラをここで再送する。
        val camera = lastNotifiedCameraPosition ?: return
        if (controller is OnCameraChangeReceiverInterface) {
            defaultCoroutine.launch { controller.onCameraChanged(camera) }
        }
    }

    /**
     * 登録されている [StrategyMarkerController]（クラスタリングなどの Strategy で描くマーカー）を
     * すべて clear する。各プロバイダの `clearOverlays()` から呼ぶ。
     *
     * Strategy のコントローラはプロバイダが持つものではなく、拡張モジュール
     * （android-marker-clustering の MarkerRenderingGroup など）が
     * [registerOverlayController] で登録していくもの。プロバイダの `clearOverlays()` は
     * 自分のフィールドのコントローラしか知らないので、ここで登録簿から拾う。
     *
     * 他の種類（ヒートマップのようにカメラだけ購読するもの）は消さない。
     */
    protected suspend fun clearStrategyMarkerControllers() {
        overlayControllers.filterIsInstance<StrategyMarkerController<*>>().forEach { it.clear() }
    }

    // ── タップのカスケード ──────────────────────────────────────────────
    //
    // marker → circle → groundImage → polyline → polygon → map の一本道。
    // 8 プロバイダが同じ 40〜50 行を各自持っていたものの集約。順序と先勝ちの
    // 規則は [OverlayHitResolver] にある。

    /**
     * オーバーレイの探索順。既定は [OverlayHitResolver.CANONICAL_ORDER]。
     *
     * 種別を持たないプロバイダ（TomTom の円とグラウンドイメージはネイティブでは
     * どちらも Polygon）でも順序は同じでよい。判定はコアの Manager が行うので、
     * ネイティブの実装がどうであれ結果は他プロバイダと揃う。
     */
    protected open val overlayCascadeOrder: List<OverlayKind>
        get() = OverlayHitResolver.CANONICAL_ORDER

    /**
     * マーカーのヒットテストと配送。既定は「当たらない」。
     *
     * マーカーだけコアが既定を持たないのは、判定に画面投影が要り、プロバイダごとに
     * スレッドの制約（Google Maps / TomTom の `Projection` はメインスレッド専用）と
     * マーカーの実装方式（ネイティブマーカー / シンボルレイヤ / タイル）が違うため。
     *
     * 地理座標で引ける普通のプロバイダは
     * `markerEventControllers.dispatchGeoMarkerClick(position)` の 1 行で済む。
     * ネイティブのマーカークリックリスナーを使わざるを得ないプロバイダ
     * （Google Maps / TomTom）は既定のままにして、そちらで
     * `dispatchNativeMarkerClick` を使う。
     *
     * @return マーカーがタップを消費したら true。
     */
    protected open fun dispatchMarkerTap(position: GeoPointInterface): Boolean = false

    /**
     * オーバーレイ（マーカー以外）のタップを、正準順に 1 つだけ配送する。
     *
     * マーカーを含まないので、ネイティブのオーバーレイクリックリスナーから
     * 呼ぶこともできる（TomTom はネイティブのリスナーを**発火のきっかけ**としてのみ
     * 使い、どのエンティティかの判定はここへ委ねている）。
     *
     * @return 何かに当たって配送したら true。
     */
    fun dispatchOverlayTap(position: GeoPointInterface): Boolean {
        val hit = OverlayHitResolver.resolve(overlayControllers, position, overlayCascadeOrder) ?: return false
        hit.dispatch()
        return true
    }

    /**
     * タップの入口。marker → オーバーレイ → 地図クリックの順に 1 つだけ配送する。
     *
     * プロバイダは SDK のタップを地理座標に直してこれを呼ぶだけでよい。
     *
     * **必ずどれか 1 つだけ**が配送される。オーバーレイに当たったのに地図クリックも
     * 飛ぶ、という二重配送を防ぐのがこの関数の役目。
     *
     * @return 常に true（タップは必ずどこかで処理される）。SDK のリスナーが
     *   「消費したか」を要求する場合にそのまま返せる形にしてある。
     */
    fun dispatchTap(position: GeoPointInterface): Boolean {
        if (dispatchMarkerTap(position)) return true
        if (dispatchOverlayTap(position)) return true
        emitMapClick(GeoPoint.from(position))
        return true
    }

    /** 地図クリックをアプリへ通知する。 */
    fun emitMapClick(point: GeoPoint) {
        mapClickCallback?.invoke(point)
        for (observer in mapClickObservers) observer(point)
    }

    private val mapClickObservers = CopyOnWriteArraySet<OnMapEventHandler>()

    /**
     * 地図のクリック（どのオーバーレイも取らなかったもの）を、アプリのリスナーの後に
     * [observer] にも知らせる。アプリの `onMapClick` は 1 本しか持てないので、地図の
     * クリックを読む拡張（VectorTileLayer の onClick など）はこちらを使う。
     * クリックを横取りはしない。
     *
     * js-sdk-core / ios-sdk の `BaseMapViewController.addMapClickObserver` と同じ。
     *
     * @return 聞くのをやめる関数。
     */
    override fun addMapClickObserver(observer: OnMapEventHandler): () -> Unit {
        mapClickObservers.add(observer)
        return { mapClickObservers.remove(observer) }
    }

    /** 地図の長押しをアプリへ通知する。 */
    fun emitMapLongClick(point: GeoPoint) {
        mapLongClickCallback?.invoke(point)
    }

    // ── Capable ファサードの既定実装 ────────────────────────────────────
    //
    // 各プロバイダの *ViewController が `compositionXxx` / `updateXxx` / `hasXxx` を
    // 「登録済みコントローラへ 1 行転送するだけ」で 8 プロバイダ x 約 100 行あった。
    // 登録済みの [OverlayControllerInterface] から型で解決して既定実装にする。
    //
    // 描画前に追加処理が要るプロバイダ（MapLibre / Mapbox の polygon は
    // z レイヤの再構築が要る）は override して super を呼ぶ。

    /**
     * この種別の**主**コントローラ（最初に登録されたもの）。
     *
     * `compositionXxx` / `updateXxx` はここへ流す。クラスタリングは同じ Marker 種別で
     * 追加のコントローラを登録するが、composition の受け口は最初の 1 つでよい
     * （追加分はクラスタリング側が自分で駆動する）。
     */
    @Suppress("UNCHECKED_CAST")
    protected fun <StateType : Any> primaryOverlayController(
        kind: OverlayKind,
    ): OverlayControllerInterface<StateType, *>? =
        overlayControllers
            .filterIsInstance<SlottedOverlayController<*, *>>()
            .firstOrNull { it.kind == kind } as? OverlayControllerInterface<StateType, *>

    /** この種別に登録されたすべてのコントローラ。`hasXxx` は「どれかが持っていれば true」。 */
    protected fun overlayControllersOf(kind: OverlayKind): List<OverlayControllerInterface<*, *>> =
        overlayControllers
            .filterIsInstance<SlottedOverlayController<*, *>>()
            .filter { it.kind == kind }

    /** The tilers of this map's circle controllers, for [com.mapconductor.core.circle.CircleOverlay]'s per-map options. */
    internal fun circleTilers(): List<CircleTiler> =
        overlayControllersOf(OverlayKind.Circle).mapNotNull { (it as? CircleController<*>)?.tiler }

    /** The tilers of this map's polygon controllers. */
    internal fun polygonTilers(): List<PolygonTiler> =
        overlayControllersOf(OverlayKind.Polygon).mapNotNull { (it as? PolygonController<*>)?.tiler }

    /** The tilers of this map's polyline controllers, for [com.mapconductor.core.polyline.PolylineOverlay]'s per-map options. */
    internal fun polylineTilers(): List<PolylineTiler> =
        overlayControllersOf(OverlayKind.Polyline).mapNotNull { (it as? PolylineController<*>)?.tiler }

    /**
     * [kind] のいずれかのコントローラがこの id を持っているか。`hasXxx` の既定実装。
     *
     * 一覧を作らずに直接なめる。composition のたびに全オーバーレイについて呼ばれる
     * （`onAdded` の判定）ので、1 回ごとに 2 本のリストを作ると 10 万件で数百 ms になる。
     */
    protected fun hasOverlay(
        kind: OverlayKind,
        id: String,
    ): Boolean = overlayControllers.any { it is SlottedOverlayController<*, *> && it.kind == kind && it.has(id) }

    // Marker
    override suspend fun compositionMarkers(data: List<MarkerState>) {
        primaryOverlayController<MarkerState>(OverlayKind.Marker)?.add(data)
    }

    override suspend fun updateMarker(state: MarkerState) {
        primaryOverlayController<MarkerState>(OverlayKind.Marker)?.update(state)
    }

    override fun hasMarker(state: MarkerState): Boolean = hasOverlay(OverlayKind.Marker, state.id)

    // マーカーのリスナーとアニメーション層はプロバイダごとに配線先が違う
    // （markerEventControllers、レンダラのドラッグ層）ので既定は何もしない。
    @Deprecated("Use MarkerState.onDragStart instead.")
    override fun setOnMarkerDragStart(listener: OnMarkerEventHandler?) = Unit

    @Deprecated("Use MarkerState.onDrag instead.")
    override fun setOnMarkerDrag(listener: OnMarkerEventHandler?) = Unit

    @Deprecated("Use MarkerState.onDragEnd instead.")
    override fun setOnMarkerDragEnd(listener: OnMarkerEventHandler?) = Unit

    @Deprecated("Use MarkerState.onAnimateStart instead.")
    override fun setOnMarkerAnimateStart(listener: OnMarkerEventHandler?) = Unit

    @Deprecated("Use MarkerState.onAnimateEnd instead.")
    override fun setOnMarkerAnimateEnd(listener: OnMarkerEventHandler?) = Unit

    @Deprecated("Use MarkerState.onClick instead.")
    override fun setOnMarkerClickListener(listener: OnMarkerEventHandler?) = Unit

    override fun setMarkerAnimationOverlayHost(host: MarkerAnimationOverlayHost?) = Unit

    // Polyline
    override suspend fun compositionPolylines(data: List<PolylineState>) {
        primaryOverlayController<PolylineState>(OverlayKind.Polyline)?.add(data)
    }

    override suspend fun updatePolyline(state: PolylineState) {
        primaryOverlayController<PolylineState>(OverlayKind.Polyline)?.update(state)
    }

    override fun hasPolyline(state: PolylineState): Boolean = hasOverlay(OverlayKind.Polyline, state.id)

    @Deprecated("Use PolylineState.onClick instead.")
    override fun setOnPolylineClickListener(listener: OnPolylineEventHandler?) {
        overlayControllersOf(OverlayKind.Polyline).forEach { it.setClickListenerAny(listener) }
    }

    // Polygon
    override suspend fun compositionPolygons(data: List<PolygonState>) {
        primaryOverlayController<PolygonState>(OverlayKind.Polygon)?.add(data)
    }

    override suspend fun updatePolygon(state: PolygonState) {
        primaryOverlayController<PolygonState>(OverlayKind.Polygon)?.update(state)
    }

    override fun hasPolygon(state: PolygonState): Boolean = hasOverlay(OverlayKind.Polygon, state.id)

    @Deprecated("Use PolygonState.onClick instead.")
    override fun setOnPolygonClickListener(listener: OnPolygonEventHandler?) {
        overlayControllersOf(OverlayKind.Polygon).forEach { it.setClickListenerAny(listener) }
    }

    // Circle
    override suspend fun compositionCircles(data: List<CircleState>) {
        primaryOverlayController<CircleState>(OverlayKind.Circle)?.add(data)
    }

    override suspend fun updateCircle(state: CircleState) {
        primaryOverlayController<CircleState>(OverlayKind.Circle)?.update(state)
    }

    override fun hasCircle(state: CircleState): Boolean = hasOverlay(OverlayKind.Circle, state.id)

    @Deprecated("Use CircleState.onClick instead.")
    override fun setOnCircleClickListener(listener: OnCircleEventHandler?) {
        overlayControllersOf(OverlayKind.Circle).forEach { it.setClickListenerAny(listener) }
    }

    // GroundImage
    override suspend fun compositionGroundImages(data: List<GroundImageState>) {
        primaryOverlayController<GroundImageState>(OverlayKind.GroundImage)?.add(data)
    }

    override suspend fun updateGroundImage(state: GroundImageState) {
        primaryOverlayController<GroundImageState>(OverlayKind.GroundImage)?.update(state)
    }

    override fun hasGroundImage(state: GroundImageState): Boolean = hasOverlay(OverlayKind.GroundImage, state.id)

    @Deprecated("Use GroundImageState.onClick instead.")
    override fun setOnGroundImageClickListener(listener: OnGroundImageEventHandler?) {
        overlayControllersOf(OverlayKind.GroundImage).forEach { it.setClickListenerAny(listener) }
    }

    // RasterLayer
    override suspend fun compositionRasterLayers(data: List<RasterLayerState>) {
        primaryOverlayController<RasterLayerState>(OverlayKind.RasterLayer)?.add(data)
    }

    override suspend fun updateRasterLayer(state: RasterLayerState) {
        primaryOverlayController<RasterLayerState>(OverlayKind.RasterLayer)?.update(state)
    }

    override fun hasRasterLayer(state: RasterLayerState): Boolean = hasOverlay(OverlayKind.RasterLayer, state.id)

    /**
     * Adds or replaces a raster layer that is **not** part of the content
     * block.
     *
     * `compositionRasterLayers` replaces the whole set with what the
     * composition declared, so anything mounted from outside it would be
     * swept away on the next recomposition. [RasterLayerController.upsert]
     * keeps its ids out of that sweep, and this is how the two callers that
     * need it get there: marker tiling, and a [MapViewStyle] on a backend
     * that cannot draw a vector style and has to be handed tiles rendered
     * from one.
     *
     * Provider-agnostic on purpose. The raster controller is already
     * registered as an overlay controller by every provider, so this needs
     * nothing per provider -- which is the difference between a seam that
     * works on eleven backends and one that is wired on three.
     */
    open fun mountRasterLayer(state: RasterLayerState) {
        val controllers = rasterLayerControllers()
        if (controllers.isEmpty()) {
            noRasterMount(state.id)
            return
        }
        mainCoroutine.launch { controllers.forEach { it.upsert(state) } }
    }

    /** Takes off what [mountRasterLayer] put on. A layer that is not there is not an error. */
    open fun unmountRasterLayer(id: String) {
        val controllers = rasterLayerControllers()
        if (controllers.isEmpty()) return
        mainCoroutine.launch { controllers.forEach { it.removeById(id) } }
    }

    /**
     * Says so when a provider has nowhere to mount one.
     *
     * Most providers reach their tiles through a [RasterLayerController]
     * registered as an overlay controller, and get [mountRasterLayer] for
     * free. TomTom and Longdo compose rasters into their own style instead
     * and have no such controller, so they override the pair. A provider
     * that does neither would otherwise show an empty map and say nothing,
     * which is the failure this whole design is built against.
     */
    private fun noRasterMount(id: String) {
        MapDiagnostics.sink.log(
            "raster layer $id was not mounted: this provider registers no RasterLayerController " +
                "and does not override mountRasterLayer",
        )
    }

    private fun rasterLayerControllers(): List<RasterLayerController<*>> =
        overlayControllersOf(OverlayKind.RasterLayer).filterIsInstance<RasterLayerController<*>>()

    private val styleLoadedListeners = CopyOnWriteArrayList<() -> Unit>()

    /**
     * Runs [block] every time this map finishes loading a style document,
     * and once now if it already has one.
     *
     * Everything a [MapViewStyle] put on a live renderer -- paint
     * properties, a layer it added -- is gone when that renderer loads a
     * document again, for any reason: the app switching basemap, a design
     * change, the provider rebuilding its view. This is how it goes back on,
     * and it is a registry rather than one listener because both the
     * mutation store and the style installation need to hear it.
     *
     * A provider that has no such thing (Google Maps, MapKit, HERE...) never
     * calls [notifyStyleLoaded], and a style installed on it is one that was
     * rasterised into tiles -- which survives a basemap change by itself.
     *
     * @return the ticket to stop listening.
     */
    fun addStyleLoadedListener(block: () -> Unit): () -> Unit {
        styleLoadedListeners.add(block)
        if (styleLoaded) block()
        return { styleLoadedListeners.remove(block) }
    }

    /**
     * Called by the provider once the map has a style up **and** the
     * overlays are back on it.
     *
     * Not when the load starts, and not before the provider has put its own
     * layers back: a listener that patches a style mid-rebuild patches
     * something that is about to be replaced.
     */
    protected fun notifyStyleLoaded() {
        styleLoaded = true
        styleLoadedListeners.forEach { it() }
    }

    /**
     * Whether a style document is up now.
     *
     * Sticky, like [mapInitialized] and for the same reason: a provider can
     * finish loading before anything has asked to be told about it.
     */
    private var styleLoaded = false

    fun setMapInitializedListener(listener: OnMapInitializedHandler?) {
        this.mapInitializedCallback = listener
        deliverMapInitializedCallbackIfReady()
    }

    /**
     * Records map initialization and delivers it once the listener is available.
     *
     * Some SDK controllers finish initialization while their Compose host is still
     * installing callbacks. Keeping this notification sticky prevents a completed
     * initialization from being lost in that window.
     */
    protected fun notifyMapInitialized() {
        mapInitialized = true
        deliverMapInitializedCallbackIfReady()
    }

    private fun deliverMapInitializedCallbackIfReady() {
        if (!mapInitialized || mapInitializedCallbackDelivered) return
        val callback = mapInitializedCallback ?: return
        mapInitializedCallbackDelivered = true
        callback.invoke()
    }

    protected suspend fun notifyMapCameraPosition(mapCameraPosition: MapCameraPosition) {
        lastNotifiedCameraPosition = mapCameraPosition
        markerDrawOrder.onCameraChanged(mapCameraPosition)
        overlayControllers.forEach {
            if (it is OnCameraChangeReceiverInterface) {
                it.onCameraChanged(mapCameraPosition)
            }
        }
        cameraMoveCallback?.let { callBack ->
            callBack(mapCameraPosition)
        }
    }

    override fun destroy() {
        overlayControllers.forEach { it.destroy() }
        overlayControllers.clear()
        // Stop camera/click listener jobs still running on this controller's
        // scope; without this the scope (and everything its jobs capture)
        // outlives the map.
        defaultCoroutine.cancel()
    }

    private companion object {
        // 統一ズーム（Google 準拠）での許容誤差。これ未満の差では補正しない。
        const val ZOOM_EPS = 1e-3

        // 緯度経度（度）での許容誤差。
        const val COORD_EPS = 1e-7
    }
}
