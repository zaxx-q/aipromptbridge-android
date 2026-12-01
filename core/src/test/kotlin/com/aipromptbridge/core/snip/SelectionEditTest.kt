package com.aipromptbridge.core.snip

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SelectionEditTest {
    private val box = SelectionBox(100f, 200f, 300f, 400f)       // 200 x 200
    private val grab = 24f
    private val w = 1000f
    private val h = 2000f
    private val min = 48f

    private fun hit(x: Float, y: Float, b: SelectionBox = box) = SelectionEdit.hitTest(b, x, y, grab)
    private fun drag(grip: SelectionGrip, dx: Float, dy: Float, b: SelectionBox = box) = SelectionEdit.drag(b, grip, dx, dy, w, h, min)

    // ---- hit testing

    @Test
    fun cornersEdgesAndInsideAreToldApart() {
        assertEquals(SelectionGrip.TOP_LEFT, hit(100f, 200f))
        assertEquals(SelectionGrip.TOP_RIGHT, hit(305f, 195f))
        assertEquals(SelectionGrip.BOTTOM_RIGHT, hit(300f, 400f))
        assertEquals(SelectionGrip.BOTTOM_LEFT, hit(90f, 410f))
        assertEquals(SelectionGrip.TOP, hit(200f, 210f))
        assertEquals(SelectionGrip.BOTTOM, hit(200f, 395f))
        assertEquals(SelectionGrip.LEFT, hit(110f, 300f))
        assertEquals(SelectionGrip.RIGHT, hit(290f, 300f))
        assertEquals(SelectionGrip.MOVE, hit(200f, 300f))
    }

    @Test
    fun aTouchOutsideEverythingStartsANewSelection() {
        assertNull(hit(50f, 300f))
        assertNull(hit(200f, 100f))
        assertNull(hit(340f, 440f))
    }

    @Test
    fun aTouchJustOutsideAnEdgeStillTakesIt() {
        assertEquals(SelectionGrip.LEFT, hit(80f, 300f))       // 20 px outside, within the grab radius
        assertNull(hit(60f, 300f))                              // 40 px outside
        assertEquals(SelectionGrip.BOTTOM, hit(200f, 420f))
    }

    @Test
    fun anEdgeIsOnlyTakenAlongItsOwnLength() {
        // Level with the top edge but far to its left: not the top edge.
        assertNull(hit(40f, 200f))
        // Level with the top edge, just left of the corner, within the radius of the corner: the corner.
        assertEquals(SelectionGrip.TOP_LEFT, hit(90f, 200f))
    }

    @Test
    fun theNearestCornerWins() {
        val small = SelectionBox(0f, 0f, 60f, 60f)
        // 60 wide: radius is min(24, 20) = 20. A point 10 from the top-left corner and 50 from the others.
        assertEquals(SelectionGrip.TOP_LEFT, SelectionEdit.hitTest(small, 6f, 8f, grab))
        assertEquals(SelectionGrip.BOTTOM_RIGHT, SelectionEdit.hitTest(small, 55f, 52f, grab))
    }

    @Test
    fun aSmallBoxKeepsItsInsideGrabbable() {
        val tiny = SelectionBox(100f, 100f, 130f, 130f)  // radius shrinks to 10
        assertEquals(SelectionGrip.MOVE, SelectionEdit.hitTest(tiny, 115f, 115f, grab))
        assertEquals(SelectionGrip.TOP_LEFT, SelectionEdit.hitTest(tiny, 102f, 102f, grab))
    }

    @Test
    fun aBoxWithNoAreaCannotBeGrabbed() {
        val dot = SelectionBox(50f, 50f, 50f, 50f)
        assertNull(SelectionEdit.hitTest(dot, 55f, 55f, grab))
        assertNull(SelectionEdit.hitTest(dot, 50f, 50f, grab))
    }

    // ---- dragging

    @Test
    fun edgesMoveOnlyTheirOwnSide() {
        assertEquals(SelectionBox(130f, 200f, 300f, 400f), drag(SelectionGrip.LEFT, 30f, 99f))
        assertEquals(SelectionBox(100f, 200f, 350f, 400f), drag(SelectionGrip.RIGHT, 50f, -99f))
        assertEquals(SelectionBox(100f, 150f, 300f, 400f), drag(SelectionGrip.TOP, 99f, -50f))
        assertEquals(SelectionBox(100f, 200f, 300f, 420f), drag(SelectionGrip.BOTTOM, -99f, 20f))
    }

    @Test
    fun cornersMoveBothTheirSides() {
        assertEquals(SelectionBox(80f, 180f, 300f, 400f), drag(SelectionGrip.TOP_LEFT, -20f, -20f))
        assertEquals(SelectionBox(100f, 180f, 340f, 400f), drag(SelectionGrip.TOP_RIGHT, 40f, -20f))
        assertEquals(SelectionBox(100f, 200f, 340f, 430f), drag(SelectionGrip.BOTTOM_RIGHT, 40f, 30f))
        assertEquals(SelectionBox(120f, 200f, 300f, 430f), drag(SelectionGrip.BOTTOM_LEFT, 20f, 30f))
    }

    @Test
    fun theInsideMovesTheWholeBoxWithoutChangingItsSize() {
        assertEquals(SelectionBox(150f, 170f, 350f, 370f), drag(SelectionGrip.MOVE, 50f, -30f))
    }

    @Test
    fun movingStopsAtTheBounds() {
        assertEquals(SelectionBox(0f, 0f, 200f, 200f), drag(SelectionGrip.MOVE, -999f, -999f))
        assertEquals(SelectionBox(800f, 1800f, 1000f, 2000f), drag(SelectionGrip.MOVE, 9999f, 9999f))
    }

    @Test
    fun resizingStopsAtTheBounds() {
        assertEquals(SelectionBox(0f, 0f, 300f, 400f), drag(SelectionGrip.TOP_LEFT, -999f, -999f))
        assertEquals(SelectionBox(100f, 200f, 1000f, 2000f), drag(SelectionGrip.BOTTOM_RIGHT, 9999f, 9999f))
    }

    @Test
    fun aBoxNeverFlipsOrGetsSmallerThanTheMinimum() {
        // Dragging the left edge far past the right edge stops min px short of it.
        assertEquals(SelectionBox(252f, 200f, 300f, 400f), drag(SelectionGrip.LEFT, 999f, 0f))
        assertEquals(SelectionBox(100f, 200f, 148f, 400f), drag(SelectionGrip.RIGHT, -999f, 0f))
        assertEquals(SelectionBox(100f, 352f, 300f, 400f), drag(SelectionGrip.TOP, 0f, 999f))
        assertEquals(SelectionBox(100f, 200f, 300f, 248f), drag(SelectionGrip.BOTTOM, 0f, -999f))
        assertEquals(SelectionBox(252f, 352f, 300f, 400f), drag(SelectionGrip.TOP_LEFT, 999f, 999f))
    }

    @Test
    fun aBoxThatIsAlreadySmallerThanTheMinimumCanBeMovedAndEnlargedButNotShrunk() {
        val small = SelectionBox(100f, 100f, 120f, 130f) // 20 x 30, under the 48 minimum
        assertEquals(SelectionBox(100f, 100f, 220f, 130f), drag(SelectionGrip.RIGHT, 100f, 0f, small))
        assertEquals(SelectionBox(100f, 100f, 120f, 130f), drag(SelectionGrip.RIGHT, -100f, 0f, small), "cannot get smaller than it is")
        assertEquals(SelectionBox(130f, 110f, 150f, 140f), drag(SelectionGrip.MOVE, 30f, 10f, small))
    }

    @Test
    fun aNewSelectionIsTheBoxBetweenTwoPointsInsideTheBounds() {
        assertEquals(SelectionBox(10f, 20f, 50f, 80f), SelectionEdit.between(50f, 80f, 10f, 20f, w, h))
        assertEquals(SelectionBox(0f, 0f, 1000f, 2000f), SelectionEdit.between(-5f, -5f, 5000f, 9000f, w, h))
    }

    @Test
    fun noSequenceOfDragsLeavesTheBoundsOrFlipsTheBox() {
        val random = Random(42)
        val grips = SelectionGrip.entries
        repeat(300) {
            var b = SelectionBox(300f, 500f, 600f, 900f)
            repeat(60) {
                val grip = grips[random.nextInt(grips.size)]
                b = SelectionEdit.drag(b, grip, random.nextFloat() * 400 - 200, random.nextFloat() * 400 - 200, w, h, min)
                assertTrue(b.left >= 0f && b.top >= 0f && b.right <= w && b.bottom <= h, "inside bounds: $b")
                assertTrue(b.width >= min - 0.001f && b.height >= min - 0.001f, "at least the minimum: $b")
            }
        }
    }

    @Test
    fun grabbingARandomPointAndDraggingItNeverFlipsTheBox() {
        val random = Random(9)
        repeat(2_000) {
            val b = SelectionBox(200f, 300f, 200f + random.nextFloat() * 300 + 1, 300f + random.nextFloat() * 300 + 1)
            val x = random.nextFloat() * 700
            val y = random.nextFloat() * 800
            val grip = SelectionEdit.hitTest(b, x, y, grab) ?: return@repeat
            val moved = SelectionEdit.drag(b, grip, random.nextFloat() * 600 - 300, random.nextFloat() * 600 - 300, w, h, min)
            assertTrue(moved.left <= moved.right && moved.top <= moved.bottom, "normalised after $grip: $b -> $moved")
        }
    }
}
