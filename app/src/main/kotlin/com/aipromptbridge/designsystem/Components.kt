package com.aipromptbridge.designsystem

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.aipromptbridge.core.diff.DiffKind
import com.aipromptbridge.core.diff.DiffSegment
import com.aipromptbridge.core.profile.ProfilePickerState
import com.aipromptbridge.core.sheet.DismissReason
import com.aipromptbridge.core.sheet.SheetDismissPolicy

/*
 * Shared building blocks of the "Signal Glass" look (see Color.kt / Effects.kt). Rules kept from the original system:
 * 48dp minimum touch targets, state is never colour-only (selected / toggleable semantics), panels never nest.
 * What changed: capsules instead of 12dp rounded rects, glass instead of flat tonal fills, and the brand gradient for
 * primary actions and selected states.
 */

/** Shared body of the chips: gradient capsule when selected, tinted glass capsule otherwise. */
@Composable
private fun ChipBody(
    label: String,
    icon: ImageVector?,
    selected: Boolean,
    enabled: Boolean,
    accent: Color,
    toggle: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val x = Aipb.extra
    val cs = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    val labelColor = when {
        !enabled -> cs.onSurface.copy(alpha = 0.38f)
        selected -> x.onBrand
        else -> cs.onSurface
    }
    val iconColor = when {
        !enabled || selected -> labelColor
        accent != Color.Unspecified -> accent
        else -> cs.onSurfaceVariant
    }
    val look = if (selected) {
        Modifier.brandSurface(enabled = enabled, shape = AipbShape.Pill, glow = false)
    } else {
        Modifier.clip(AipbShape.Pill).glassSurface(AipbShape.Pill, tint = accent)
    }
    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .pressScale(source)
            .then(look)
            .clickable(interactionSource = source, indication = LocalIndication.current, enabled = enabled, onClick = onClick)
            .semantics {
                // Colour alone must not carry the state: tell TalkBack too.
                if (toggle) {
                    role = Role.Checkbox
                    toggleableState = ToggleableState(selected)
                } else {
                    this.selected = selected
                }
            }
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = iconColor, modifier = Modifier.size(20.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, color = labelColor, maxLines = 1)
    }
}

/**
 * One-tap action chip (the action bar of the edit sheet). Each action gets a stable signal hue from its icon id, so the
 * bar is colourful but consistent; the current/selected chip becomes a brand-gradient capsule.
 */
@Composable
fun ActionChip(
    label: String,
    iconId: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    /** true = this chip is an on/off switch (modifiers); false = a one-tap action that can be "current". */
    toggle: Boolean = false,
) {
    val accent = Aipb.extra.accent(AipbAccent.forKey(iconId))
    ChipBody(label, AipbIcons.byId(iconId), selected, enabled, accent, toggle, onClick, modifier)
}

/**
 * A filter chip with the same look as [ActionChip], but a plain-text label and an optional leading [icon]
 * (an [ImageVector] straight from [AipbIcons]). [selected] is announced as the selected state, for a single choice
 * among several (All / Text / Snip / Chat); set [toggle] for an independent on/off chip such as "Favorites".
 * [accent] tints the unselected chip with a signal hue.
 */
@Composable
fun ChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    toggle: Boolean = false,
    accent: AipbAccent? = null,
) {
    val tint = if (accent != null) Aipb.extra.accent(accent) else Color.Unspecified
    ChipBody(label, icon, selected, true, tint, toggle, onClick, modifier)
}

/**
 * 48dp icon button with an on/off state (brand gradient when on). [stateText] is what TalkBack reads after the label,
 * e.g. "2 on", so the state is not conveyed by colour alone.
 */
@Composable
fun ToggleIconButton(
    icon: ImageVector,
    label: String,
    checked: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    stateText: String? = null,
) {
    val x = Aipb.extra
    val cs = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    val look = if (checked) {
        Modifier.brandSurface(enabled = true, shape = CircleShape, glow = false)
    } else {
        Modifier.clip(CircleShape).glassSurface(CircleShape)
    }
    Box(
        modifier = modifier
            .size(48.dp)
            .pressScale(source)
            .then(look)
            .clickable(interactionSource = source, indication = LocalIndication.current, onClick = onClick)
            .semantics {
                contentDescription = label
                role = Role.Checkbox
                toggleableState = ToggleableState(checked)
                if (stateText != null) stateDescription = stateText
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = if (checked) x.onBrand else cs.onSurfaceVariant)
    }
}

data class ToggleOption(val label: String, val iconId: String? = null)

@Composable
private fun Segment(option: ToggleOption, selected: Boolean, onClick: () -> Unit) {
    val x = Aipb.extra
    val cs = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    val look = if (selected) {
        Modifier.brandSurface(enabled = true, shape = AipbShape.Pill, glow = false)
    } else {
        Modifier.clip(AipbShape.Pill)
    }
    val color = if (selected) x.onBrand else cs.onSurfaceVariant
    Row(
        modifier = Modifier
            .heightIn(min = 48.dp) // each segment is its own touch target
            .pressScale(source)
            .then(look)
            .clickable(interactionSource = source, indication = LocalIndication.current, onClick = onClick)
            .semantics {
                role = Role.RadioButton
                this.selected = selected
            }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        option.iconId?.let { Icon(AipbIcons.byId(it), contentDescription = null, tint = color, modifier = Modifier.size(18.dp)) }
        Text(option.label, style = MaterialTheme.typography.labelLarge, color = color, maxLines = 1)
    }
}

/** Segmented toggle (Edit | Chat, Show | Copy | Share): a glass track with a gradient capsule on the selected segment. */
@Composable
fun SegmentedToggle(
    options: List<ToggleOption>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(AipbShape.Pill)
            .glassSurface(AipbShape.Pill, strong = true)
            .padding(horizontal = 4.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEachIndexed { index, option ->
            Segment(option, selected = index == selectedIndex, onClick = { onSelect(index) })
        }
    }
}

/** Brand-gradient capsule with a glow: THE primary action of a screen or sheet. */
@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, iconId: String? = null, enabled: Boolean = true) {
    val x = Aipb.extra
    val source = remember { MutableInteractionSource() }
    val color = if (enabled) x.onBrand else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    Row(
        modifier = modifier
            .heightIn(min = 52.dp)
            .pressScale(source)
            .brandSurface(enabled = enabled)
            .clickable(
                interactionSource = source,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        iconId?.let {
            Icon(AipbIcons.byId(it), contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge, color = color, maxLines = 1)
    }
}

/** Glass capsule for secondary actions. [accent] tints the glass and the icon with a signal hue. */
@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    accent: AipbAccent? = null,
) {
    val cs = MaterialTheme.colorScheme
    val tint = if (accent != null) Aipb.extra.accent(accent) else Color.Unspecified
    val source = remember { MutableInteractionSource() }
    val color = if (enabled) cs.onSurface else cs.onSurface.copy(alpha = 0.38f)
    val iconColor = when {
        !enabled -> color
        tint != Color.Unspecified -> tint
        else -> cs.onSurfaceVariant
    }
    Row(
        modifier = modifier
            .heightIn(min = 52.dp)
            .pressScale(source)
            .clip(AipbShape.Pill)
            .glassSurface(AipbShape.Pill, strong = true, tint = tint)
            .clickable(
                interactionSource = source,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        icon?.let {
            Icon(it, contentDescription = null, tint = iconColor, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge, color = color, maxLines = 1)
    }
}

@Composable
fun TextAction(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, destructive: Boolean = false) {
    TextButton(onClick = onClick, shape = AipbShape.Pill, modifier = modifier.heightIn(min = 48.dp)) {
        Text(
            text,
            style = MaterialTheme.typography.labelLarge,
            color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            maxLines = 1,
        )
    }
}

/** Round gradient send button used inside [InstructionField]; flat and quiet while there is nothing to send. */
@Composable
private fun SendButton(onClick: () -> Unit, enabled: Boolean) {
    val x = Aipb.extra
    val source = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .size(40.dp)
            .pressScale(source)
            .brandSurface(enabled = enabled, shape = CircleShape, glow = false)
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
            AipbIcons.Send,
            contentDescription = "Send",
            tint = if (enabled) x.onBrand else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
        )
    }
}

/** Single-line instruction field with an inline send button ("Or tell it what to change…"). */
@Composable
fun InstructionField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    AipbTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        enabled = enabled,
        placeholder = { Text(placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        singleLine = true,
        shape = AipbShape.Pill,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
        keyboardActions = KeyboardActions(onSend = { if (value.isNotBlank()) onSend() }),
        trailingIcon = { SendButton(onClick = onSend, enabled = enabled && value.isNotBlank()) },
    )
}

/**
 * Glass panel for the selected-text preview and results. Panels never nest. [accent] adds a faint wash of a signal hue
 * from the top-left corner (violet for text results, cyan for snip results...).
 */
@Composable
fun Panel(modifier: Modifier = Modifier, accent: AipbAccent? = null, content: @Composable ColumnScope.() -> Unit) {
    val tint = if (accent != null) Aipb.extra.accent(accent) else Color.Unspecified
    Column(
        modifier = modifier
            .fillMaxWidth()
            .glassSurface(AipbShape.Panel, tint = tint)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

/** Result text with changes marked: insertions on a mint wash, deletions struck through in rose. */
@Composable
fun DiffText(segments: List<DiffSegment>, modifier: Modifier = Modifier) {
    val extra = Aipb.extra
    val annotated = buildAnnotatedString {
        for (segment in segments) {
            when (segment.kind) {
                DiffKind.EQUAL -> append(segment.text)
                DiffKind.INSERT -> withStyle(SpanStyle(background = extra.insertBackground, color = extra.insertText)) { append(segment.text) }
                DiffKind.DELETE -> withStyle(SpanStyle(color = extra.deleteText, textDecoration = TextDecoration.LineThrough)) { append(segment.text) }
            }
        }
    }
    Text(annotated, style = MaterialTheme.typography.bodyLarge, modifier = modifier)
}

/** Loading placeholder: three lines with a violet shimmer sweeping across them (static when animations are off). */
@Composable
fun SkeletonLines(modifier: Modifier = Modifier) {
    val x = Aipb.extra
    val motion = rememberAmbientMotion()
    val transition = rememberInfiniteTransition(label = "skeleton")
    val sweep = transition.animateFloat(
        initialValue = -0.5f,
        targetValue = 1.5f,
        animationSpec = infiniteRepeatable(tween(1500, easing = LinearEasing)),
        label = "skeleton-sweep",
    )
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf(1f, 0.92f, 0.6f).forEach { fraction ->
            Box(
                Modifier
                    .fillMaxWidth(fraction)
                    .height(14.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(x.hairline)
                    .drawBehind {
                        val center = size.width * (if (motion) sweep.value else 0.5f)
                        drawRect(
                            Brush.horizontalGradient(
                                listOf(x.violet.copy(alpha = 0f), x.violet.copy(alpha = 0.38f), x.violet.copy(alpha = 0f)),
                                startX = center - size.width * 0.35f,
                                endX = center + size.width * 0.35f,
                            ),
                        )
                    },
            )
        }
    }
}

/**
 * Small capsule showing the connection profile the next request will use; model ids are measurements, hence monospace.
 * With [onClick] it is a control (see [ProfilePickerChip]): a chevron says so and the touch target grows to 48dp.
 */
@Composable
fun ProfileChip(text: String, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val source = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .heightIn(min = if (onClick == null) 40.dp else 48.dp)
            .pressScale(source)
            .clip(AipbShape.Pill)
            .glassSurface(AipbShape.Pill, strong = true)
            .then(
                if (onClick == null) {
                    Modifier
                } else {
                    Modifier
                        .clickable(
                            interactionSource = source,
                            indication = LocalIndication.current,
                            role = Role.Button,
                            onClick = onClick,
                        )
                        .semantics { contentDescription = "Connection profile $text. Change it for this request." }
                },
            )
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        PulseDot(Aipb.extra.accent(AipbAccent.Blue), pulsing = false, dotSize = 6.dp)
        Text(
            text,
            style = AipbMono,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (onClick != null) {
            Icon(
                AipbIcons.ExpandMore,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/**
 * The profile chip as a picker: tap to choose a profile for THIS popup only ("Default" = the active one). The menu rows show
 * what the desktop tooltip showed (provider, model, parameters). Not a control (plain chip) when there is nothing to choose
 * between or while [enabled] is false (a request is running, so changing it would mislabel that request).
 */
@Composable
fun ProfilePickerChip(
    state: ProfilePickerState,
    onSelect: (String?) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        ProfileChip(
            text = state.label,
            modifier = Modifier.fillMaxWidth(),
            onClick = if (state.canChoose && enabled) ({ open = true }) else null,
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            state.choices.forEach { choice ->
                val chosen = choice.name == state.selected
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(choice.title, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                choice.detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    trailingIcon = if (chosen) ({ Icon(AipbIcons.Check, contentDescription = "Selected") }) else null,
                    onClick = {
                        open = false
                        onSelect(choice.name)
                    },
                    modifier = Modifier.semantics { selected = chosen },
                )
            }
        }
    }
}

/**
 * Floating action capsule: brand gradient, glow and a travelling glint. [text] is always shown (an extended FAB),
 * so there is no icon-only target to describe.
 */
@Composable
fun AipbExtendedFab(text: String, icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val x = Aipb.extra
    val source = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .heightIn(min = 56.dp)
            .pressScale(source)
            .brandSurface(enabled = true)
            .clickable(interactionSource = source, indication = LocalIndication.current, role = Role.Button, onClick = onClick)
            .glintRing(cornerRadius = 28.dp)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, contentDescription = null, tint = x.onBrand, modifier = Modifier.size(22.dp))
        Text(text, style = MaterialTheme.typography.labelLarge, color = x.onBrand, maxLines = 1)
    }
}

/**
 * Standard bottom sheet used by TextEdit and Snip: 28dp top corners, an opaque dark surface (text contrast does not
 * depend on what is behind it) with a faint aurora at the top and a bright rim line, themed scrim, IME + nav bar aware.
 *
 * Everything painted ON the sheet (aurora, rim, grab handle) lives inside the sheet's own column, for two reasons that
 * both showed up as visible glitches:
 *  - The `modifier` handed to [ModalBottomSheet] is applied BEFORE Material moves the sheet into place. A border passed
 *    there is therefore drawn on an un-moved copy that starts at the top of the screen, and the bottom edge of that copy is
 *    a faint line across the screen at y = the sheet's height (by the handle for a half-height sheet, elsewhere otherwise).
 *  - Material's own handle is a separate 48dp strip above the content, so the aurora could not run behind it and the strip
 *    showed as a thick dark band around the handle. [SheetGrabber] is part of the same column instead.
 *
 * Accidental dismissal: a swipe down, a tap on the scrim and the back gesture all end as a request for the sheet to settle
 * Hidden. While the content reports something at stake ([ReportToDismissGuard]: a request in flight, unsent text) that
 * request is vetoed and a confirmation is shown instead. The sheet's own close button calls [onDismiss] directly: it is
 * deliberate, so it is not asked about. Nothing at stake: all three close as before.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AipbBottomSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val guard = remember { DismissGuard() }
    var confirming by remember { mutableStateOf<DismissReason?>(null) }
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    // Closing that does not come from a gesture on the sheet (the handle's "dismiss" action, for screen readers) is asked
    // about exactly like swipe, scrim and back.
    val requestClose: () -> Unit = { guard.reason?.let { confirming = it } ?: currentOnDismiss() }

    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target ->
            val reason = guard.reason
            if (target == SheetValue.Hidden && reason != null) {
                confirming = reason
                false // the veto: the sheet springs back
            } else {
                true
            }
        },
    )
    val x = Aipb.extra
    val cs = MaterialTheme.colorScheme
    ModalBottomSheet(
        // Reached only when the veto above did not apply; guarded again so a changed Material behaviour cannot bypass it.
        onDismissRequest = requestClose,
        // No `modifier` on purpose (see above) and no Material handle: SheetGrabber is the first child of the column below.
        sheetState = sheetState,
        shape = SheetShape,
        containerColor = cs.surfaceContainerLowest,
        contentColor = cs.onSurface,
        scrimColor = x.scrim,
        dragHandle = null,
    ) {
        CompositionLocalProvider(LocalDismissGuard provides guard) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .drawBehind {
                        drawRect(
                            Brush.radialGradient(
                                listOf(x.auroraA, x.auroraA.copy(alpha = 0f)),
                                center = Offset(size.width * 0.15f, 0f),
                                radius = size.width * 0.8f,
                            ),
                        )
                        drawRect(
                            Brush.radialGradient(
                                listOf(x.auroraB, x.auroraB.copy(alpha = 0f)),
                                center = Offset(size.width * 0.95f, 0f),
                                radius = size.width * 0.6f,
                            ),
                        )
                    }
                    .sheetRim(x.rimLight, x.glassEdge, x.hairline)
                    .navigationBarsPadding()
                    .imePadding(),
            ) {
                SheetGrabber(onClose = requestClose)
                content()
            }
        }
    }

    confirming?.let { reason ->
        val copy = SheetDismissPolicy.confirmation(reason)
        ConfirmDialog(
            title = copy.title,
            message = copy.message,
            confirmLabel = copy.confirmLabel,
            onConfirm = {
                confirming = null
                currentOnDismiss()
            },
            onDismiss = { confirming = null },
        )
    }
}

/** Height of the strip that holds the handle. The pill is 4dp tall; Material's own strip was 48dp. */
private val GrabberZone = 32.dp

/**
 * The pill that says "this sheet can be dragged". The whole sheet is draggable anyway, so this is only the sign, plus the
 * "dismiss" action Material's handle offered to screen readers (it goes through [AipbBottomSheet]'s guard via [onClose]).
 * Same colour and size as Material's, so the look is unchanged; only the band around it is gone.
 */
@Composable
private fun SheetGrabber(onClose: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(GrabberZone)
            .semantics(mergeDescendants = true) {
                contentDescription = "Drag handle"
                dismiss("Close") {
                    onClose()
                    true
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(width = 32.dp, height = 4.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.onSurfaceVariant),
        )
    }
}

/**
 * The sheet's 1dp rim: brightest along the top edge, fading down the sides. Drawn from INSIDE the sheet because a `border`
 * on the sheet's own modifier lands on an un-moved copy (see [AipbBottomSheet]). The outline is made taller than the
 * column and the sheet's shape clips the excess, so the rim has a top and two sides but no line along the bottom of the
 * content (the column ends above the navigation-bar padding that Material adds around it).
 */
private fun Modifier.sheetRim(top: Color, middle: Color, bottom: Color): Modifier = drawWithCache {
    val width = 1.dp.toPx()
    val overshoot = 96.dp.toPx()
    // A stroke is centred on its path: pull the path in by half the width so the whole 1dp stays inside the sheet.
    val outline = SheetShape.createOutline(
        Size(size.width - width, size.height + overshoot - width),
        layoutDirection,
        this,
    )
    val brush = Brush.verticalGradient(0f to top, 0.12f to middle, 1f to bottom, startY = 0f, endY = size.height)
    onDrawBehind {
        translate(left = width / 2f, top = width / 2f) {
            drawOutline(outline, brush = brush, style = Stroke(width = width))
        }
    }
}
