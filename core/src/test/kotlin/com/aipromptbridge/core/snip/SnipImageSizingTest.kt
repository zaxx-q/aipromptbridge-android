package com.aipromptbridge.core.snip

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SnipImageSizingTest {
    private val cap = SnipImageSizing.MAX_LONG_EDGE_PX

    // ---- fit ---------------------------------------------------------------------------------------------------

    @Test
    fun aCropWithinTheCapIsLeftExactlyAsItIs() {
        val size = PixelSize(900, 1500)
        assertSame(size, SnipImageSizing.fit(size))
    }

    @Test
    fun aCropExactlyAtTheCapIsNotTouched() {
        assertEquals(PixelSize(cap, 700), SnipImageSizing.fit(PixelSize(cap, 700)))
        assertEquals(PixelSize(700, cap), SnipImageSizing.fit(PixelSize(700, cap)))
    }

    @Test
    fun oneSmallerThanTheCapIsNeverEnlarged() {
        assertEquals(PixelSize(40, 30), SnipImageSizing.fit(PixelSize(40, 30)))
    }

    @Test
    fun aFullScreenPhoneCaptureIsShrunkSoTheLongSideEqualsTheCap() {
        // 1080x2400 and 1440x3200 are the two common phone captures; both are 9:20 so both land on the same size.
        assertEquals(PixelSize(706, cap), SnipImageSizing.fit(PixelSize(1080, 2400)))
        assertEquals(PixelSize(706, cap), SnipImageSizing.fit(PixelSize(1440, 3200)))
    }

    @Test
    fun aWideCropIsShrunkAlongItsWidth() {
        assertEquals(PixelSize(cap, 784), SnipImageSizing.fit(PixelSize(3136, 1568)))
    }

    @Test
    fun theAspectRatioIsKeptToWithinRounding() {
        for ((w, h) in listOf(1081 to 2399, 2561 to 1601, 4000 to 3001, 1999 to 2000, 3840 to 2160)) {
            val fitted = SnipImageSizing.fit(PixelSize(w, h))
            assertEquals(cap, fitted.longEdge, "$w x $h")
            val before = w.toDouble() / h
            val after = fitted.width.toDouble() / fitted.height
            assertTrue(abs(before - after) / before < 0.002, "$w x $h became ${fitted.width} x ${fitted.height}")
        }
    }

    @Test
    fun anExtremeStripNeverCollapsesToZeroPixels() {
        assertEquals(PixelSize(1, cap), SnipImageSizing.fit(PixelSize(1, 10_000)))
        assertEquals(PixelSize(cap, 1), SnipImageSizing.fit(PixelSize(9_000, 2)))
    }

    @Test
    fun aCustomCapIsHonoured() {
        assertEquals(PixelSize(500, 250), SnipImageSizing.fit(PixelSize(2000, 1000), maxLongEdge = 500))
    }

    @Test
    fun largeSidesDoNotOverflow() {
        val fitted = SnipImageSizing.fit(PixelSize(Int.MAX_VALUE, 1_000_000_000))
        assertEquals(PixelSize(cap, 730), fitted)
    }

    @Test
    fun aNonPositiveSizeOrCapIsRejected() {
        assertFailsWith<IllegalArgumentException> { PixelSize(0, 10) }
        assertFailsWith<IllegalArgumentException> { PixelSize(10, -1) }
        assertFailsWith<IllegalArgumentException> { SnipImageSizing.fit(PixelSize(10, 10), maxLongEdge = 0) }
    }

    // ---- shrinkSteps ---------------------------------------------------------------------------------------------

    @Test
    fun noStepsWhenNothingChanges() {
        assertEquals(emptyList(), SnipImageSizing.shrinkSteps(PixelSize(800, 600), PixelSize(800, 600)))
    }

    @Test
    fun theUsualFullScreenShrinkIsASingleStep() {
        val target = SnipImageSizing.fit(PixelSize(1440, 3200))
        assertEquals(listOf(target), SnipImageSizing.shrinkSteps(PixelSize(1440, 3200), target))
    }

    @Test
    fun aShrinkBeyondTheStepLimitIsSplitAndEndsExactlyOnTheTarget() {
        val source = PixelSize(6272, 3136) // 4x the cap
        val target = SnipImageSizing.fit(source)
        val steps = SnipImageSizing.shrinkSteps(source, target)

        assertEquals(listOf(PixelSize(3136, 1568), target), steps)
    }

    @Test
    fun aShrinkOfExactlyTheLimitIsStillOneStepButAnyMoreIsTwo() {
        val target = PixelSize(1568, 784)
        val exactly = PixelSize(3920, 1960) // 2.5x on both axes
        assertEquals(listOf(target), SnipImageSizing.shrinkSteps(exactly, target))

        val slightlyMore = PixelSize(3922, 1961)
        assertEquals(2, SnipImageSizing.shrinkSteps(slightlyMore, target).size)
    }

    @Test
    fun noStepEverShrinksByMoreThanTheLimit() {
        for (source in listOf(PixelSize(8000, 4500), PixelSize(1200, 12_000), PixelSize(1, 10_000), PixelSize(20_000, 20_000))) {
            val target = SnipImageSizing.fit(source)
            val steps = SnipImageSizing.shrinkSteps(source, target)
            assertEquals(target, steps.last(), "$source")
            var previous = source
            for (step in steps) {
                assertTrue(step.width <= previous.width && step.height <= previous.height, "$source: $previous -> $step grows")
                val ratio = maxOf(previous.width.toDouble() / step.width, previous.height.toDouble() / step.height)
                assertTrue(ratio <= SnipImageSizing.MAX_SINGLE_STEP_RATIO + 1e-9, "$source: $previous -> $step shrinks by $ratio")
                previous = step
            }
        }
    }

    @Test
    fun aThinStripKeepsItsOneAxisAtOnePixelThroughEveryStep() {
        val steps = SnipImageSizing.shrinkSteps(PixelSize(1, 10_000), PixelSize(1, cap))
        assertEquals(listOf(PixelSize(1, 5000), PixelSize(1, 2500), PixelSize(1, cap)), steps)
    }

    @Test
    fun enlargingIsRefused() {
        assertFailsWith<IllegalArgumentException> { SnipImageSizing.shrinkSteps(PixelSize(100, 100), PixelSize(200, 100)) }
        assertFailsWith<IllegalArgumentException> { SnipImageSizing.shrinkSteps(PixelSize(100, 100), PixelSize(50, 50), maxStepRatio = 1.0) }
    }

    // ---- format choice -------------------------------------------------------------------------------------------

    @Test
    fun aPngWithinTheBudgetNeverTriggersAJpegTrial() {
        assertFalse(SnipImageSizing.needsJpegTrial(SnipImageSizing.PNG_BUDGET_BYTES))
        assertTrue(SnipImageSizing.needsJpegTrial(SnipImageSizing.PNG_BUDGET_BYTES + 1))
    }

    @Test
    fun theSmallerEncodingWinsAndATieKeepsLossless() {
        assertEquals(SnipImageFormat.JPEG, SnipImageSizing.pickFormat(pngBytes = 1_500_000, jpegBytes = 170_000))
        assertEquals(SnipImageFormat.PNG, SnipImageSizing.pickFormat(pngBytes = 900_000, jpegBytes = 1_200_000))
        assertEquals(SnipImageFormat.PNG, SnipImageSizing.pickFormat(pngBytes = 900_000, jpegBytes = 900_000))
    }

    @Test
    fun theMimeTypesAreTheOnesProvidersAccept() {
        assertEquals("image/png", SnipImageFormat.PNG.mimeType)
        assertEquals("image/jpeg", SnipImageFormat.JPEG.mimeType)
    }

    // ---- what the sheet and the debug log say ----------------------------------------------------------------------

    @Test
    fun theLabelNamesTheFormatThatActuallyGoesOut() {
        val png = SnipPayloadInfo(SnipImageFormat.PNG, PixelSize(640, 300), PixelSize(640, 300), bytes = 80_000)
        val jpeg = png.copy(format = SnipImageFormat.JPEG)
        assertEquals("640 × 300 · PNG", png.label())
        assertEquals("640 × 300 · JPEG", jpeg.label())
    }

    @Test
    fun theLabelShowsTheSentSizeAndTheSelectedSizeWhenItWasShrunk() {
        val info = SnipPayloadInfo(SnipImageFormat.PNG, PixelSize(706, 1568), PixelSize(1080, 2400), bytes = 400_000)
        assertTrue(info.wasShrunk)
        assertEquals("706 × 1568 · PNG (from 1080 × 2400)", info.label())
    }

    @Test
    fun theDebugLineHasSizesAndBytesAndNothingElse() {
        val info = SnipPayloadInfo(SnipImageFormat.JPEG, PixelSize(706, 1568), PixelSize(1080, 2400), bytes = 170_000)
        assertEquals(
            "Snip payload: JPEG 706x1568 (selected 1080x2400), 166 KB encoded, 221 KB in the request",
            info.debugLine(),
        )
        assertEquals(
            "Snip payload: PNG 300x200, 10 KB encoded, 13 KB in the request",
            SnipPayloadInfo(SnipImageFormat.PNG, PixelSize(300, 200), PixelSize(300, 200), bytes = 10_000).debugLine(),
        )
    }

    @Test
    fun theConstantsKeepOrdinaryPayloadsInsideWhatTheDocumentedProvidersAccept() {
        // The largest payload that stays PNG (the JPEG path is only skipped at or below the budget), base64-encoded.
        // Pathological noise whose JPEG is not smaller than its PNG can still exceed this; that case is not bounded here.
        val largestPlainPngBase64 = (SnipImageSizing.PNG_BUDGET_BYTES + 2) / 3 * 4
        assertTrue(largestPlainPngBase64 < 5 * 1024 * 1024, "above the strictest documented per-image limit (5 MB base64, Bedrock)")
        assertTrue(SnipImageSizing.MAX_LONG_EDGE_PX < 8000, "above Anthropic's 8000 px maximum")
        assertTrue(SnipImageSizing.JPEG_QUALITY in 1..100)
    }
}
