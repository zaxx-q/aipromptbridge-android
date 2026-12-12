package com.aipromptbridge.feature.common

import android.app.Activity
import androidx.core.view.WindowCompat

/**
 * Status and navigation bar icon colours for a full-screen Compose Activity. `enableEdgeToEdge()` picks them from the
 * SYSTEM theme, so a forced Light or Dark choice in Settings has to override that: dark theme means light icons.
 * Call it from a `SideEffect` so it follows the theme as it changes.
 */
fun Activity.applySystemBarIcons(dark: Boolean) {
    val controller = WindowCompat.getInsetsController(window, window.decorView)
    controller.isAppearanceLightStatusBars = !dark
    controller.isAppearanceLightNavigationBars = !dark
}
