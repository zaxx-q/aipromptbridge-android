package com.aipromptbridge.designsystem

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * Text field of the app: an [OutlinedTextField] with a glass container, the accessible `outline` border (3:1 against the
 * page), a violet focus border and brand-coloured cursor. Same parameters as the Material one so call sites read the same.
 */
@Composable
fun AipbTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle = LocalTextStyle.current,
    label: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null,
    isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    shape: Shape = AipbShape.Field,
) {
    val cs = MaterialTheme.colorScheme
    val x = Aipb.extra
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        enabled = enabled,
        readOnly = readOnly,
        textStyle = textStyle,
        label = label,
        placeholder = placeholder,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        supportingText = supportingText,
        isError = isError,
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        singleLine = singleLine,
        maxLines = maxLines,
        minLines = minLines,
        shape = shape,
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = cs.onSurface,
            unfocusedTextColor = cs.onSurface,
            errorTextColor = cs.onSurface,
            focusedContainerColor = x.glassStrong,
            unfocusedContainerColor = x.glassFill,
            errorContainerColor = x.glassFill,
            disabledContainerColor = x.glassFill,
            cursorColor = cs.primary,
            errorCursorColor = cs.error,
            focusedBorderColor = cs.primary,
            unfocusedBorderColor = cs.outline,
            errorBorderColor = cs.error,
            focusedLabelColor = cs.primary,
            unfocusedLabelColor = cs.onSurfaceVariant,
            errorLabelColor = cs.error,
            focusedPlaceholderColor = cs.onSurfaceVariant,
            unfocusedPlaceholderColor = cs.onSurfaceVariant,
            focusedSupportingTextColor = cs.onSurfaceVariant,
            unfocusedSupportingTextColor = cs.onSurfaceVariant,
            errorSupportingTextColor = cs.error,
        ),
    )
}

/**
 * Gradient switch. With [onCheckedChange] it is interactive (48dp target, "switch" role); with null it is purely
 * visual, for rows where the whole row is the toggle target (see SwitchRow).
 */
@Composable
fun AipbSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val x = Aipb.extra
    val cs = MaterialTheme.colorScheme
    val progress by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "switch",
    )
    val interactive = if (onCheckedChange != null) {
        Modifier
            .minimumInteractiveComponentSize()
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
    } else {
        Modifier
    }
    val glow = if (checked && enabled) {
        Modifier.softGlow(x.brandGlow, radius = 10.dp, cornerRadius = 16.dp, yOffset = 3.dp)
    } else {
        Modifier
    }
    Box(
        modifier = modifier
            .then(interactive)
            .graphicsLayer { alpha = if (enabled) 1f else 0.38f }
            .size(width = 52.dp, height = 32.dp)
            .then(glow)
            .drawBehind {
                val corner = CornerRadius(size.height / 2f)
                drawRoundRect(x.glassStrong, cornerRadius = corner)
                drawRoundRect(Brush.horizontalGradient(listOf(x.brandStart, x.brandEnd)), cornerRadius = corner, alpha = progress)
                val stroke = 1.5.dp.toPx()
                drawRoundRect(
                    color = cs.outline,
                    topLeft = Offset(stroke / 2f, stroke / 2f),
                    size = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke),
                    cornerRadius = CornerRadius((size.height - stroke) / 2f),
                    style = Stroke(stroke),
                    alpha = 1f - progress,
                )
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .offset { IntOffset((4.dp.toPx() + 20.dp.toPx() * progress).roundToInt(), 0) }
                .size(24.dp)
                .graphicsLayer {
                    val scale = 0.67f + 0.33f * progress
                    scaleX = scale
                    scaleY = scale
                }
                .drawBehind { drawCircle(lerp(cs.onSurfaceVariant, Color.White, progress)) },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                AipbIcons.Check,
                contentDescription = null,
                tint = x.brandEnd,
                modifier = Modifier
                    .size(14.dp)
                    .graphicsLayer { alpha = progress },
            )
        }
    }
}
