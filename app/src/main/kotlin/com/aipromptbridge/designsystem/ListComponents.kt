package com.aipromptbridge.designsystem

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp

/*
 * Building blocks for list-style screens (Settings, key lists, action lists).
 * "Signal Glass": every row is its own glass tile (16dp corners, 8dp apart, 16dp from the screen edge) with a tinted
 * icon chip; groups are introduced by a ruled, sentence-case eyebrow. Tiles never contain tiles. 48dp minimum touch
 * targets, monospace only for ids and measurements.
 */

/** Top bar: optional glass back button, a gradient title, optional trailing actions. No avatar (the app has no accounts). */
@Composable
fun AipbTopBar(
    title: String,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            GlassIconButton(AipbIcons.Back, contentDescription = "Back", onClick = onBack)
            Spacer(Modifier.width(8.dp))
        } else {
            Spacer(Modifier.width(4.dp))
        }
        AipbTitle(
            title,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier
                .weight(1f)
                .semantics { heading() },
        )
        actions()
    }
}

/**
 * Group label: a small [accent] dot, a sentence-case label and a rule that fades out to the right
 * ("Connection ————"). Marked as a heading for TalkBack navigation.
 */
@Composable
fun SectionHeader(
    text: String,
    modifier: Modifier = Modifier,
    trailing: String? = null,
    accent: AipbAccent = AipbAccent.Violet,
) {
    val c = Aipb.extra.accent(accent)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier
                .size(6.dp)
                .background(c, AipbShape.Pill),
        )
        Text(
            text,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { heading() },
        )
        Box(
            Modifier
                .weight(1f)
                .height(1.dp)
                .background(Brush.horizontalGradient(listOf(c.copy(alpha = 0.45f), c.copy(alpha = 0f)))),
        )
        if (trailing != null) {
            Text(trailing, style = AipbMono, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Space between two tiles (rows are separate glass tiles now, so there is no line to draw). */
@Composable
fun RowDivider(modifier: Modifier = Modifier) {
    Spacer(modifier.height(8.dp))
}

/** "Some text · model-id" with only the id in monospace. */
fun subtitleWithMono(text: String, mono: String): AnnotatedString = buildAnnotatedString {
    append(text)
    append(" · ")
    withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(mono) }
}

/**
 * The glass tile every list row is built on. With [onClick] the whole tile is a button with press feedback.
 * [accent] adds a faint wash of a signal hue from the top-left corner.
 */
@Composable
fun GlassRow(
    modifier: Modifier = Modifier,
    accent: AipbAccent? = null,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
    onClickLabel: String? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val tint = if (accent != null) Aipb.extra.accent(accent) else Color.Unspecified
    val source = remember { MutableInteractionSource() }
    val shape = AipbShape.Tile
    val base = modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp)
    val tile = if (onClick != null) {
        base
            .pressScale(source, pressedScale = 0.985f)
            .clip(shape)
            .glassSurface(shape, tint = tint)
            .clickable(
                interactionSource = source,
                indication = LocalIndication.current,
                onClickLabel = onClickLabel,
                role = Role.Button,
                onClick = onClick,
            )
    } else {
        base.glassSurface(shape, tint = tint)
    }
    Row(
        modifier = tile
            .heightIn(min = 64.dp)
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        content = content,
    )
}

/**
 * One settings row: optional leading icon chip, title, optional subtitle and a trailing slot.
 * With [onClick] the whole row is a button (and shows a chevron unless [trailing] is given).
 * [accent] picks the hue of the icon chip (Violet when not given).
 */
@Composable
fun SettingsRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: AnnotatedString? = null,
    subtitleIsError: Boolean = false,
    icon: ImageVector? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    accent: AipbAccent? = null,
) {
    GlassRow(modifier = modifier, accent = accent, onClick = onClick) {
        if (icon != null) IconChip(icon, accent ?: AipbAccent.Violet)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (subtitleIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (trailing != null) {
            trailing()
        } else if (onClick != null) {
            Icon(AipbIcons.Chevron, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Convenience overload for plain-string subtitles. */
@Composable
fun SettingsRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String?,
    subtitleIsError: Boolean = false,
    icon: ImageVector? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    accent: AipbAccent? = null,
) {
    SettingsRow(
        title = title,
        modifier = modifier,
        subtitle = subtitle?.let { AnnotatedString(it) },
        subtitleIsError = subtitleIsError,
        icon = icon,
        onClick = onClick,
        trailing = trailing,
        accent = accent,
    )
}

/**
 * Row with a switch. The WHOLE tile is the toggle target (48dp+ and one TalkBack element with a "switch" role); the
 * switch itself is purely visual. When on, the tile picks up a wash of its [accent] hue and the switch glows.
 */
@Composable
fun SwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    accent: AipbAccent? = null,
) {
    val tint = if (accent != null && checked) Aipb.extra.accent(accent) else Color.Unspecified
    val source = remember { MutableInteractionSource() }
    val shape = AipbShape.Tile
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .pressScale(source, pressedScale = 0.985f)
            .clip(shape)
            .glassSurface(shape, tint = tint)
            .toggleable(
                value = checked,
                interactionSource = source,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .heightIn(min = 64.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (icon != null) IconChip(icon, accent ?: AipbAccent.Violet)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        AipbSwitch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

/** Right-aligned current value ("System default") for rows that open a choice dialog. */
@Composable
fun RowValue(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
        Icon(AipbIcons.Chevron, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Rim for dialogs: the same bright-top glass edge as the other surfaces. */
@Composable
internal fun dialogRim(): Modifier {
    val x = Aipb.extra
    return Modifier.border(
        width = 1.dp,
        brush = Brush.verticalGradient(0f to x.rimLight, 0.3f to x.glassEdge, 1f to x.hairline),
        shape = AipbShape.Glass,
    )
}

/** Single-choice dialog with radio rows (each row is a 56dp radio target). */
@Composable
fun <T> ChoiceDialog(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = dialogRim(),
        title = { AipbTitle(title, maxLines = 3) },
        text = {
            Column {
                for ((value, label) in options) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(selected = value == selected, role = Role.RadioButton, onClick = { onSelect(value) })
                            .heightIn(min = 56.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        RadioButton(selected = value == selected, onClick = null)
                        Text(label, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = { TextAction("Cancel", onClick = onDismiss) },
        shape = AipbShape.Glass,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
    )
}

/** Yes/no confirmation for destructive actions. */
@Composable
fun ConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = dialogRim(),
        title = { AipbTitle(title, maxLines = 3) },
        text = { Text(message, style = MaterialTheme.typography.bodyLarge) },
        confirmButton = { TextAction(confirmLabel, onClick = onConfirm, destructive = true) },
        dismissButton = { TextAction("Cancel", onClick = onDismiss) },
        shape = AipbShape.Glass,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
    )
}

/**
 * Field-looking button that opens a dropdown menu (a stable, simple alternative to ExposedDropdownMenuBox).
 * [options] are display strings; [onSelect] receives the chosen index.
 */
@Composable
fun DropdownField(
    label: String,
    valueText: String,
    options: List<String>,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val x = Aipb.extra
    var expanded by remember { mutableStateOf(false) }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
        Box {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(AipbShape.Field)
                    .background(x.glassFill, AipbShape.Field)
                    .border(1.dp, cs.outline, AipbShape.Field)
                    .clickable(role = Role.DropdownList, onClick = { expanded = true })
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    valueText,
                    style = MaterialTheme.typography.bodyLarge,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(AipbIcons.ExpandMore, contentDescription = null, tint = cs.onSurfaceVariant)
            }
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                shape = AipbShape.Tile,
                containerColor = cs.surfaceContainerHigh,
            ) {
                options.forEachIndexed { index, option ->
                    DropdownMenuItem(
                        text = { Text(option, style = MaterialTheme.typography.bodyLarge) },
                        onClick = {
                            expanded = false
                            onSelect(index)
                        },
                    )
                }
            }
        }
    }
}

/** Pill badge for small status words next to titles ("Edited", "Custom", "Active"). [accent] = violet highlight. */
@Composable
fun StatusLabel(text: String, modifier: Modifier = Modifier, accent: Boolean = false) {
    val cs = MaterialTheme.colorScheme
    val c = if (accent) cs.primary else cs.onSurfaceVariant
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = c,
        maxLines = 1,
        modifier = modifier
            .clip(AipbShape.Pill)
            .background(c.copy(alpha = if (accent) 0.16f else 0.10f), AipbShape.Pill)
            .border(1.dp, c.copy(alpha = if (accent) 0.40f else 0.25f), AipbShape.Pill)
            .padding(horizontal = 10.dp, vertical = 2.dp),
    )
}
