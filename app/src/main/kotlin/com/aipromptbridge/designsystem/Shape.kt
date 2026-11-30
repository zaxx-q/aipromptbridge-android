package com.aipromptbridge.designsystem

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/**
 * Shape language ("Signal Glass"): capsules for actions, 14dp fields, 16dp tiles and panels, 28dp for hero glass
 * (the settings hero, empty states, bottom sheets). Material slots are mapped onto the same scale.
 */
object AipbShape {
    val Pill = RoundedCornerShape(50)
    val Field = RoundedCornerShape(14.dp)
    val Tile = RoundedCornerShape(16.dp)
    val Panel = RoundedCornerShape(16.dp)
    val Glass = RoundedCornerShape(28.dp)
    val Chip = RoundedCornerShape(12.dp)
}

val AipbShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

val SheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
