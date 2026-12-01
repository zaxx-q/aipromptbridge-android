package com.aipromptbridge.feature.textedit

import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * The Text Edit state machine: Idle -> Loading -> (Streaming ->) Result, plus Stop, failures before and after the first
 * text, Retry, and a profile that does not stream. See ViewModelTestSupport for how the pieces are faked.
 */
class TextEditViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private fun viewModel(rig: Rig, text: String = "teh cat sat") =
        TextEditViewModel(rig.engine, rig.catalog, rig.recorder, text, false)

    @Test
    fun streamingShowsTheGrowingTextThenEndsInAResultWithADiffAndOneHistoryEntry() {
        val rig = Rig(completeAnswer("The cat ", "sat ", "down"))
        val vm = viewModel(rig)
        val seen = CopyOnWriteArrayList<EditUiState>()
        val watcher = CoroutineScope(Dispatchers.Default)
        watcher.launch { vm.state.collect { seen += it } }

        vm.run(rig.textAction("proofread"))
        val result = waitFor("the result") { vm.state.value as? EditUiState.Result }

        val streams = seen.filterIsInstance<EditUiState.Streaming>()
        assertTrue("a Streaming state was shown", streams.isNotEmpty())
        assertTrue("each Streaming state is the start of the answer: ${streams.map { it.text }}", streams.all { "The cat sat down".startsWith(it.text.trim()) })
        assertEquals("The cat sat down", result.text)
        assertNotNull("the diff is computed once the answer is complete", result.diff)
        waitFor("one History entry") { rig.historyCount.takeIf { it == 1 } }
        assertEquals(1, rig.transport.streamCalls)
        assertEquals(0, rig.transport.executeCalls)
        watcher.cancel()
    }

    @Test
    fun stopKeepsTheTextAsAnIncompleteAnswerAndClosesTheConnection() {
        val rig = Rig(silentAfter("The cat ", "sat "))
        val vm = viewModel(rig)
        vm.run(rig.textAction("proofread"))
        waitFor("both pieces on screen") { (vm.state.value as? EditUiState.Streaming)?.takeIf { it.text.contains("sat") } }

        vm.stop()

        val kept = vm.state.value
        assertTrue("Incomplete, was $kept", kept is EditUiState.Incomplete)
        kept as EditUiState.Incomplete
        assertEquals("The cat sat", kept.text)
        assertNull("stopped by the user, not failed", kept.failure)
        waitFor("the connection to close") { rig.transport.closed.takeIf { it == 1 } }
        settle()
        assertEquals("nothing overwrites the kept text afterwards", kept, vm.state.value)
        assertEquals("a stopped answer is not saved to History", 0, rig.historyCount)
    }

    @Test
    fun stopBeforeAnyTextGoesBackToIdle() {
        val rig = Rig(StreamScript(emptyList(), hangs = true))
        val vm = viewModel(rig, "x")
        vm.run(rig.textAction("proofread"))
        waitFor("the request to open") { rig.transport.opened.takeIf { it == 1 } }

        vm.stop()

        assertEquals(EditUiState.Idle, vm.state.value)
        waitFor("the connection to close") { rig.transport.closed.takeIf { it == 1 } }
    }

    @Test
    fun aConnectionThatBreaksAfterTextKeepsTheTextWithTheReasonAndDoesNotRetry() {
        val rig = Rig(brokenAfter("Half an ", "answer"))
        val vm = viewModel(rig, "x")
        vm.run(rig.textAction("proofread"))

        val state = waitFor("an Incomplete answer") { vm.state.value as? EditUiState.Incomplete }

        assertEquals("Half an answer", state.text)
        assertTrue("the reason is shown in plain words: ${state.failure}", state.failure?.contains("connection broke off") == true || state.failure?.contains("network") == true)
        assertEquals("nothing is retried behind a text the user is reading", 1, rig.transport.requests.size)
        settle()
        assertEquals(0, rig.historyCount)
    }

    @Test
    fun aFailureBeforeAnyTextIsAnErrorInPlainWordsWithTheProvidersTextAsDetail() {
        val rig = Rig(StreamScript("""{"error":{"message":"Incorrect API key"}}""", status = 401))
        val vm = viewModel(rig, "x")
        vm.run(rig.textAction("proofread"))

        val error = waitFor("an Error") { vm.state.value as? EditUiState.Error }

        assertTrue(error.message, error.message.contains("API key was not accepted"))
        assertTrue(error.detail.orEmpty(), error.detail.orEmpty().contains("Incorrect API key"))
    }

    @Test
    fun aProfileWithStreamingOffNeverShowsAStreamingState() {
        val rig = Rig(plainAnswer("The cat sat"), streaming = false)
        val vm = viewModel(rig)
        val seen = CopyOnWriteArrayList<EditUiState>()
        val watcher = CoroutineScope(Dispatchers.Default)
        watcher.launch { vm.state.collect { seen += it } }

        vm.run(rig.textAction("proofread"))
        val result = waitFor("the result") { vm.state.value as? EditUiState.Result }

        assertTrue(seen.none { it is EditUiState.Streaming })
        assertEquals("The cat sat", result.text)
        assertEquals("the ordinary request was used", 0, rig.transport.streamCalls)
        watcher.cancel()
    }

    @Test
    fun retryAfterAnIncompleteAnswerAsksAgainAndCompletes() {
        val rig = Rig(brokenAfter("Half "), completeAnswer("Whole ", "answer"))
        val vm = viewModel(rig, "x")
        vm.run(rig.textAction("proofread"))
        waitFor("an Incomplete answer") { vm.state.value as? EditUiState.Incomplete }

        vm.retry()
        val result = waitFor("the result") { vm.state.value as? EditUiState.Result }

        assertEquals("Whole answer", result.text)
        assertEquals(2, rig.transport.requests.size)
    }
}
