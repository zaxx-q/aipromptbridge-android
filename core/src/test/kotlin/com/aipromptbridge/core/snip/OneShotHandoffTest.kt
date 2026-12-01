package com.aipromptbridge.core.snip

import java.lang.ref.WeakReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class OneShotHandoffTest {
    private class Frame(val id: Int) // stands in for the full-screen bitmap

    private val disposed = mutableListOf<Frame>()
    private val handoff = OneShotHandoff<Frame> { disposed += it }

    @Test
    fun anItemOfferedBeforeAnyFlowIsOpenIsDisposedImmediatelyAndNeverKept() {
        val frame = Frame(1)

        assertFalse(handoff.offer(frame))

        assertEquals(listOf(frame), disposed)
        assertNull(handoff.take())
    }

    @Test
    fun theConsumerTakesTheItemExactlyOnce() {
        handoff.open()
        val frame = Frame(1)
        assertTrue(handoff.offer(frame))

        assertSame(frame, handoff.take())
        assertNull(handoff.take())
        assertTrue(disposed.isEmpty(), "a taken item now belongs to the consumer and must not be disposed here")
    }

    @Test
    fun aConsumerThatStartsWatchingLaterStillFindsThePendingItem() {
        handoff.open()
        val frame = Frame(1)
        handoff.offer(frame) // arrives while the activity is being recreated: nobody is collecting right now

        assertEquals(1L, handoff.arrivals.value)
        assertSame(frame, handoff.take())
    }

    @Test
    fun aNewerUntakenItemReplacesAndDisposesTheOlderOne() {
        handoff.open()
        val old = Frame(1)
        val newer = Frame(2)
        handoff.offer(old)
        handoff.offer(newer)

        assertEquals(listOf(old), disposed)
        assertSame(newer, handoff.take())
        assertEquals(2L, handoff.arrivals.value)
    }

    @Test
    fun closingDisposesWhatIsStillPendingAndRefusesLaterOffers() {
        handoff.open()
        val pending = Frame(1)
        handoff.offer(pending)

        handoff.close()
        assertEquals(listOf(pending), disposed)
        assertNull(handoff.take())

        val late = Frame(2)
        assertFalse(handoff.offer(late))
        assertEquals(listOf(pending, late), disposed)
    }

    @Test
    fun openingANewFlowDropsAStaleItemFromThePreviousOne() {
        handoff.open()
        val stale = Frame(1)
        handoff.offer(stale)

        handoff.open()

        assertEquals(listOf(stale), disposed)
        assertNull(handoff.take())
    }

    @Test
    fun noReferenceRemainsAfterTheItemWasTaken() {
        var frame: ByteArray? = ByteArray(2_000_000) // a big frame
        val watcher = WeakReference(frame)
        val plain = OneShotHandoff<ByteArray>()
        plain.open()
        plain.offer(frame!!)
        frame = null

        plain.take() // the consumer takes it and immediately lets go
        assertCollected(watcher, "the mailbox still referred to a taken item")
    }

    @Test
    fun noReferenceRemainsAfterTheFlowWasClosedWithoutTakingTheItem() {
        var frame: ByteArray? = ByteArray(2_000_000)
        val watcher = WeakReference(frame)
        val plain = OneShotHandoff<ByteArray>()
        plain.open()
        plain.offer(frame!!)
        frame = null

        plain.close() // e.g. the user cancelled before the screenshot arrived
        assertCollected(watcher, "the mailbox kept a frame after close()")
    }

    private fun assertCollected(reference: WeakReference<*>, message: String) {
        repeat(40) {
            if (reference.get() == null) return
            System.gc()
            Thread.sleep(25)
            // Allocation pressure nudges stubborn collectors; the array is dropped immediately.
            ByteArray(4_000_000)
        }
        assertNull(reference.get(), message)
    }
}
