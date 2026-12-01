package com.aipromptbridge.core.snip

import kotlin.math.abs
import kotlin.math.sqrt

/** A selection rectangle in VIEW pixels, always normalised (`left <= right`, `top <= bottom`). */
data class SelectionBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
}

/** The part of a selection a finger can take hold of. */
enum class SelectionGrip(internal val left: Boolean, internal val top: Boolean, internal val right: Boolean, internal val bottom: Boolean) {
    TOP_LEFT(true, true, false, false),
    TOP(false, true, false, false),
    TOP_RIGHT(false, true, true, false),
    RIGHT(false, false, true, false),
    BOTTOM_RIGHT(false, false, true, true),
    BOTTOM(false, false, false, true),
    BOTTOM_LEFT(true, false, false, true),
    LEFT(true, false, false, false),

    /** The inside: moves the whole rectangle. */
    MOVE(true, true, true, true),
}

/**
 * The geometry of adjusting a Snip selection after it was drawn: which handle a touch takes, and what a drag of it does.
 * Pure float math in view pixels (the screen layer converts to bitmap pixels with [CropMath] afterwards), so it is tested
 * without Android.
 */
object SelectionEdit {

    /**
     * What a touch at ([x], [y]) takes hold of, or null when it is on none of it (the screen then starts a NEW selection).
     *
     * Corners win over edges, edges over the inside. [grabRadius] is how far from a corner or an edge still counts
     * (about half a 48 dp touch target). It shrinks for a small selection, to a third of its smaller side, so that the
     * handles of a tiny box cannot cover all of it and the inside stays grabbable.
     */
    fun hitTest(box: SelectionBox, x: Float, y: Float, grabRadius: Float): SelectionGrip? {
        val radius = minOf(grabRadius, minOf(box.width, box.height) / 3f)
        if (radius > 0f) {
            // Corners first: the nearest one within the radius.
            val corners = listOf(
                SelectionGrip.TOP_LEFT to distance(x, y, box.left, box.top),
                SelectionGrip.TOP_RIGHT to distance(x, y, box.right, box.top),
                SelectionGrip.BOTTOM_RIGHT to distance(x, y, box.right, box.bottom),
                SelectionGrip.BOTTOM_LEFT to distance(x, y, box.left, box.bottom),
            )
            corners.filter { it.second <= radius }.minByOrNull { it.second }?.let { return it.first }

            // Then edges: within the radius of the edge line AND within the extent of that edge.
            val inColumns = x >= box.left - radius && x <= box.right + radius
            val inRows = y >= box.top - radius && y <= box.bottom + radius
            val edges = buildList {
                if (inColumns) {
                    add(SelectionGrip.TOP to abs(y - box.top))
                    add(SelectionGrip.BOTTOM to abs(y - box.bottom))
                }
                if (inRows) {
                    add(SelectionGrip.LEFT to abs(x - box.left))
                    add(SelectionGrip.RIGHT to abs(x - box.right))
                }
            }
            edges.filter { it.second <= radius }.minByOrNull { it.second }?.let { return it.first }
        }
        val inside = x > box.left && x < box.right && y > box.top && y < box.bottom
        return if (inside) SelectionGrip.MOVE else null
    }

    /**
     * The box after the finger moved by ([dx], [dy]) while holding [grip].
     *  - An edge or corner moves only its own edges; they stop at the bounds and at [minSide] from the opposite edge,
     *    so a box never flips over or shrinks away.
     *  - MOVE shifts the box and stops it at the bounds; its size never changes.
     */
    fun drag(box: SelectionBox, grip: SelectionGrip, dx: Float, dy: Float, boundsWidth: Float, boundsHeight: Float, minSide: Float): SelectionBox {
        if (grip == SelectionGrip.MOVE) {
            val moveX = dx.coerceIn(-box.left, boundsWidth - box.right)
            val moveY = dy.coerceIn(-box.top, boundsHeight - box.bottom)
            return SelectionBox(box.left + moveX, box.top + moveY, box.right + moveX, box.bottom + moveY)
        }
        // A box that is already smaller than minSide (just drawn) may still be adjusted: it simply cannot get smaller.
        val minW = if (box.width < minSide) box.width else minSide
        val minH = if (box.height < minSide) box.height else minSide

        var left = box.left
        var right = box.right
        var top = box.top
        var bottom = box.bottom
        if (grip.left) left = (left + dx).coerceIn(0f, right - minW)
        if (grip.right) right = (right + dx).coerceIn(left + minW, boundsWidth)
        if (grip.top) top = (top + dy).coerceIn(0f, bottom - minH)
        if (grip.bottom) bottom = (bottom + dy).coerceIn(top + minH, boundsHeight)
        return SelectionBox(left, top, right, bottom)
    }

    /** A NEW selection: the box between two touch points, kept inside the bounds. */
    fun between(x1: Float, y1: Float, x2: Float, y2: Float, boundsWidth: Float, boundsHeight: Float): SelectionBox {
        val ax = x1.coerceIn(0f, boundsWidth)
        val bx = x2.coerceIn(0f, boundsWidth)
        val ay = y1.coerceIn(0f, boundsHeight)
        val by = y2.coerceIn(0f, boundsHeight)
        return SelectionBox(minOf(ax, bx), minOf(ay, by), maxOf(ax, bx), maxOf(ay, by))
    }

    private fun distance(x1: Float, y1: Float, x2: Float, y2: Float): Float {
        val dx = x1 - x2
        val dy = y1 - y2
        return sqrt(dx * dx + dy * dy)
    }
}
