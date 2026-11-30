package com.aipromptbridge.designsystem

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/*
 * "Signal Glass" tokens. Dark ("night circuit") is the hero theme: a near-black blue canvas with blue-white glass layers
 * at 1-6 % alpha, soft gradient headings and a luminous rim. Light ("daylight") keeps the same structure on a pale
 * lavender canvas so the app still follows the system setting.
 *
 * On top of the calm base there is a small set of SIGNAL HUES. Each one has a job, so colour carries meaning
 * instead of decoration:
 *   violet = text editing / brand      cyan  = snip / screen capture      mint  = chat, success, modifiers
 *   amber  = keys, history, favourites rose  = destructive / errors        blue  = system / connection
 * The brand gradient (violet -> blue) is reserved for primary actions and the on-state of switches.
 *
 * Every text/background pair below is verified by tools/contrast_audit.py (WCAG AA).
 * Keep one `Color(0x...)` per line: the audit script parses this file.
 */

internal val LightColors = lightColorScheme(
    primary = Color(0xFF5A3FE6),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE6E0FF),
    onPrimaryContainer = Color(0xFF1A0A66),
    secondary = Color(0xFF087493),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD3F1FB),
    onSecondaryContainer = Color(0xFF03303F),
    tertiary = Color(0xFF0E7A55),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFCFF6E3),
    onTertiaryContainer = Color(0xFF03291C),
    background = Color(0xFFF2F4FF),
    onBackground = Color(0xFF0E1330),
    surface = Color(0xFFF2F4FF),
    onSurface = Color(0xFF0E1330),
    onSurfaceVariant = Color(0xFF475070),
    surfaceContainerLowest = Color(0xFFFBFBFF), // bottom-sheet surface
    surfaceContainerLow = Color(0xFFF7F8FF),
    surfaceContainer = Color(0xFFEDF0FF),       // chips, panels
    surfaceContainerHigh = Color(0xFFE4E8FD),
    surfaceContainerHighest = Color(0xFFDAE0FA),
    outline = Color(0xFF7A84A6),
    outlineVariant = Color(0xFFD5DAF0),
    error = Color(0xFFC2214B),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDDE4),
    onErrorContainer = Color(0xFF52001A),
    inverseSurface = Color(0xFF1B2040),
    inverseOnSurface = Color(0xFFEEF0FF),
    inversePrimary = Color(0xFFAFA9FF),
    surfaceTint = Color(0xFF5A3FE6),
)

internal val DarkColors = darkColorScheme(
    primary = Color(0xFFAFA9FF),
    onPrimary = Color(0xFF0B0A26),
    primaryContainer = Color(0xFF2B2477),
    onPrimaryContainer = Color(0xFFE4E1FF),
    secondary = Color(0xFF7FD8F2),
    onSecondary = Color(0xFF04141B),
    secondaryContainer = Color(0xFF0F2C39),
    onSecondaryContainer = Color(0xFFD2F4FF),
    tertiary = Color(0xFF5BE3AE),
    onTertiary = Color(0xFF03150E),
    tertiaryContainer = Color(0xFF0C2E24),
    onTertiaryContainer = Color(0xFFCFFBE8),
    background = Color(0xFF05060F),
    onBackground = Color(0xFFE7EEFB),
    surface = Color(0xFF05060F),
    onSurface = Color(0xFFE7EEFB),
    onSurfaceVariant = Color(0xFF9DA7BA),
    surfaceContainerLowest = Color(0xFF090A16), // bottom-sheet surface
    surfaceContainerLow = Color(0xFF0B0D19),
    surfaceContainer = Color(0xFF10121D),       // chips, panels
    surfaceContainerHigh = Color(0xFF171A2A),
    surfaceContainerHighest = Color(0xFF1E2236),
    outline = Color(0xFF7B84A0),
    outlineVariant = Color(0xFF1B1E2A),
    error = Color(0xFFFF8DA5),
    onError = Color(0xFF3A0714),
    errorContainer = Color(0xFF4A1426),
    onErrorContainer = Color(0xFFFFD9E0),
    inverseSurface = Color(0xFFE7EEFB),
    inverseOnSurface = Color(0xFF0E1330),
    inversePrimary = Color(0xFF5A3FE6),
    surfaceTint = Color(0xFFAFA9FF),
)

/**
 * Semantic colours that Material's ColorScheme has no slot for: diff marks, success/warning, the six signal hues,
 * glass layers, gradient-heading stops, the brand gradient, aurora blobs and construction-lattice lines.
 */
@Immutable
data class AipbExtraColors(
    val isDark: Boolean,
    // diff / status
    val insertBackground: Color,
    val insertText: Color,
    val deleteText: Color,
    val success: Color,
    val warning: Color,
    val scrim: Color,
    // signal hues (all readable as text on the page background)
    val violet: Color,
    val cyan: Color,
    val mint: Color,
    val amber: Color,
    val rose: Color,
    val blue: Color,
    // glass layers
    val glassFill: Color,
    val glassTop: Color,
    val glassStrong: Color,
    val glassEdge: Color,
    val rimLight: Color,
    val hairline: Color,
    // gradient headings
    val headingTop: Color,
    val headingBottom: Color,
    val headingGlow: Color,
    // brand gradient (primary actions, switch on-state)
    val brandStart: Color,
    val brandEnd: Color,
    val onBrand: Color,
    val brandGlow: Color,
    val glint: Color,
    // ambient aurora + construction lattice
    val auroraA: Color,
    val auroraB: Color,
    val auroraC: Color,
    val lattice: Color,
)

internal val LightExtraColors = AipbExtraColors(
    isDark = false,
    insertBackground = Color(0xFFB7F0D3), // mint wash
    insertText = Color(0xFF07382A),
    deleteText = Color(0xFFB3123F),       // rose, struck through
    success = Color(0xFF0E7A55),
    warning = Color(0xFF8A5A00),
    scrim = Color(0x6B0E1330),
    violet = Color(0xFF5A3FE6),
    cyan = Color(0xFF087493),
    mint = Color(0xFF0E7A55),
    amber = Color(0xFF8A5A00),
    rose = Color(0xFFC2214B),
    blue = Color(0xFF2457D6),
    glassFill = Color(0x9EFFFFFF),
    glassTop = Color(0xE6FFFFFF),
    glassStrong = Color(0xCCFFFFFF),
    glassEdge = Color(0x1F3C4A9A),
    rimLight = Color(0xFFFFFFFF),
    hairline = Color(0x243C4A9A),
    headingTop = Color(0xFF1B2570),
    headingBottom = Color(0xFF5A3FE6),
    headingGlow = Color(0x1A5A3FE6),
    brandStart = Color(0xFF6B3DF5),
    brandEnd = Color(0xFF4263F0),
    onBrand = Color(0xFFFFFFFF),
    brandGlow = Color(0x596B3DF5),
    glint = Color(0xFFC2CCFF),
    auroraA = Color(0x4D8F7BFF),
    auroraB = Color(0x425ED3F3),
    auroraC = Color(0x3DFFA6C9),
    lattice = Color(0x173C4A9A),
)

internal val DarkExtraColors = AipbExtraColors(
    isDark = true,
    insertBackground = Color(0x385BE3AE), // mint at 22 %
    insertText = Color(0xFFD6FFEE),
    deleteText = Color(0xFFFF9DB1),
    success = Color(0xFF5BE3AE),
    warning = Color(0xFFFFC766),
    scrim = Color(0x9E000000),
    violet = Color(0xFFA99BFF),
    cyan = Color(0xFF56D9F2),
    mint = Color(0xFF5BE3AE),
    amber = Color(0xFFFFC766),
    rose = Color(0xFFFF8DA5),
    blue = Color(0xFF86AFFF),
    glassFill = Color(0x0BBAD6F7),
    glassTop = Color(0x12A8D8F5),
    glassStrong = Color(0x13BAD6F7),
    glassEdge = Color(0x1ABACFF7),
    rimLight = Color(0x38D8ECF8),
    hairline = Color(0x1FBACFF7),
    headingTop = Color(0xFFD8ECF8),
    headingBottom = Color(0xFF98C0EF),
    headingGlow = Color(0x3DAECFF2),
    brandStart = Color(0xFF6B3DF5),
    brandEnd = Color(0xFF4263F0),
    onBrand = Color(0xFFFFFFFF),
    brandGlow = Color(0x8C6B3DF5),
    glint = Color(0xFFC2CCFF),
    auroraA = Color(0x4D6B3DF5),
    auroraB = Color(0x2B1FB7E8),
    auroraC = Color(0x1AFF5C9A),
    lattice = Color(0x12BACFF7),
)

/**
 * The six signal hues. Each has a meaning (see the file header); use [accent] to resolve one to a colour in the
 * current theme and [forKey] to give a data-driven item (an action, a key, a profile) a stable hue.
 */
enum class AipbAccent {
    Violet, Cyan, Mint, Amber, Rose, Blue;

    companion object {
        /** Stable hue for an arbitrary key (action id, icon id...). Same key -> same hue on every launch. */
        fun forKey(key: String): AipbAccent {
            val all = entries
            return all[(key.hashCode() and Int.MAX_VALUE) % all.size]
        }
    }
}

/** Resolve a signal hue against the current theme. */
fun AipbExtraColors.accent(accent: AipbAccent): Color = when (accent) {
    AipbAccent.Violet -> violet
    AipbAccent.Cyan -> cyan
    AipbAccent.Mint -> mint
    AipbAccent.Amber -> amber
    AipbAccent.Rose -> rose
    AipbAccent.Blue -> blue
}
