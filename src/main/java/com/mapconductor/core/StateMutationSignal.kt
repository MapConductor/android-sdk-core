package com.mapconductor.core

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf

/**
 * Where a [ComponentState] reports that one of its own fields was written.
 *
 * The collector used to find these writes by reading every state's fingerprint
 * inside one `snapshotFlow`. That reads a state object per field per state, and
 * Compose asks a `snapshotFlow`'s apply observer, on **every** snapshot commit
 * anywhere in the app, whether any of the objects it read is among the changed
 * ones — a `contains` per object read. With Tokyo's 144,183 street trees that
 * is about 1.7 million probes, and a drag commits a snapshot every frame: 270
 * to 380 ms of the main thread per frame on a Pixel 5a, measured, against 20 ms
 * with the watcher switched off.
 *
 * The loop runs the wrong way round. Asking "of everything I read, did any of
 * it change?" costs the size of the collection; being told "this one changed"
 * costs one call per actual change, and during a drag markers do not change at
 * all. So the states push instead.
 */
@InternalMapConductorApi
class StateMutationSignal {
    /** A `() -> Unit`, or a [StateMutationListener] that is handed [source]. */
    @Volatile
    private var listener: Any? = null

    @Volatile
    private var source: ComponentState? = null

    /**
     * Sets who hears about writes, or clears it with null.
     *
     * A state belongs to at most one collector, so there is one listener rather
     * than a list.
     */
    internal fun listen(listener: (() -> Unit)?) {
        source = null
        this.listener = listener
    }

    /**
     * Sets [listener] to hear about writes as `listener.onMutated(state)`.
     *
     * One listener object serves every state of a collector, instead of a
     * closure per state: with 720k circles the closures alone were 17 MB.
     */
    internal fun listen(
        listener: StateMutationListener,
        state: ComponentState,
    ) {
        source = state
        this.listener = listener
    }

    /** Who writes are reported to now: a `() -> Unit`, a [StateMutationListener], or null. */
    internal val currentListener: Any? get() = listener

    /** Stops reporting, but only if [listener] is the one reported to. */
    internal fun stopListening(listener: StateMutationListener) {
        if (this.listener === listener) {
            this.listener = null
            source = null
        }
    }

    /** Writes made inside [silently] are not reported. */
    @Volatile
    private var muted = false

    /**
     * Runs [block] without reporting its writes. For a caller that hands the
     * written states over itself right after (`OwnedOverlays`, copying a
     * list's values into the objects already on the map): the renderer then
     * compares each state with what it drew, instead of hearing each write.
     */
    internal fun <R> silently(block: () -> R): R {
        muted = true
        try {
            return block()
        } finally {
            muted = false
        }
    }

    /** Reports a write. Called from whatever thread performed it. */
    fun notifyMutated() {
        if (muted) return
        when (val current = listener) {
            null -> Unit
            is StateMutationListener -> source?.let(current::onMutated)
            else ->
                @Suppress("UNCHECKED_CAST")
                (current as () -> Unit)()
        }
    }

    /**
     * A [MutableState] holding [initial] that reports its writes to this signal.
     *
     * Use in place of `mutableStateOf` for every field of a [ComponentState]
     * that callers may change after the state is collected:
     *
     * ```
     * override val mutations = StateMutationSignal()
     * var icon: MarkerIconInterface? by mutations.notifying(icon)
     * ```
     *
     * Declare `mutations` above the fields that use it: property initialisers
     * run in declaration order, and the other way round it is still null here.
     *
     * The field reports assignments to itself and nothing else: an in-place
     * change to the object it holds (a `MutableList`, a `mutableStateListOf`)
     * is not seen, and an assignment equal to the current value is dropped.
     * Callers change such a field by assigning a new value.
     */
    fun <T> notifying(initial: T): MutableState<T> = NotifyingState(mutableStateOf(initial), this)
}

/** Hears about writes to the states it was given with [StateMutationSignal.listen]. */
@InternalMapConductorApi
internal fun interface StateMutationListener {
    fun onMutated(state: ComponentState)
}

/**
 * Writes through to [inner] and reports the write, so the field stays readable
 * from a composition exactly as a plain `mutableStateOf` field would be.
 *
 * Only a real change is reported. `mutableStateOf` already compares with
 * structural equality before waking its own readers, so nothing new is spent
 * here, and the collector's old fingerprint diff ignored equal values too.
 */
@InternalMapConductorApi
private class NotifyingState<T>(
    private val inner: MutableState<T>,
    private val signal: StateMutationSignal,
) : MutableState<T> {
    override var value: T
        get() = inner.value
        set(value) {
            if (inner.value == value) return
            inner.value = value
            signal.notifyMutated()
        }

    override fun component1(): T = value

    override fun component2(): (T) -> Unit = { value = it }
}
