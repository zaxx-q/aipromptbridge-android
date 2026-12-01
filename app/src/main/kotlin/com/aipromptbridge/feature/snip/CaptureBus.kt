package com.aipromptbridge.feature.snip

import android.graphics.Bitmap
import com.aipromptbridge.core.snip.OneShotHandoff
import kotlinx.coroutines.flow.StateFlow

sealed interface CaptureEvent {
    data class Frame(val bitmap: Bitmap) : CaptureEvent
    data class Failed(val reason: String) : CaptureEvent
}

/**
 * In-process hand-off from [ScreenCaptureService] to [SnipActivity] (both live in the same process).
 * Bitmaps are large; never put them in an Intent.
 *
 * This object lives as long as the process, so it must NOT keep the full-screen frame: the frame sits in the mailbox
 * only until [SnipActivity] takes it (see [OneShotHandoff]). Frames nobody takes (the flow was cancelled, the activity
 * is gone) are recycled right here.
 */
object CaptureBus {
    private val handoff = OneShotHandoff<CaptureEvent> { event ->
        if (event is CaptureEvent.Frame) event.bitmap.recycle()
    }

    /** Changes when a new event arrives; the watcher then calls [take]. Carries no bitmap itself. */
    val arrivals: StateFlow<Long> get() = handoff.arrivals

    /** [SnipActivity] calls this when a Snip flow starts: nothing from an earlier flow can be delivered into it. */
    fun open() = handoff.open()

    /** [SnipActivity] calls this when the flow is over for good: a frame still waiting is recycled, later ones refused. */
    fun close() = handoff.close()

    /** From [ScreenCaptureService]. Recycles the frame instead of keeping it when no flow is waiting for it. */
    fun emit(event: CaptureEvent) {
        handoff.offer(event)
    }

    /** Hands the event over exactly once; afterwards the bus holds nothing. */
    fun take(): CaptureEvent? = handoff.take()
}
