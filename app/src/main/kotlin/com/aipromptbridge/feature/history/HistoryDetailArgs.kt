package com.aipromptbridge.feature.history

import android.content.Context
import android.content.Intent
import android.os.Parcelable
import androidx.core.content.IntentCompat
import com.aipromptbridge.core.history.HistoryKind
import kotlinx.parcelize.Parcelize

/**
 * What the list hands to the detail screen through the Intent: just enough to draw the header at once (icon and title)
 * and to find the entry again. The texts themselves are NOT in here: a chat can be long, an Intent extra travels through
 * Binder (about 1 MB for the whole process), and loading by [itemId] also shows the live favourite flag. The detail
 * ViewModel reads the entry from the repository.
 *
 * Plain Parcelable, no view code, so it is the same whether the detail screen is XML or Compose.
 */
@Parcelize
data class HistoryDetailArgs(
    /** [com.aipromptbridge.core.history.HistoryItem.id], e.g. "record:12" or "chat:3". */
    val itemId: String,
    val kind: HistoryKind,
    val title: String,
) : Parcelable {

    /** An explicit Intent for [target] (the detail Activity) carrying these args. */
    fun toIntent(context: Context, target: Class<*>): Intent =
        Intent(context, target).apply { putExtra(EXTRA, this@HistoryDetailArgs) }

    companion object {
        const val EXTRA = "com.aipromptbridge.history.DETAIL_ARGS"

        /** The args an Intent was built with, or null when it has none (a programming error: the screen is not exported). */
        fun from(intent: Intent): HistoryDetailArgs? =
            IntentCompat.getParcelableExtra(intent, EXTRA, HistoryDetailArgs::class.java)
    }
}
