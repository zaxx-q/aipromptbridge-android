package com.aipromptbridge.designsystem

import android.graphics.BlurMaskFilter
import android.graphics.RectF
import android.provider.Settings
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.hypot
import kotlin.math.min

/*
 * Visual effects of the "Signal Glass" look: glass surfaces, soft glows, the brand gradient capsule, the rotating
 * glint, the ambient aurora backdrop and a few small shared pieces (gradient title, icon chip, glass icon button).
 *
 * Performance notes: glows are blurred ONCE per size (drawWithCache), animations only read their State inside draw
 * blocks (no recomposition per frame), and the animated backdrop lives on its own graphics layer so it never
 * invalidates the content above it.
 */

/** False when the user turned animations off (Developer options / "Remove animations") or in the Studio preview. */
@Composable
fun rememberAmbientMotion(): Boolean {
    val context = LocalContext.current
    val inspection = LocalInspectionMode.current
    return remember(context, inspection) {
        if (inspection) {
            false
        } else {
            try {
                Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f
            } catch (e: Exception) {
                true
            }
        }
    }
}

/** Press feedback: the element shrinks a hair while pressed. Pass the same [source] that the clickable uses. */
internal fun Modifier.pressScale(source: InteractionSource, pressedScale: Float = 0.97f): Modifier = composed {
    val pressed by source.collectIsPressedAsState()
    val scale = animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "press-scale",
    )
    Modifier.graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
    }
}

/**
 * A soft coloured halo around a rounded rectangle (BlurMaskFilter, hardware accelerated since API 28; minSdk is 30).
 * Only the OUTSIDE of the element is painted, so translucent fills on top are never tinted by their own glow.
 * The parent must not clip, so leave [radius] of free space around the element.
 */
fun Modifier.softGlow(
    color: Color,
    radius: Dp = 18.dp,
    cornerRadius: Dp = 999.dp,
    yOffset: Dp = 6.dp,
    spread: Dp = 0.dp,
): Modifier = drawWithCache {
    val argb = color.toArgb()
    val blur = radius.toPx().coerceAtLeast(1f)
    val spreadPx = spread.toPx()
    val dy = yOffset.toPx()
    val w = size.width
    val h = size.height
    val r = min(cornerRadius.toPx(), min(w, h) / 2f)
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        this.color = argb
        maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
    }
    val rect = RectF(-spreadPx, dy - spreadPx, w + spreadPx, h + dy + spreadPx)
    val rectRadius = r + spreadPx
    val hole = Path().apply { addRoundRect(RoundRect(0f, 0f, w, h, r, r)) }
    onDrawBehind {
        clipPath(hole, clipOp = ClipOp.Difference) {
            drawIntoCanvas { canvas -> canvas.nativeCanvas.drawRoundRect(rect, rectRadius, rectRadius, paint) }
        }
    }
}

/**
 * Glass panel: translucent blue-white fill, a soft light at the top edge, a hairline border and a brighter rim along
 * the top (the reference's "inset 0 1px 1px" highlight). [tint] adds a faint coloured wash from the top-left corner.
 */
fun Modifier.glassSurface(
    shape: Shape = AipbShape.Panel,
    strong: Boolean = false,
    tint: Color = Color.Unspecified,
): Modifier = composed {
    val x = Aipb.extra
    val fill = if (strong) x.glassStrong else x.glassFill
    Modifier
        .drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            val reach = (64.dp.toPx() / size.height.coerceAtLeast(1f)).coerceIn(0.05f, 1f)
            val topLight = Brush.verticalGradient(
                0f to x.glassTop,
                reach to x.glassTop.copy(alpha = 0f),
                1f to x.glassTop.copy(alpha = 0f),
                startY = 0f,
                endY = size.height,
            )
            val wash = if (tint != Color.Unspecified) {
                Brush.radialGradient(
                    0f to tint.copy(alpha = 0.20f),
                    1f to tint.copy(alpha = 0f),
                    center = Offset(size.width * 0.12f, 0f),
                    radius = size.width * 0.9f,
                )
            } else {
                null
            }
            onDrawBehind {
                drawOutline(outline, color = fill)
                drawOutline(outline, brush = topLight)
                if (wash != null) drawOutline(outline, brush = wash)
            }
        }
        .border(
            width = 1.dp,
            brush = Brush.verticalGradient(0f to x.rimLight, 0.3f to x.glassEdge, 1f to x.hairline),
            shape = shape,
        )
}

/**
 * The brand gradient capsule (violet -> blue) with a glow and a light rim: primary actions and the selected state.
 * Disabled = flat, quiet fill (no glow). Text/icons on top must use [AipbExtraColors.onBrand].
 */
fun Modifier.brandSurface(
    enabled: Boolean = true,
    shape: Shape = AipbShape.Pill,
    glow: Boolean = true,
    glowCorner: Dp = 999.dp,
): Modifier = composed {
    val x = Aipb.extra
    val cs = MaterialTheme.colorScheme
    if (!enabled) {
        Modifier
            .clip(shape)
            .background(cs.onSurface.copy(alpha = 0.12f), shape)
    } else {
        // glow = false inside scrolling rows (LazyRow clips to its bounds, which would cut the halo off)
        (if (glow) Modifier.softGlow(x.brandGlow, radius = 16.dp, cornerRadius = glowCorner, yOffset = 6.dp) else Modifier)
            .clip(shape)
            .background(Brush.horizontalGradient(listOf(x.brandStart, x.brandEnd)), shape)
            .drawBehind {
                val h = size.height * 0.6f
                drawRect(
                    brush = Brush.verticalGradient(
                        listOf(Color.White.copy(alpha = 0.18f), Color.White.copy(alpha = 0f)),
                        startY = 0f,
                        endY = h,
                    ),
                    size = Size(size.width, h),
                )
            }
            .border(
                1.dp,
                Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.45f), Color.White.copy(alpha = 0.06f))),
                shape,
            )
    }
}

/**
 * A light glint that travels around the perimeter (the reference's conic-gradient capsule edge). Drawn over the
 * content as a thin ring; use sparingly (hero module, floating button).
 */
fun Modifier.glintRing(
    cornerRadius: Dp,
    strokeWidth: Dp = 1.5.dp,
    periodMillis: Int = 5200,
): Modifier = composed {
    val x = Aipb.extra
    val motion = rememberAmbientMotion()
    val transition = rememberInfiniteTransition(label = "glint")
    val angle = transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(periodMillis, easing = LinearEasing)),
        label = "glint-angle",
    )
    Modifier.drawWithCache {
        val w = size.width
        val h = size.height
        val sw = strokeWidth.toPx()
        val r = min(cornerRadius.toPx(), min(w, h) / 2f)
        val inner = (r - sw).coerceAtLeast(0f)
        val ring = Path().apply {
            fillType = PathFillType.EvenOdd
            addRoundRect(RoundRect(0f, 0f, w, h, r, r))
            addRoundRect(RoundRect(sw, sw, w - sw, h - sw, inner, inner))
        }
        val center = Offset(w / 2f, h / 2f)
        val reach = hypot(w, h) / 2f + 2f
        val sweep = Brush.sweepGradient(
            0f to x.glint.copy(alpha = 0f),
            0.55f to x.glint.copy(alpha = 0f),
            0.86f to x.glint.copy(alpha = 0.95f),
            1f to x.glint.copy(alpha = 0f),
            center = center,
        )
        val baseRing = x.glint.copy(alpha = 0.14f)
        onDrawWithContent {
            drawContent()
            drawPath(ring, color = baseRing)
            clipPath(ring) {
                rotate(if (motion) angle.value else 40f, pivot = center) {
                    drawCircle(brush = sweep, radius = reach, center = center)
                }
            }
        }
    }
}

/**
 * Ambient background: the canvas colour, three slowly drifting aurora blobs (violet / cyan / rose) and two faint
 * vertical "construction" lines at the 16dp content margins with small registration crosses.
 */
@Composable
fun AipbBackdrop(modifier: Modifier = Modifier) {
    val x = Aipb.extra
    val background = MaterialTheme.colorScheme.background
    val motion = rememberAmbientMotion()
    val transition = rememberInfiniteTransition(label = "aurora")
    val phase = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(22_000, easing = LinearEasing), RepeatMode.Reverse),
        label = "aurora-phase",
    )
    Box(
        modifier = modifier
            .background(background)
            .graphicsLayer { } // own layer: the drift redraws only this backdrop, not the content above it
            .drawBehind {
                val p = if (motion) phase.value else 0.5f
                val w = size.width
                val h = size.height
                drawRect(
                    Brush.radialGradient(
                        listOf(x.auroraA, x.auroraA.copy(alpha = 0f)),
                        center = Offset(w * (0.05f + 0.35f * p), h * 0.04f),
                        radius = w * 0.95f,
                    ),
                )
                drawRect(
                    Brush.radialGradient(
                        listOf(x.auroraB, x.auroraB.copy(alpha = 0f)),
                        center = Offset(w * (1.0f - 0.30f * p), h * 0.30f),
                        radius = w * 0.8f,
                    ),
                )
                drawRect(
                    Brush.radialGradient(
                        listOf(x.auroraC, x.auroraC.copy(alpha = 0f)),
                        center = Offset(w * (0.20f + 0.30f * (1f - p)), h),
                        radius = w * 0.9f,
                    ),
                )
                // construction lattice
                val margin = 16.dp.toPx()
                val hairline = 1.dp.toPx()
                val fade = Brush.verticalGradient(listOf(x.lattice, x.lattice.copy(alpha = 0f)), startY = 0f, endY = h)
                drawLine(fade, Offset(margin, 0f), Offset(margin, h), strokeWidth = hairline)
                drawLine(fade, Offset(w - margin, 0f), Offset(w - margin, h), strokeWidth = hairline)
                val cross = 4.dp.toPx()
                val crossY = 112.dp.toPx()
                val mark = x.lattice.copy(alpha = (x.lattice.alpha * 2.5f).coerceAtMost(1f))
                for (cx in listOf(margin, w - margin)) {
                    drawLine(mark, Offset(cx - cross, crossY), Offset(cx + cross, crossY), strokeWidth = hairline)
                    drawLine(mark, Offset(cx, crossY - cross), Offset(cx, crossY + cross), strokeWidth = hairline)
                }
            },
    )
}

/**
 * Full-screen page surface: replaces `Surface(color = background)` on every screen. Draws the [AipbBackdrop] behind
 * the content and sets the default content colour to onBackground.
 */
@Composable
fun AipbSurface(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier = modifier, propagateMinConstraints = true) {
        AipbBackdrop(Modifier.matchParentSize())
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground, content = content)
    }
}

/**
 * Gradient heading (the reference's soft blue-white fade with a faint glow). BasicText on purpose: Material's Text
 * merges its colour into the style and could override the brush.
 */
@Composable
fun AipbTitle(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.titleLarge,
    maxLines: Int = 1,
) {
    val x = Aipb.extra
    BasicText(
        text = text,
        modifier = modifier,
        style = style.copy(
            brush = Brush.verticalGradient(listOf(x.headingTop, x.headingBottom)),
            shadow = Shadow(color = x.headingGlow, offset = Offset(0f, 2f), blurRadius = 16f),
        ),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Rounded tile with a tinted wash and a tinted glyph: the leading icon of rows and the satellites of the hero. */
@Composable
fun IconChip(
    icon: ImageVector,
    accent: AipbAccent,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    iconSize: Dp = 22.dp,
) {
    val c = Aipb.extra.accent(accent)
    val shape = AipbShape.Chip
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(Brush.linearGradient(listOf(c.copy(alpha = 0.24f), c.copy(alpha = 0.08f))), shape)
            .border(1.dp, c.copy(alpha = 0.34f), shape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = c, modifier = Modifier.size(iconSize))
    }
}

/** 40dp glass circle with a 48dp touch target, for top-bar actions ("Add", "Search"...). */
@Composable
fun GlassIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: AipbAccent? = null,
    enabled: Boolean = true,
) {
    val tint = if (accent != null) Aipb.extra.accent(accent) else MaterialTheme.colorScheme.onSurface
    val source = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .size(40.dp)
            .pressScale(source)
            .clip(CircleShape)
            .glassSurface(CircleShape, strong = true)
            .clickable(
                interactionSource = source,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = contentDescription,
            tint = if (enabled) tint else tint.copy(alpha = 0.38f),
            modifier = Modifier.size(22.dp),
        )
    }
}

/** A status dot with an expanding halo ("live" feel). The halo is static when animations are off. */
@Composable
fun PulseDot(color: Color, modifier: Modifier = Modifier, pulsing: Boolean = true, dotSize: Dp = 8.dp) {
    val motion = rememberAmbientMotion() && pulsing
    val transition = rememberInfiniteTransition(label = "pulse-dot")
    val p = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1800, easing = LinearEasing)),
        label = "pulse-dot-phase",
    )
    Box(
        modifier = modifier
            .size(dotSize * 3f)
            .drawBehind {
                val core = dotSize.toPx() / 2f
                val t = if (motion) p.value else 0.3f
                drawCircle(color.copy(alpha = (1f - t) * 0.45f), radius = core * (1f + 1.8f * t))
                drawCircle(color, radius = core)
            },
    )
}

/** Capsule with a pulse dot and a short status sentence ("Ready · gemini-3.5-flash · 2 keys"). */
@Composable
fun StatusPill(
    text: AnnotatedString,
    accent: AipbAccent,
    modifier: Modifier = Modifier,
    pulsing: Boolean = false,
) {
    val c = Aipb.extra.accent(accent)
    Row(
        modifier = modifier
            .glassSurface(AipbShape.Pill, strong = true)
            .padding(start = 8.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        PulseDot(c, pulsing = pulsing)
        Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
fun StatusPill(text: String, accent: AipbAccent, modifier: Modifier = Modifier, pulsing: Boolean = false) {
    StatusPill(AnnotatedString(text), accent, modifier, pulsing)
}
