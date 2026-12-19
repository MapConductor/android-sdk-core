package com.mapconductor.core

/**
 * The overlays one bulk overlay (`Markers(states)`, `Circles(states)`, ...)
 * has put on a map, kept in step with the list it is given.
 *
 * An id keeps the state object that first brought it. A later list may carry
 * a new object with that id; its values are copied into the first one
 * ([sync]) and the first one stays on the map. So the map keeps drawing the
 * object it was given, and what the app later changes on the newer object
 * does not reach the map — its values do, at the next list. js-sdk-core,
 * ios-sdk-core and flatter-sdk-core behave the same; the shared cases are
 * MapConductor/parity `vectors/owned-overlays.json`.
 *
 * The copy is not reported to the collector state by state: the caller hands
 * the resulting list over in one go, and the renderer compares each state
 * with what it drew. A copy of hundreds of thousands of states would
 * otherwise queue as many single updates.
 *
 * Only the ids this set added are its own: several bulk overlays and single
 * overlays can share one collector.
 */
@InternalMapConductorApi
class OwnedOverlays<S : ComponentState>(
    private val sync: (target: S, source: S) -> Unit,
) {
    /** What [set] did. */
    @InternalMapConductorApi
    class Change<S>(
        /** The list as it goes to the map: each state replaced by the object that owns its id. */
        val states: List<S>,
        /** The states whose id was not owned before, in list order. */
        val added: List<S>,
        /** The owned ids the list no longer has. */
        val removedIds: List<String>,
        /** Every id owned now. */
        val ids: Set<String>,
    )

    private var owned: Map<String, S> = emptyMap()

    /** Every id owned now. */
    val ids: Set<String> @Synchronized get() = owned.keys

    val size: Int @Synchronized get() = owned.size

    /** Makes the owned set [states]. Walks the whole list; call it off the main thread for a long one. */
    @Synchronized
    fun set(states: List<S>): Change<S> {
        val previous = owned
        // Room for every id without a resize at the 0.75 load factor.
        val next = HashMap<String, S>((states.size / 0.75f).toInt() + 1)
        val added = ArrayList<S>()
        var out: MutableList<S>? = null
        states.forEachIndexed { index, state ->
            val stable = next[state.id] ?: previous[state.id]
            if (stable == null) {
                next[state.id] = state
                added += state
            } else {
                next[state.id] = stable
                if (stable !== state) {
                    stable.mutations.silently { sync(stable, state) }
                    // Copied only from the first object that differs.
                    val list = out ?: states.subList(0, index).toMutableList().also { out = it }
                    list += stable
                    return@forEachIndexed
                }
            }
            out?.add(next.getValue(state.id))
        }
        val removedIds = previous.keys.filter { it !in next }
        owned = next
        return Change(out ?: states, added, removedIds, next.keys)
    }

    /** Lets go of every id; returns them, for the caller to take off the map. Nothing else is touched. */
    @Synchronized
    fun clear(): Set<String> {
        val ids = owned.keys
        owned = emptyMap()
        return ids
    }
}
