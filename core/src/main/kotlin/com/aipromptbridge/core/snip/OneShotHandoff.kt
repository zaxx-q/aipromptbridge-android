package com.aipromptbridge.core.snip

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A one-slot mailbox for a HEAVY object that must not outlive the flow it was made for (the full-screen frame of a Snip).
 *
 * Why not a StateFlow of the object itself: a StateFlow keeps its latest value for as long as it lives, and this one lives
 * in a process-wide `object`, so a full-screen bitmap would stay reachable (about 10 MB, forever) after the flow ended.
 * Here the object sits in the slot only between [offer] and [take]; after that, nothing in this class refers to it.
 *
 * Protocol:
 *  - the consumer calls [open] when its flow starts and [close] when the flow ends for good;
 *  - the producer calls [offer]; while the mailbox is closed nobody is waiting, so the item is [dispose]d at once;
 *  - the consumer watches [arrivals] and calls [take] (exactly one caller gets the item; a recreated consumer that
 *    starts watching later still finds it, because the slot, not a collector, holds it);
 *  - anything still in the slot when it is replaced, [open]ed over, or [close]d is passed to [dispose] (e.g. recycled).
 */
class OneShotHandoff<T : Any>(private val dispose: (T) -> Unit = {}) {
    private val counter = MutableStateFlow(0L)

    /** Changes whenever a new item is offered. A watcher reacts by calling [take]. Carries no data, so it retains nothing. */
    val arrivals: StateFlow<Long> = counter.asStateFlow()

    private var slot: T? = null
    private var open = false

    /** Starts a flow. Drops (and disposes) whatever a previous flow left behind. */
    @Synchronized
    fun open() {
        clearSlot()
        open = true
    }

    /** Ends the flow: nothing is waiting any more, so a pending item is disposed and later offers are refused. */
    @Synchronized
    fun close() {
        open = false
        clearSlot()
    }

    /** Returns false (after disposing [item]) when the mailbox is closed. A newer item replaces an older untaken one. */
    @Synchronized
    fun offer(item: T): Boolean {
        if (!open) {
            dispose(item)
            return false
        }
        clearSlot()
        slot = item
        counter.value = counter.value + 1
        return true
    }

    /** Hands the item over and forgets it. Returns null when there is nothing (or it was already taken). */
    @Synchronized
    fun take(): T? {
        val item = slot
        slot = null
        return item
    }

    private fun clearSlot() {
        slot?.let(dispose)
        slot = null
    }
}
