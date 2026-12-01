package com.aipromptbridge.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import com.aipromptbridge.core.sheet.DismissReason
import com.aipromptbridge.core.sheet.SheetDismissPolicy

/**
 * What a bottom sheet has at stake right now, assembled from whatever is on it. [AipbBottomSheet] provides one; any
 * composable on the sheet (an instruction field's owner, the chat) reports its own state with [ReportToDismissGuard], so the
 * sheet does not need every input hoisted to it. The decision itself is [SheetDismissPolicy] in :core.
 *
 * Main thread only (composition effects and Material's sheet callbacks both run there), so plain maps are enough.
 */
class DismissGuard {
    private val inFlight = mutableMapOf<String, Boolean>()
    private val drafts = mutableMapOf<String, String>()

    internal fun report(key: String, requestInFlight: Boolean, draft: String) {
        inFlight[key] = requestInFlight
        drafts[key] = draft
    }

    internal fun clear(key: String) {
        inFlight.remove(key)
        drafts.remove(key)
    }

    /** Non-null when closing the sheet by accident would cost something. Always the current answer. */
    val reason: DismissReason? get() = SheetDismissPolicy.reason(inFlight.values.any { it }, drafts.values)
}

/** Null outside an [AipbBottomSheet], where reporting is simply ignored (previews). */
val LocalDismissGuard = staticCompositionLocalOf<DismissGuard?> { null }

/**
 * Tells the enclosing sheet that [requestInFlight] is true while a request runs for this part of the UI, and what
 * unsent text [draft] it holds. Reports under [key] (one per input or panel) and withdraws them when it leaves composition.
 */
@Composable
fun ReportToDismissGuard(key: String, requestInFlight: Boolean = false, draft: String = "") {
    val guard = LocalDismissGuard.current ?: return
    SideEffect { guard.report(key, requestInFlight, draft) }
    DisposableEffect(guard, key) { onDispose { guard.clear(key) } }
}
