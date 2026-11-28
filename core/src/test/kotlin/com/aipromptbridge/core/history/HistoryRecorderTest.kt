package com.aipromptbridge.core.history

import com.aipromptbridge.core.session.InMemorySessionRepository
import com.aipromptbridge.core.tool.ToolId
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel

class HistoryRecorderTest {
    private val scope = CoroutineScope(SupervisorJob())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, WORKER_NAME) }

    @AfterTest
    fun tearDown() {
        scope.cancel()
        worker.shutdownNow()
    }

    private fun serviceOver(repository: HistoryRepository) = HistoryService(repository, InMemorySessionRepository())

    /** A repository that notes which thread each write happened on and lets a test wait for it. */
    private class SpyRepository(private val inner: HistoryRepository = InMemoryHistoryRepository()) : HistoryRepository by inner {
        val threads = CopyOnWriteArrayList<String>()
        val written = CountDownLatch(1)

        override fun add(draft: HistoryDraft, createdAt: Long, policy: HistoryPolicy): HistoryRecord {
            threads += Thread.currentThread().name
            return inner.add(draft, createdAt, policy).also { written.countDown() }
        }
    }

    /** add() waits until the test lets it through, like a slow disk. */
    private class SlowRepository(private val inner: HistoryRepository, private val release: CountDownLatch) :
        HistoryRepository by inner {
        override fun add(draft: HistoryDraft, createdAt: Long, policy: HistoryPolicy): HistoryRecord {
            release.await(5, TimeUnit.SECONDS)
            return inner.add(draft, createdAt, policy)
        }
    }

    /** The first add() fails like a full disk; later ones work. */
    private class FlakyRepository(private val inner: HistoryRepository) : HistoryRepository by inner {
        private var failNext = true

        override fun add(draft: HistoryDraft, createdAt: Long, policy: HistoryPolicy): HistoryRecord {
            if (failNext) {
                failNext = false
                throw IOException("disk full")
            }
            return inner.add(draft, createdAt, policy)
        }
    }

    // Unconfined runs the write right inside record(), so these tests can assert straight afterwards.
    private fun immediateRecorder(
        repository: HistoryRepository,
        enabled: () -> Boolean = { true },
        onError: (Throwable) -> Unit = {},
    ) = HistoryRecorder(serviceOver(repository), enabled, scope, Dispatchers.Unconfined, onError)

    @Test
    fun theWriteHappensOnTheWorkerThreadNeverOnTheCaller() {
        val spy = SpyRepository()
        val recorder = HistoryRecorder(serviceOver(spy), { true }, scope, worker.asCoroutineDispatcher())

        recorder.recordTextEdit("proofread", "Fix Grammar", null, "teh cat", "the cat")

        assertTrue(spy.written.await(5, TimeUnit.SECONDS), "the entry was never written")
        val threadName = spy.threads.single()
        assertTrue(threadName.startsWith(WORKER_NAME), "expected worker thread starting with $WORKER_NAME but was $threadName")
        assertNotEquals(Thread.currentThread().name, threadName)
    }

    @Test
    fun aSlowDiskDoesNotBlockTheCaller() {
        val release = CountDownLatch(1)
        val slow = SlowRepository(InMemoryHistoryRepository(), release)
        val recorder = HistoryRecorder(serviceOver(slow), { true }, scope, worker.asCoroutineDispatcher())

        recorder.recordSnip("describe", "Describe", "what is this?", "a cat") // returns at once although add() is stuck

        assertTrue(slow.records().isEmpty())
        release.countDown()
    }

    @Test
    fun textEditResultIsStoredWithItsTrimmedInstruction() {
        val repo = InMemoryHistoryRepository()
        immediateRecorder(repo).recordTextEdit("custom", "Custom", "  make it formal \n", "teh cat", "The cat.")

        val record = repo.records().single()
        assertEquals(ToolId.TEXT_EDIT, record.toolId)
        assertEquals(listOf("custom", "Custom", "teh cat", "The cat."), listOf(record.actionId, record.actionLabel, record.input, record.output))
        assertEquals("make it formal", record.instruction)
    }

    @Test
    fun aBlankInstructionIsStoredAsNone() {
        val repo = InMemoryHistoryRepository()
        immediateRecorder(repo).recordTextEdit("proofread", "Fix Grammar", "   ", "a", "b")
        assertNull(repo.records().single().instruction)
    }

    @Test
    fun snipResultStoresTheQuestionAsInputAndNoInstruction() {
        val repo = InMemoryHistoryRepository()
        immediateRecorder(repo).recordSnip("describe", "Describe", "what is this?", "a cat")

        val record = repo.records().single()
        assertEquals(ToolId.SNIP, record.toolId)
        assertEquals("what is this?", record.input)
        assertEquals("a cat", record.output)
        assertNull(record.instruction)
    }

    @Test
    fun nothingIsRecordedWhileHistoryIsSwitchedOff() {
        val repo = InMemoryHistoryRepository()
        immediateRecorder(repo, enabled = { false }).recordTextEdit("proofread", "Fix Grammar", null, "a", "b")
        immediateRecorder(repo, enabled = { false }).recordSnip("describe", "Describe", "q", "a")
        assertTrue(repo.records().isEmpty())
    }

    @Test
    fun theSwitchIsReadAtTheMomentOfRecordingSoFlippingItAppliesAtOnce() {
        val repo = InMemoryHistoryRepository()
        var enabled = true
        val recorder = immediateRecorder(repo, enabled = { enabled })

        recorder.recordSnip("describe", "Describe", "q", "first")
        enabled = false
        recorder.recordSnip("describe", "Describe", "q", "skipped")
        enabled = true
        recorder.recordSnip("describe", "Describe", "q", "third")

        assertEquals(listOf("first", "third"), repo.records().map { it.output })
    }

    @Test
    fun aResultWithNoOutputIsNotWorthRecording() {
        val repo = InMemoryHistoryRepository()
        immediateRecorder(repo).recordTextEdit("proofread", "Fix Grammar", null, "text", "   ")
        assertTrue(repo.records().isEmpty())
    }

    @Test
    fun aFailingWriteIsReportedNotThrownAndLaterWritesStillWork() {
        val failures = mutableListOf<Throwable>()
        val flaky = FlakyRepository(InMemoryHistoryRepository())
        val recorder = immediateRecorder(flaky, onError = { failures += it })

        recorder.recordTextEdit("proofread", "Fix Grammar", null, "a", "lost") // must not throw into the caller
        recorder.recordTextEdit("proofread", "Fix Grammar", null, "a", "kept")

        assertEquals(1, failures.size)
        assertTrue(failures.single() is IOException)
        assertEquals(listOf("kept"), flaky.records().map { it.output })
    }

    @Test
    fun capsApplyToWhatTheRecorderStores() {
        val repo = InMemoryHistoryRepository()
        val service = HistoryService(repo, InMemorySessionRepository(), HistoryPolicy(maxEntries = 1, maxTextLength = 12))
        val recorder = HistoryRecorder(service, { true }, scope, Dispatchers.Unconfined)

        recorder.recordTextEdit("a", "A", null, "i".repeat(100), "first")
        recorder.recordTextEdit("a", "A", null, "i".repeat(100), "second")

        val only = repo.records().single()
        assertEquals("second", only.output)
        assertEquals(12, only.input.length)
    }

    private companion object {
        const val WORKER_NAME = "history-recorder-test-worker"
    }
}
