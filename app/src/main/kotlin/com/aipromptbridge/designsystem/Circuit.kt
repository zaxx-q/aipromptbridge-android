package com.aipromptbridge.designsystem

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isUnspecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * Circuit-schematic illustrations (the reference's "central raised module wired to satellites"), adapted to this app:
 * the module is the bridge between what you capture (text selection, snip) and where the answer goes (chat, history).
 * Both are purely decorative and hidden from TalkBack.
 */

private const val SceneW = 380f
private const val SceneH = 188f

/**
 * Hero for the Settings home. Design space is 380 x 188 and scales uniformly with the available width.
 * Left traces carry "input" pulses into the module (violet = text, cyan = snip); right traces carry results out
 * (mint = chat, amber = history). Pulses stop moving when the user disabled animations.
 */
@Composable
fun BridgeScene(modifier: Modifier = Modifier) {
    val x = Aipb.extra
    val motion = rememberAmbientMotion()
    val transition = rememberInfiniteTransition(label = "bridge")
    val flow = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(3600, easing = LinearEasing)),
        label = "bridge-flow",
    )
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(SceneW / SceneH)
            .clearAndSetSemantics { },
    ) {
        val s = maxWidth.value / SceneW

        Box(
            Modifier
                .matchParentSize()
                .drawWithCache {
                    val u = size.width / SceneW
                    val base = if (x.isDark) Color(0xFFBACFF7) else Color(0xFF4B5AC0)

                    // trace i: 0 = top-left, 1 = bottom-left, 2 = top-right, 3 = bottom-right (all drawn chip -> module)
                    fun trace(left: Boolean, top: Boolean): Path {
                        fun px(v: Float) = (if (left) v else SceneW - v) * u
                        fun py(v: Float) = (if (top) v else SceneH - v) * u
                        return Path().apply {
                            moveTo(px(78f), py(36f))
                            lineTo(px(118f), py(36f))
                            lineTo(px(134f), py(52f))
                            lineTo(px(134f), py(78f))
                            lineTo(px(150f), py(94f))
                        }
                    }
                    val traces = listOf(trace(true, true), trace(true, false), trace(false, true), trace(false, false))
                    val measures = traces.map { PathMeasure().apply { setPath(it, false) } }
                    val colors = listOf(x.violet, x.cyan, x.mint, x.amber)

                    val leftBrush = Brush.horizontalGradient(
                        listOf(base.copy(alpha = 0.30f), base.copy(alpha = 0.12f)),
                        startX = 78f * u,
                        endX = 150f * u,
                    )
                    val rightBrush = Brush.horizontalGradient(
                        listOf(base.copy(alpha = 0.30f), base.copy(alpha = 0.12f)),
                        startX = (SceneW - 78f) * u,
                        endX = (SceneW - 150f) * u,
                    )
                    val glow = Brush.radialGradient(
                        0f to x.brandGlow,
                        0.55f to x.brandEnd.copy(alpha = 0.16f),
                        1f to x.brandEnd.copy(alpha = 0f),
                        center = Offset(190f * u, 94f * u),
                        radius = 104f * u,
                    )
                    val bodyBrush = Brush.verticalGradient(
                        listOf(Color(0xFF1B1E3C), Color(0xFF0B0C1C)),
                        startY = 58f * u,
                        endY = 130f * u,
                    )
                    val innerGlow = Brush.radialGradient(
                        listOf(x.brandStart.copy(alpha = 0.34f), x.brandStart.copy(alpha = 0f)),
                        center = Offset(190f * u, 98f * u),
                        radius = 28f * u,
                    )
                    val glyphBrush = Brush.linearGradient(
                        listOf(Color(0xFFD8ECF8), Color(0xFF8E7BFF)),
                        start = Offset(167f * u, 78f * u),
                        end = Offset(213f * u, 110f * u),
                    )
                    // Bridge glyph in module space (origin 154,58): an arch over a deck.
                    val arch = Path().apply {
                        moveTo((154f + 17f) * u, (58f + 46f) * u)
                        lineTo((154f + 17f) * u, (58f + 41f) * u)
                        cubicTo(
                            (154f + 29.667f) * u, (58f + 23f) * u,
                            (154f + 42.333f) * u, (58f + 23f) * u,
                            (154f + 55f) * u, (58f + 41f) * u,
                        )
                        lineTo((154f + 55f) * u, (58f + 46f) * u)
                    }
                    val deck = Path().apply {
                        moveTo((154f + 13f) * u, (58f + 51f) * u)
                        lineTo((154f + 59f) * u, (58f + 51f) * u)
                    }

                    onDrawBehind {
                        val t = if (motion) flow.value else 0.3f

                        drawCircle(glow, radius = 104f * u, center = Offset(190f * u, 94f * u))

                        // wires
                        val wire = Stroke(width = 1.2f * u, join = StrokeJoin.Round)
                        drawPath(traces[0], brush = leftBrush, style = wire)
                        drawPath(traces[1], brush = leftBrush, style = wire)
                        drawPath(traces[2], brush = rightBrush, style = wire)
                        drawPath(traces[3], brush = rightBrush, style = wire)
                        val link = base.copy(alpha = 0.22f)
                        drawLine(link, Offset(150f * u, 94f * u), Offset(154f * u, 94f * u), strokeWidth = 1.2f * u)
                        drawLine(link, Offset(226f * u, 94f * u), Offset((SceneW - 150f) * u, 94f * u), strokeWidth = 1.2f * u)

                        // solder nodes
                        val node = base.copy(alpha = 0.55f)
                        for ((nx, ny) in listOf(78f to 36f, 78f to 152f, 302f to 36f, 302f to 152f)) {
                            drawCircle(node, radius = 2f * u, center = Offset(nx * u, ny * u))
                        }
                        drawCircle(node, radius = 2.4f * u, center = Offset(150f * u, 94f * u))
                        drawCircle(node, radius = 2.4f * u, center = Offset((SceneW - 150f) * u, 94f * u))

                        // pulses: inputs flow into the module, outputs flow out of it
                        for (i in 0 until 4) {
                            val measure = measures[i]
                            val length = measure.length
                            val intoModule = i < 2
                            val progress = (t + i * 0.23f) % 1f
                            for (k in 0..3) {
                                val back = (progress - k * 0.03f).coerceAtLeast(0f)
                                val d = (if (intoModule) back else 1f - back) * length
                                val p = measure.getPosition(d)
                                if (p.isUnspecified) continue
                                val fade = 1f - k * 0.27f
                                if (k == 0) drawCircle(colors[i].copy(alpha = 0.18f), radius = 8f * u, center = p)
                                drawCircle(colors[i].copy(alpha = fade), radius = (3.2f - k * 0.5f) * u, center = p)
                            }
                        }

                        // central module
                        val ring = Stroke(width = 1f * u)
                        drawRoundRect(
                            color = x.glint.copy(alpha = 0.12f),
                            topLeft = Offset(151f * u, 55f * u),
                            size = Size(78f * u, 78f * u),
                            cornerRadius = CornerRadius(23f * u),
                            style = ring,
                        )
                        drawRoundRect(
                            brush = bodyBrush,
                            topLeft = Offset(154f * u, 58f * u),
                            size = Size(72f * u, 72f * u),
                            cornerRadius = CornerRadius(20f * u),
                        )
                        drawRoundRect(
                            color = base.copy(alpha = 0.22f),
                            topLeft = Offset(154f * u, 58f * u),
                            size = Size(72f * u, 72f * u),
                            cornerRadius = CornerRadius(20f * u),
                            style = ring,
                        )
                        drawCircle(innerGlow, radius = 28f * u, center = Offset(190f * u, 98f * u))
                        drawLine(
                            color = Color(0xFFD8ECF8).copy(alpha = 0.65f),
                            start = Offset((154f + 14f) * u, (58f + 1.2f) * u),
                            end = Offset((154f + 58f) * u, (58f + 1.2f) * u),
                            strokeWidth = 1.4f * u,
                            cap = StrokeCap.Round,
                        )
                        val glyph = Stroke(width = 4f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
                        drawPath(arch, brush = glyphBrush, style = glyph)
                        drawPath(deck, brush = glyphBrush, style = glyph)
                        drawCircle(x.glint.copy(alpha = 0.25f), radius = 7f * u, center = Offset(190f * u, 88f * u))
                        drawCircle(Color.White, radius = 3f * u, center = Offset(190f * u, 88f * u))
                    }
                },
        )

        // travelling glint around the module's edge
        Box(
            Modifier
                .offset((154f * s).dp, (58f * s).dp)
                .size((72f * s).dp)
                .glintRing(cornerRadius = (20f * s).dp, strokeWidth = (1.5f * s).dp),
        )

        // satellites: inputs on the left, outputs on the right
        // (each chip's inner edge meets the solder node where its wire starts: x = 78 on the left, 302 on the right)
        Satellite(AipbIcons.TextSelection, AipbAccent.Violet, 34f, 14f, s)
        Satellite(AipbIcons.Snip, AipbAccent.Cyan, 34f, 130f, s)
        Satellite(AipbIcons.Chat, AipbAccent.Mint, 302f, 14f, s)
        Satellite(AipbIcons.History, AipbAccent.Amber, 302f, 130f, s)
    }
}

@Composable
private fun Satellite(icon: ImageVector, accent: AipbAccent, left: Float, top: Float, s: Float) {
    Box(Modifier.offset((left * s).dp, (top * s).dp)) {
        IconChip(icon, accent, size = (44f * s).dp, iconSize = (24f * s).dp)
    }
}

/**
 * Empty-state emblem: a glowing glass tile with the screen's icon, a slowly turning dashed orbit and two nodes.
 * [accent] is the hue of the feature (amber = history, violet = actions...).
 */
@Composable
fun GlowEmblem(
    icon: ImageVector,
    accent: AipbAccent,
    modifier: Modifier = Modifier,
    diameter: Dp = 144.dp,
) {
    val c = Aipb.extra.accent(accent)
    val motion = rememberAmbientMotion()
    val transition = rememberInfiniteTransition(label = "emblem")
    val spin = transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(24_000, easing = LinearEasing)),
        label = "emblem-spin",
    )
    val tile = diameter * 0.5f
    Box(
        modifier = modifier
            .size(diameter)
            .clearAndSetSemantics { },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .matchParentSize()
                .drawBehind {
                    val r = this.size.minDimension / 2f
                    val mid = this.center
                    drawCircle(
                        Brush.radialGradient(listOf(c.copy(alpha = 0.30f), c.copy(alpha = 0f)), center = mid, radius = r),
                        radius = r,
                        center = mid,
                    )
                    val orbit = r * 0.82f
                    val dash = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 7.dp.toPx()))
                    rotate(if (motion) spin.value else 0f, pivot = mid) {
                        drawCircle(
                            color = c.copy(alpha = 0.35f),
                            radius = orbit,
                            center = mid,
                            style = Stroke(width = 1.dp.toPx(), pathEffect = dash),
                        )
                        drawCircle(c, radius = 3.dp.toPx(), center = Offset(mid.x + orbit, mid.y))
                        drawCircle(
                            c.copy(alpha = 0.55f),
                            radius = 2.dp.toPx(),
                            center = Offset(mid.x - orbit * 0.5f, mid.y + orbit * 0.866f),
                        )
                    }
                },
        )
        Box(
            Modifier
                .size(tile)
                .softGlow(c.copy(alpha = 0.35f), radius = 18.dp, cornerRadius = 22.dp, yOffset = 4.dp)
                .glassSurface(RoundedCornerShape(22.dp), strong = true, tint = c)
                .glintRing(cornerRadius = 22.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = c, modifier = Modifier.size(tile * 0.46f))
        }
    }
}
