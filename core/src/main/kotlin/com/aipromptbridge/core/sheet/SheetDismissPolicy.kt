package com.aipromptbridge.core.sheet

/** Why closing a sheet by accident would cost the user something. */
enum class DismissReason { REQUEST_IN_FLIGHT, UNSENT_TEXT }

/** What the confirmation dialog says. The cancel button is always "Cancel" (the design system's ConfirmDialog). */
data class DismissConfirmation(val title: String, val message: String, val confirmLabel: String)

/**
 * When a swipe-down, a tap on the scrim or the back gesture should ask before closing a bottom sheet (Text Edit, Snip).
 * The explicit close button is NOT guarded: tapping an X is deliberate, whereas the other three happen by accident
 * (a stray swipe while scrolling, a tap beside the sheet).
 *
 * Guarded: a request still running (closing cancels it and the result is lost) and text typed into an instruction field or
 * the chat input that was not sent. Not guarded: a finished result (it is already in History) and an empty sheet.
 */
object SheetDismissPolicy {
    /** [drafts] are the current contents of every input on the sheet; blank ones do not count. */
    fun reason(requestInFlight: Boolean, drafts: Collection<String>): DismissReason? = when {
        requestInFlight -> DismissReason.REQUEST_IN_FLIGHT
        drafts.any { it.isNotBlank() } -> DismissReason.UNSENT_TEXT
        else -> null
    }

    fun confirmation(reason: DismissReason): DismissConfirmation = when (reason) {
        DismissReason.REQUEST_IN_FLIGHT -> DismissConfirmation(
            title = "Stop and close?",
            message = "A request is still running. Closing now cancels it and the result is lost.",
            confirmLabel = "Close",
        )
        DismissReason.UNSENT_TEXT -> DismissConfirmation(
            title = "Discard what you typed?",
            message = "Your text has not been sent yet. Closing now throws it away.",
            confirmLabel = "Discard",
        )
    }
}
