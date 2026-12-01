package com.aipromptbridge.core.sheet

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class SheetDismissPolicyTest {
    @Test
    fun anIdleSheetClosesWithoutAsking() {
        assertNull(SheetDismissPolicy.reason(requestInFlight = false, drafts = emptyList()))
        assertNull(SheetDismissPolicy.reason(requestInFlight = false, drafts = listOf("", "   ", "\n")))
    }

    @Test
    fun aRunningRequestAsksFirst() {
        assertEquals(DismissReason.REQUEST_IN_FLIGHT, SheetDismissPolicy.reason(true, emptyList()))
    }

    @Test
    fun typedTextThatWasNotSentAsksFirst() {
        assertEquals(DismissReason.UNSENT_TEXT, SheetDismissPolicy.reason(false, listOf("", "make it shorter")))
    }

    @Test
    fun oneNonBlankInputAmongManyIsEnough() {
        assertEquals(DismissReason.UNSENT_TEXT, SheetDismissPolicy.reason(false, listOf("", "", "x")))
    }

    @Test
    fun aRunningRequestWinsOverTypedText() {
        assertEquals(DismissReason.REQUEST_IN_FLIGHT, SheetDismissPolicy.reason(true, listOf("draft")))
    }

    @Test
    fun everyReasonHasItsOwnPlainWording() {
        val inFlight = SheetDismissPolicy.confirmation(DismissReason.REQUEST_IN_FLIGHT)
        val text = SheetDismissPolicy.confirmation(DismissReason.UNSENT_TEXT)

        assertEquals("Stop and close?", inFlight.title)
        assertEquals("Close", inFlight.confirmLabel)
        assertEquals("Discard", text.confirmLabel)
        assertNotEquals(inFlight.message, text.message)
    }
}
