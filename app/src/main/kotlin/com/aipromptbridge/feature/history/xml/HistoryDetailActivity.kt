package com.aipromptbridge.feature.history.xml

import android.app.AlertDialog
import android.os.Bundle
import android.widget.CompoundButton
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.aipromptbridge.AipbApp
import com.aipromptbridge.R
import com.aipromptbridge.core.history.HistoryKind
import com.aipromptbridge.core.settings.ThemeMode
import com.aipromptbridge.databinding.HistoryDetailActivityBinding
import com.aipromptbridge.feature.common.copyToClipboard
import com.aipromptbridge.feature.common.shareText
import com.aipromptbridge.feature.history.HistoryDetailArgs
import com.aipromptbridge.feature.history.HistoryDetailEffect
import com.aipromptbridge.feature.history.HistoryDetailUiState
import com.aipromptbridge.feature.history.HistoryDetailViewModel
import com.aipromptbridge.feature.history.HistoryDetailViewModelFactory
import kotlinx.coroutines.launch

// XML + View Binding screen kept only for the study-club checklist; to remove it see "XML screen -> Compose migration" in docs/DEVELOPMENT.md.
class HistoryDetailActivity : ComponentActivity() {

    private val viewModel: HistoryDetailViewModel by viewModels {
        HistoryDetailViewModelFactory(
            (application as AipbApp).container,
            requireNotNull(HistoryDetailArgs.from(intent)) { "HistoryDetailActivity needs HistoryDetailArgs in its Intent" },
        )
    }

    private lateinit var binding: HistoryDetailActivityBinding
    private var deleteDialog: AlertDialog? = null

    /** A named listener (not a lambda) so [setFavoriteSilently] can detach and re-attach the very same one. */
    private val onFavoriteToggled = CompoundButton.OnCheckedChangeListener { _, checked ->
        viewModel.onFavoriteChanged(checked)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        applyThemeChoice() // before the window is built
        super.onCreate(savedInstanceState)
        if (HistoryDetailArgs.from(intent) == null) {
            finish() // not exported, so only a bug can get here
            return
        }
        binding = HistoryDetailActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
        bindListeners()
        observeViewModel()
    }

    override fun onDestroy() {
        deleteDialog?.dismiss() // a dialog still open here would leak its window
        super.onDestroy()
    }

    /** "System" keeps the manifest theme (it follows the device); Light and Dark force the matching theme. */
    private fun applyThemeChoice() {
        when ((application as AipbApp).container.settingsStore.current.themeMode) {
            ThemeMode.LIGHT -> setTheme(R.style.Theme_Aipb_HistoryDetail_Light)
            ThemeMode.DARK -> setTheme(R.style.Theme_Aipb_HistoryDetail_Dark)
            ThemeMode.SYSTEM -> Unit
        }
    }

    private fun bindListeners() = with(binding) {
        historyDetailBack.setOnClickListener { finish() }
        historyDetailFavorite.setOnCheckedChangeListener(onFavoriteToggled)
        historyDetailCopy.setOnClickListener { viewModel.onCopyClicked() }
        historyDetailShare.setOnClickListener { viewModel.onShareClicked() }
        historyDetailDelete.setOnClickListener { viewModel.onDeleteClicked() }
    }

    private fun observeViewModel() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.state.collect { render(it) } }
                launch { viewModel.effects.collect { perform(it) } }
            }
        }
    }

    private fun render(state: HistoryDetailUiState) = with(binding) {
        historyDetailIcon.setImageResource(iconFor(state.kind))
        historyDetailTitle.text = state.title
        historyDetailTool.text = state.toolLabel
        historyDetailDate.text = state.dateText
        historyDetailInput.text = state.input
        historyDetailOutput.text = state.output
        setFavoriteSilently(state.isFavorite)
        listOf(historyDetailFavorite, historyDetailCopy, historyDetailShare, historyDetailDelete)
            .forEach { it.isEnabled = state.loaded }
        showDeleteDialog(state.confirmingDelete)
    }

    private fun perform(effect: HistoryDetailEffect) {
        when (effect) {
            is HistoryDetailEffect.Copy -> copyToClipboard(effect.text)
            is HistoryDetailEffect.Share -> shareText(effect.text)
            HistoryDetailEffect.Close -> finish()
            HistoryDetailEffect.Gone -> {
                Toast.makeText(this, R.string.history_detail_gone, Toast.LENGTH_SHORT).show()
                finish()
            }
        }
    }

    /** Sets the checkbox from state without firing the listener, so drawing the state never reads as a tap. */
    private fun setFavoriteSilently(favorite: Boolean) = with(binding.historyDetailFavorite) {
        if (isChecked == favorite) return@with
        setOnCheckedChangeListener(null)
        isChecked = favorite
        setOnCheckedChangeListener(onFavoriteToggled)
    }

    private fun showDeleteDialog(show: Boolean) {
        if (!show) {
            deleteDialog?.dismiss()
            return
        }
        if (deleteDialog?.isShowing == true) return
        deleteDialog = AlertDialog.Builder(this)
            .setTitle(R.string.history_detail_delete_title)
            .setMessage(R.string.history_detail_delete_message)
            .setPositiveButton(R.string.history_detail_delete) { _, _ -> viewModel.onDeleteConfirmed() }
            .setNegativeButton(R.string.history_detail_cancel) { _, _ -> viewModel.onDeleteDismissed() }
            .setOnCancelListener { viewModel.onDeleteDismissed() } // back button or a tap outside
            .setOnDismissListener { deleteDialog = null }
            .show()
    }

    private fun iconFor(kind: HistoryKind): Int = when (kind) {
        HistoryKind.TEXT -> R.drawable.history_detail_ic_text
        HistoryKind.SNIP -> R.drawable.history_detail_ic_snip
        HistoryKind.CHAT -> R.drawable.history_detail_ic_chat
    }
}
