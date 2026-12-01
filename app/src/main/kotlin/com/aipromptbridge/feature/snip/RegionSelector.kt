package com.aipromptbridge.feature.snip

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.aipromptbridge.core.snip.CropMath
import com.aipromptbridge.core.snip.PixelRect
import com.aipromptbridge.core.snip.SelectionBox
import com.aipromptbridge.core.snip.SelectionEdit
import com.aipromptbridge.core.snip.SelectionGrip
import com.aipromptbridge.designsystem.Aipb
import com.aipromptbridge.designsystem.AipbAccent
import com.aipromptbridge.designsystem.AipbIcons
import com.aipromptbridge.designsystem.AipbMono
import com.aipromptbridge.designsystem.AipbShape
import com.aipromptbridge.designsystem.AipbTheme
import com.aipromptbridge.designsystem.glassSurface
import com.aipromptbridge.designsystem.PrimaryButton
import com.aipromptbridge.designsystem.SecondaryButton
import com.aipromptbridge.designsystem.TextAction

/**
 * Full-screen frozen screenshot where the user drags a rectangle (Stitch: "Snip region selection").
 * Visual language: deep-blue dim outside, a glowing cyan frame with print-style crop marks on the corners, a faint
 * rule-of-thirds lattice, mono pixel readout (a measurement). This screen always sits on top of an arbitrary screenshot,
 * so it uses the dark tokens in every theme.
 *
 * The first drag draws the rectangle. After that a drag that starts on a corner or an edge resizes it, one that starts
 * inside moves it, and one that starts anywhere else draws a new rectangle. Which one a touch is, and what each does at the
 * edges of the screen and at the minimum size, is decided by [SelectionEdit] (tested in :core).
 */
@Composable
fun RegionSelector(
    screenshot: Bitmap,
    onCancel: () -> Unit,
    onConfirm: (PixelRect) -> Unit,
) {
    AipbTheme(darkTheme = true) { RegionSelectorContent(screenshot, onCancel, onConfirm) }
}

/** Snip's signal hue, fixed (the overlay is always dark): bright cyan. */
private val SnipCyan = Color(0xFF56D9F2)

@Composable
private fun RegionSelectorContent(
    screenshot: Bitmap,
    onCancel: () -> Unit,
    onConfirm: (PixelRect) -> Unit,
) {
    var box by remember { mutableStateOf<SelectionBox?>(null) }
    // While a drag is running: the part of the rectangle being moved, or null while the drag draws a NEW rectangle from [anchor].
    var grip by remember { mutableStateOf<SelectionGrip?>(null) }
    var anchor by remember { mutableStateOf(Offset.Zero) }
    var viewSize by remember { mutableStateOf(IntSize.Zero) }
    val image = remember(screenshot) { screenshot.asImageBitmap() }
    val density = LocalDensity.current
    val accent = SnipCyan
    val dim = Color(0xA3070913)

    val selection: Rect? = box?.let { Rect(it.left, it.top, it.right, it.bottom) }

    val pixelRect: PixelRect? =
        if (selection != null && viewSize.width > 0 && viewSize.height > 0) {
            CropMath.viewToBitmap(
                selection.left, selection.top, selection.right, selection.bottom,
                viewSize.width.toFloat(), viewSize.height.toFloat(),
                screenshot.width, screenshot.height,
            )
        } else null

    val minSidePx = with(density) { 24.dp.toPx() }
    val grabPx = with(density) { 24.dp.toPx() } // half of a 48 dp touch target, around every corner and edge
    val canConfirm = selection != null && selection.width >= minSidePx && selection.height >= minSidePx

    Box(Modifier.fillMaxSize().onSizeChanged { viewSize = it }) {
        Image(
            bitmap = image,
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.FillBounds,
        )

        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(minSidePx, grabPx) {
                    detectDragGestures(
                        onDragStart = { offset ->
                            val hit = box?.let { SelectionEdit.hitTest(it, offset.x, offset.y, grabPx) }
                            grip = hit
                            if (hit == null) {
                                anchor = offset
                                box = SelectionBox(offset.x, offset.y, offset.x, offset.y)
                            }
                        },
                        onDrag = { change, delta ->
                            change.consume()
                            val current = box ?: return@detectDragGestures
                            val width = viewSize.width.toFloat()
                            val height = viewSize.height.toFloat()
                            val held = grip
                            box = if (held != null) {
                                SelectionEdit.drag(current, held, delta.x, delta.y, width, height, minSidePx)
                            } else {
                                SelectionEdit.between(anchor.x, anchor.y, change.position.x, change.position.y, width, height)
                            }
                        },
                    )
                },
        ) {
            if (selection == null) {
                drawRect(dim)
            } else {
                clipRect(selection.left, selection.top, selection.right, selection.bottom, ClipOp.Difference) {
                    drawRect(dim)
                }
                // faint cyan wash + rule-of-thirds lattice inside the frame
                drawRect(accent.copy(alpha = 0.06f), topLeft = selection.topLeft, size = selection.size)
                val lattice = Color.White.copy(alpha = 0.16f)
                for (i in 1..2) {
                    val fx = selection.left + selection.width * i / 3f
                    val fy = selection.top + selection.height * i / 3f
                    drawLine(lattice, Offset(fx, selection.top), Offset(fx, selection.bottom), 1.dp.toPx())
                    drawLine(lattice, Offset(selection.left, fy), Offset(selection.right, fy), 1.dp.toPx())
                }
                // glow = a wider, fainter copy underneath the crisp frame
                drawRect(accent.copy(alpha = 0.22f), topLeft = selection.topLeft, size = selection.size, style = Stroke(width = 6.dp.toPx()))
                drawRect(accent, topLeft = selection.topLeft, size = selection.size, style = Stroke(width = 1.5.dp.toPx()))
                drawCornerMarks(selection, accent.copy(alpha = 0.30f), length = 26.dp.toPx(), thickness = 8.dp.toPx())
                drawCornerMarks(selection, accent, length = 24.dp.toPx(), thickness = 4.dp.toPx())
                drawEdgeHandles(selection, accent, size = 10.dp.toPx(), minEdge = 96.dp.toPx())
            }
        }

        // Hint
        Row(
            Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 12.dp)
                .clip(AipbShape.Pill)
                .background(Color(0xE60B0D19), AipbShape.Pill)
                .glassSurface(AipbShape.Pill, strong = true)
                .padding(horizontal = 18.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(AipbIcons.Crop, contentDescription = null, modifier = Modifier.size(20.dp), tint = accent)
            Text(
                if (selection == null) "Drag to select a region" else "Drag a corner or edge to adjust, the inside to move",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }

        // Pixel readout, bottom-right of the selection (pixels of the REAL bitmap, not of the view)
        if (selection != null && pixelRect != null) {
            val readoutWidthPx = with(density) { 132.dp.toPx() }
            val gapPx = with(density) { 12.dp.toPx() }
            Text(
                "${pixelRect.width} × ${pixelRect.height}",
                style = AipbMono,
                color = accent,
                maxLines = 1,
                modifier = Modifier
                    .offset {
                        IntOffset(
                            (selection.right - readoutWidthPx).toInt().coerceAtLeast(0),
                            (selection.bottom + gapPx).toInt(),
                        )
                    }
                    .clip(AipbShape.Chip)
                    .background(Color(0xE60B0D19), AipbShape.Chip)
                    .glassSurface(AipbShape.Chip, strong = true)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }

        // Bottom bar: opaque dark base with a bright rim along its top edge
        val rim = Aipb.extra.rimLight
        Row(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                .drawBehind { drawLine(rim, Offset(0f, 0f), Offset(size.width, 0f), 1.dp.toPx()) }
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextAction("Cancel", onClick = onCancel)
            SecondaryButton(
                "Full screen",
                onClick = { onConfirm(PixelRect(0, 0, screenshot.width, screenshot.height)) },
                icon = AipbIcons.Fullscreen,
                modifier = Modifier.weight(1f),
                accent = AipbAccent.Cyan,
            )
            PrimaryButton(
                "Use selection",
                onClick = { pixelRect?.let(onConfirm) },
                enabled = canConfirm,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** Small squares in the middle of each edge that is long enough to have room for one: the edge handles. */
private fun DrawScope.drawEdgeHandles(rect: Rect, color: Color, size: Float, minEdge: Float) {
    val half = size / 2f
    fun handle(cx: Float, cy: Float) = drawRect(color, topLeft = Offset(cx - half, cy - half), size = Size(size, size))
    if (rect.width >= minEdge) {
        handle(rect.center.x, rect.top)
        handle(rect.center.x, rect.bottom)
    }
    if (rect.height >= minEdge) {
        handle(rect.left, rect.center.y)
        handle(rect.right, rect.center.y)
    }
}

/** L-shaped crop marks on the four corners (the "registration mark" look from print proofing). */
private fun DrawScope.drawCornerMarks(rect: Rect, color: Color, length: Float, thickness: Float) {
    fun mark(x: Float, y: Float, dx: Float, dy: Float) {
        drawLine(color, Offset(x, y), Offset(x + dx * length, y), thickness, StrokeCap.Square)
        drawLine(color, Offset(x, y), Offset(x, y + dy * length), thickness, StrokeCap.Square)
    }
    mark(rect.left, rect.top, 1f, 1f)
    mark(rect.right, rect.top, -1f, 1f)
    mark(rect.left, rect.bottom, 1f, -1f)
    mark(rect.right, rect.bottom, -1f, -1f)
}
