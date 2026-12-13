package com.mapconductor.core.raster

import com.mapconductor.core.controller.OnCameraChangeReceiverInterface
import com.mapconductor.core.controller.OverlayHit
import com.mapconductor.core.controller.OverlayKind
import com.mapconductor.core.controller.SlottedOverlayController
import com.mapconductor.core.features.GeoPointInterface
import com.mapconductor.core.map.MapCameraPosition
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

abstract class RasterLayerController<ActualLayer : Any>(
    val rasterLayerManager: RasterLayerManagerInterface<ActualLayer>,
    open val renderer: RasterLayerOverlayRendererInterface<ActualLayer>,
) : SlottedOverlayController<
        RasterLayerState,
        RasterLayerEntityInterface<ActualLayer>,
    >,
    OnCameraChangeReceiverInterface {
    override val zIndex: Int = 0
    val semaphore = Semaphore(1)
    var clickListener: OnRasterLayerEventHandler? = null

    // IDs managed via upsert/removeById — excluded from add()'s removal sweep
    private val upsertedIds = mutableSetOf<String>()

    /**
     * RasterLayerState is mutable so Compose callers can update a layer in
     * place. The manager must retain a snapshot; otherwise a source update
     * also changes the previous state and renderers cannot replace a source.
     */
    private fun stateSnapshot(state: RasterLayerState): RasterLayerState = state.copy()

    override suspend fun add(data: List<RasterLayerState>) {
        withContext(renderer.coroutine.coroutineContext) {
            semaphore.withPermit {
                // Only consider externally-managed layers for removal; upserted layers are independent
                val previous =
                    rasterLayerManager
                        .allEntities()
                        .map { it.state.id }
                        .filter { it !in upsertedIds }
                        .toMutableSet()
                val added = mutableListOf<RasterLayerOverlayRendererInterface.AddParamsInterface>()
                val updated = mutableListOf<RasterLayerOverlayRendererInterface.ChangeParamsInterface<ActualLayer>>()
                val removed = mutableListOf<RasterLayerEntityInterface<ActualLayer>>()

                data.forEach { state ->
                    if (previous.contains(state.id)) {
                        val prevEntity = rasterLayerManager.getEntity(state.id) ?: return@forEach
                        if (state.fingerPrint() == prevEntity.fingerPrint) {
                            // 描画結果が不変なら renderer を呼ばず最新の state だけ採用する（react-sdk と同じ）。
                            rasterLayerManager.registerEntity(
                                RasterLayerEntity(layer = prevEntity.layer, state = stateSnapshot(state)),
                            )
                            previous.remove(state.id)
                            return@forEach
                        }
                        updated.add(
                            object : RasterLayerOverlayRendererInterface.ChangeParamsInterface<ActualLayer> {
                                override val current: RasterLayerEntityInterface<ActualLayer> =
                                    RasterLayerEntity(
                                        layer = prevEntity.layer,
                                        state = state,
                                    )
                                override val prev: RasterLayerEntityInterface<ActualLayer> = prevEntity
                            },
                        )
                        previous.remove(state.id)
                    } else {
                        added.add(
                            object : RasterLayerOverlayRendererInterface.AddParamsInterface {
                                override val state: RasterLayerState = state
                            },
                        )
                        previous.remove(state.id)
                    }
                }

                previous.forEach { remainId ->
                    rasterLayerManager.removeEntity(remainId)?.let { removedEntity ->
                        removed.add(removedEntity)
                    }
                }

                if (removed.isNotEmpty()) {
                    renderer.onRemove(removed)
                }

                if (added.isNotEmpty()) {
                    val actualLayers = renderer.onAdd(added)
                    actualLayers.forEachIndexed { index, actualLayer ->
                        actualLayer?.let {
                            val entity =
                                RasterLayerEntity(
                                    layer = it,
                                    state = stateSnapshot(added[index].state),
                                )
                            rasterLayerManager.registerEntity(entity)
                        }
                    }
                }

                if (updated.isNotEmpty()) {
                    val actualLayers = renderer.onChange(updated)
                    actualLayers.forEachIndexed { index, actualLayer ->
                        actualLayer?.let {
                            val state = updated[index].current.state
                            val entity =
                                RasterLayerEntity(
                                    layer = it,
                                    state = stateSnapshot(state),
                                )
                            rasterLayerManager.registerEntity(entity)
                        }
                    }
                }

                renderer.onPostProcess()
            }
        }
    }

    override suspend fun update(state: RasterLayerState) {
        withContext(renderer.coroutine.coroutineContext) {
            semaphore.withPermit {
                val prevEntity = rasterLayerManager.getEntity(state.id) ?: return@withPermit
                val currentFinger = state.fingerPrint()
                val prevFinger = prevEntity.fingerPrint
                if (currentFinger == prevFinger) {
                    return@withPermit
                }

                val entity =
                    RasterLayerEntity(
                        layer = prevEntity.layer,
                        state = state,
                    )
                val params =
                    object : RasterLayerOverlayRendererInterface.ChangeParamsInterface<ActualLayer> {
                        override val current: RasterLayerEntityInterface<ActualLayer> = entity
                        override val prev: RasterLayerEntityInterface<ActualLayer> = prevEntity
                    }
                val layers = renderer.onChange(listOf(params))
                layers[0]?.let {
                    val updatedEntity =
                        RasterLayerEntity(
                            layer = it,
                            state = stateSnapshot(state),
                        )
                    rasterLayerManager.registerEntity(updatedEntity)
                }
                renderer.onPostProcess()
            }
        }
    }

    /**
     * Adds or updates a single layer without removing other existing layers.
     *
     * This is useful for internal layers (e.g. marker tiling) that want to manage a raster layer
     * independently from the app's RasterLayers composition.
     *
     * Open so a provider can register what the layer needs before it goes on
     * the map (request headers on MapLibre / Mappls), as it does in [add].
     */
    open suspend fun upsert(state: RasterLayerState) {
        withContext(renderer.coroutine.coroutineContext) {
            semaphore.withPermit {
                upsertedIds.add(state.id)
                val prevEntity = rasterLayerManager.getEntity(state.id)
                if (prevEntity == null) {
                    val params =
                        object : RasterLayerOverlayRendererInterface.AddParamsInterface {
                            override val state: RasterLayerState = state
                        }
                    val layers = renderer.onAdd(listOf(params))
                    val layer = layers.firstOrNull()
                    layer?.let { l ->
                        val entity =
                            RasterLayerEntity(
                                layer = l,
                                state = stateSnapshot(state),
                            )
                        rasterLayerManager.registerEntity(entity)
                    }
                    renderer.onPostProcess()
                    return@withPermit
                }

                val currentFinger = state.fingerPrint()
                val prevFinger = prevEntity.fingerPrint
                if (currentFinger == prevFinger) {
                    return@withPermit
                }

                val nextEntity =
                    RasterLayerEntity(
                        layer = prevEntity.layer,
                        state = state,
                    )
                val changeParams =
                    object : RasterLayerOverlayRendererInterface.ChangeParamsInterface<ActualLayer> {
                        override val current: RasterLayerEntityInterface<ActualLayer> = nextEntity
                        override val prev: RasterLayerEntityInterface<ActualLayer> = prevEntity
                    }
                val layers = renderer.onChange(listOf(changeParams))
                layers.firstOrNull()?.let { layer ->
                    val entity =
                        RasterLayerEntity(
                            layer = layer,
                            state = stateSnapshot(state),
                        )
                    rasterLayerManager.registerEntity(entity)
                }
                renderer.onPostProcess()
            }
        }
    }

    /**
     * Removes a single layer by id without clearing other layers.
     */
    open suspend fun removeById(id: String) {
        withContext(renderer.coroutine.coroutineContext) {
            semaphore.withPermit {
                upsertedIds.remove(id)
                val entity = rasterLayerManager.removeEntity(id) ?: return@withPermit
                renderer.onRemove(listOf(entity))
                renderer.onPostProcess()
            }
        }
    }

    override suspend fun clear() {
        withContext(renderer.coroutine.coroutineContext) {
            semaphore.withPermit {
                upsertedIds.clear()
                val entities: List<RasterLayerEntityInterface<ActualLayer>> = rasterLayerManager.allEntities()
                renderer.onRemove(entities)
                // manager を空にしてから onPostProcess を呼ぶ。GL 系の描画担当は remove では何もせず、
                // onPostProcess で manager の全部を描き直すので、逆の順だと clear() 後も地図に残る。
                rasterLayerManager.clear()
                renderer.onPostProcess()
            }
        }
    }

    /**
     * Re-adds every registered layer after the style was replaced, which drops
     * the sources and layers the SDK added.
     *
     * It runs under the same lock as add/update/upsert/clear, so it reads the
     * manager only after any change in progress has registered its entity. Read
     * outside the lock, a change between renderer.onChange() and registerEntity()
     * would be re-applied with its old source or opacity (react-sdk hit this:
     * MapConductor/js-sdk-core#15).
     *
     * Entities are not registered again: the providers that call this build
     * their handles from the layer id, so the registered ones stay valid on the
     * new style.
     */
    open suspend fun reapplyStyle() {
        withContext(renderer.coroutine.coroutineContext) {
            semaphore.withPermit {
                val states = rasterLayerManager.allEntities().map { it.state }
                if (states.isEmpty()) return@withPermit
                renderer.onAdd(
                    states.map { state ->
                        object : RasterLayerOverlayRendererInterface.AddParamsInterface {
                            override val state: RasterLayerState = state
                        }
                    },
                )
                renderer.onPostProcess()
            }
        }
    }

    override fun find(position: GeoPointInterface): RasterLayerEntityInterface<ActualLayer>? = null

    override suspend fun onCameraChanged(mapCameraPosition: MapCameraPosition) {
        withContext(renderer.coroutine.coroutineContext) {
            renderer.onCameraChanged(mapCameraPosition)
        }
    }

    override fun destroy() {
        // A destroyed controller can still be referenced (by its map controller,
        // or a state that has not let go yet); without this it keeps every entity.
        rasterLayerManager.clear()
    }

    override fun has(id: String): Boolean = rasterLayerManager.hasEntity(id)

    override val kind: OverlayKind = OverlayKind.RasterLayer

    /** ラスターレイヤはクリックを持たない。タップは次の層へ素通しする。 */
    override fun resolveTap(position: GeoPointInterface): OverlayHit? = null
}
