package com.aipromptbridge.feature.history

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aipromptbridge.AipbApp
import com.aipromptbridge.designsystem.AipbTheme
import com.aipromptbridge.feature.history.xml.HistoryDetailActivity
import com.aipromptbridge.feature.settings.resolveDarkTheme

/**
 * The History list (Compose). Opened from Settings with an explicit Intent; a tap on a row opens
 * [HistoryDetailActivity] with an explicit Intent that carries a [HistoryDetailArgs] Parcelable.
 */
class HistoryActivity : ComponentActivity() {

    private val viewModel: HistoryListViewModel by viewModels {
        HistoryListViewModelFactory((application as AipbApp).container)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as AipbApp).container
        setContent {
            val settings by container.settingsStore.settings.collectAsStateWithLifecycle()
            val dark = resolveDarkTheme(settings.themeMode)
            // enableEdgeToEdge() picks icon colours from the SYSTEM theme; a forced Light/Dark choice must override it.
            SideEffect { applySystemBarIcons(dark) }
            AipbTheme(darkTheme = dark) {
                HistoryScreen(
                    container = container,
                    viewModel = viewModel,
                    onBack = { finish() },
                    onOpen = { row -> openDetail(row) },
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.reload() // a chat may have been saved while this screen was in the background
    }

    /** The ONE place the list knows the detail screen is XML. Swap the target here when it becomes a Composable. */
    private fun openDetail(row: HistoryRowUi) {
        val args = HistoryDetailArgs(itemId = row.id, kind = row.kind, title = row.title)
        startActivity(args.toIntent(this, HistoryDetailActivity::class.java))
    }

    private fun applySystemBarIcons(dark: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = !dark
        controller.isAppearanceLightNavigationBars = !dark
    }
}
