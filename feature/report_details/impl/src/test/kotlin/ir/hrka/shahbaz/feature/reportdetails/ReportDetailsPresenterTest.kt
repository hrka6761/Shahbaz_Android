package ir.hrka.shahbaz.feature.reportdetails

import com.shahbaz.flightblackbox.FbbReportDescriptor
import com.shahbaz.flightblackbox.FbbReportDetails
import com.shahbaz.flightblackbox.FbbReportSearchMatch
import com.shahbaz.flightblackbox.FbbReportStatus
import com.shahbaz.flightblackbox.FbbReportTextChunk
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Deterministic request ordering tests without Android services or real storage. */
@OptIn(ExperimentalCoroutinesApi::class)
class ReportDetailsPresenterTest {
    @Test
    fun `session change clears old display immediately and rejects late metadata`() = runTest {
        val late = CompletableDeferred<FbbReportDetails?>()
        val source = FakeSource().apply {
            readDetails = { id ->
                if (id == "old") withContext(NonCancellable) { late.await() }
                else ReportDetailsPresenterTest.details(id)
            }
        }
        val presenter = ReportDetailsPresenter(this, source)
        presenter.load("old")
        runCurrent()
        presenter.load("new")
        assertEquals("new", presenter.state.value.sessionId)
        assertNull(presenter.state.value.report)
        runCurrent()
        late.complete(details("old"))
        runCurrent()
        assertEquals("new", presenter.state.value.report?.descriptor?.sessionId)
        assertFalse(presenter.state.value.busy)
    }

    @Test
    fun `repeated load more taps reserve and append each page only once`() = runTest {
        val nextPage = CompletableDeferred<FbbReportTextChunk?>()
        val offsets = mutableListOf<Long>()
        val source = FakeSource().apply {
            readChunk = { id, offset ->
                offsets += offset
                if (offset == 0L) chunk(id, 0L, 3L, "one") else nextPage.await()
            }
        }
        val presenter = ReportDetailsPresenter(this, source)
        presenter.open("report")
        runCurrent()
        repeat(5) { presenter.loadMore() }
        assertTrue(presenter.state.value.loadingText)
        runCurrent()
        assertEquals(listOf(0L, 3L), offsets)
        nextPage.complete(chunk("report", 3L, null, "two"))
        runCurrent()
        assertEquals("onetwo", presenter.state.value.loadedReportText)
        assertNull(presenter.state.value.nextReportOffsetBytes)
        assertFalse(presenter.state.value.loadingText)
        presenter.loadMore()
        runCurrent()
        assertEquals(listOf(0L, 3L), offsets)
    }

    @Test
    fun `reopening cancels a pending page without appending it to the new window`() = runTest {
        val late = CompletableDeferred<FbbReportTextChunk?>()
        val source = FakeSource().apply {
            readChunk = { id, offset ->
                if (offset == 0L) chunk(id, 0L, 3L, "one")
                else withContext(NonCancellable) { late.await() }
            }
        }
        val presenter = ReportDetailsPresenter(this, source)
        presenter.open("report")
        runCurrent()
        presenter.loadMore()
        runCurrent()
        presenter.open("report")
        runCurrent()
        late.complete(chunk("report", 3L, null, "stale page"))
        runCurrent()
        assertEquals("one", presenter.state.value.loadedReportText)
        assertEquals(3L, presenter.state.value.nextReportOffsetBytes)
    }

    @Test
    fun `search debounces keystrokes and never publishes a cancelled older query`() = runTest {
        val late = CompletableDeferred<List<FbbReportSearchMatch>>()
        val queries = mutableListOf<String>()
        val source = FakeSource().apply {
            find = { id, query ->
                queries += query
                if (query == "old") withContext(NonCancellable) { late.await() }
                else listOf(FbbReportSearchMatch(id, 1, query))
            }
        }
        val presenter = ReportDetailsPresenter(this, source)
        presenter.load("report")
        presenter.search("o")
        presenter.search("ol")
        presenter.search("old")
        advanceTimeBy(201L)
        runCurrent()
        presenter.search("new")
        assertTrue(presenter.state.value.searchMatches.isEmpty())
        advanceTimeBy(201L)
        runCurrent()
        late.complete(listOf(FbbReportSearchMatch("report", 1, "old")))
        runCurrent()
        assertEquals(listOf("old", "new"), queries)
        assertEquals("new", presenter.state.value.searchQuery)
        assertEquals("new", presenter.state.value.searchMatches.single().excerpt)
    }

    @Test
    fun `blank query clears results without scanning storage`() = runTest {
        var searchCalls = 0
        val source = FakeSource().apply { find = { _, _ -> searchCalls++; emptyList() } }
        val presenter = ReportDetailsPresenter(this, source)
        presenter.load("report")
        presenter.search("cancel me")
        presenter.search("   ")
        advanceTimeBy(201L)
        runCurrent()
        assertEquals(0, searchCalls)
        assertTrue(presenter.state.value.searchMatches.isEmpty())
    }

    @Test
    fun `same session metadata refresh preserves loaded text and search`() = runTest {
        val presenter = ReportDetailsPresenter(this, FakeSource())
        presenter.load("report")
        presenter.open("report")
        presenter.search("match")
        advanceTimeBy(201L)
        runCurrent()
        presenter.load("report")
        runCurrent()
        assertEquals("first", presenter.state.value.loadedReportText)
        assertEquals("match", presenter.state.value.searchQuery)
        assertEquals("match", presenter.state.value.searchMatches.single().excerpt)
    }

    @Test
    fun `missing metadata clears text and search belonging to a removed report`() = runTest {
        val source = FakeSource()
        val presenter = ReportDetailsPresenter(this, source)
        presenter.open("report")
        presenter.search("match")
        advanceTimeBy(201L)
        runCurrent()
        source.readDetails = { null }
        presenter.load("report")
        runCurrent()
        assertEquals("", presenter.state.value.loadedReportText)
        assertEquals("", presenter.state.value.searchQuery)
        assertTrue(presenter.state.value.searchMatches.isEmpty())
        assertFalse(presenter.state.value.busy)
    }

    @Test
    fun `failed page releases loading state and can be retried at the same offset`() = runTest {
        var failNext = true
        val source = FakeSource().apply {
            readChunk = { id, offset ->
                if (offset == 0L) chunk(id, 0L, 5L, "first")
                else if (failNext) { failNext = false; throw IOException("test failure") }
                else chunk(id, offset, null, "second")
            }
        }
        val presenter = ReportDetailsPresenter(this, source)
        presenter.open("report")
        runCurrent()
        presenter.loadMore()
        runCurrent()
        assertFalse(presenter.state.value.loadingText)
        assertEquals(5L, presenter.state.value.nextReportOffsetBytes)
        assertEquals("Report text could not be loaded", presenter.state.value.message)
        presenter.loadMore()
        runCurrent()
        assertEquals("firstsecond", presenter.state.value.loadedReportText)
    }

    @Test
    fun `deleted report cannot be repopulated by an in flight page`() = runTest {
        val late = CompletableDeferred<FbbReportTextChunk?>()
        val source = FakeSource().apply {
            readChunk = { _, _ -> withContext(NonCancellable) { late.await() } }
        }
        val deleted = mutableListOf<String>()
        val presenter = ReportDetailsPresenter(this, source, onDeleted = { id, success ->
            assertTrue(success)
            deleted += id
        })
        presenter.load("report")
        presenter.open("report")
        runCurrent()
        presenter.delete("report")
        presenter.delete("report")
        runCurrent()
        late.complete(chunk("report", 0L, null, "deleted text"))
        runCurrent()
        assertEquals(listOf("report"), deleted)
        assertNull(presenter.state.value.report)
        assertEquals("", presenter.state.value.loadedReportText)
        assertEquals("Report deleted", presenter.state.value.message)
        assertFalse(presenter.state.value.busy)
    }

    @Test
    fun `late exception from cancelled metadata cannot clear the new session loading state`() = runTest {
        val failOld = CompletableDeferred<Unit>()
        val completeNew = CompletableDeferred<FbbReportDetails?>()
        val source = FakeSource().apply {
            readDetails = { id ->
                if (id == "old") withContext(NonCancellable) {
                    failOld.await()
                    throw IOException("Old request failed after navigation")
                } else completeNew.await()
            }
        }
        val presenter = ReportDetailsPresenter(this, source)
        presenter.load("old")
        runCurrent()
        presenter.load("new")
        runCurrent()
        failOld.complete(Unit)
        runCurrent()
        assertEquals("new", presenter.state.value.sessionId)
        assertTrue(presenter.state.value.busy)
        assertNull(presenter.state.value.message)
        completeNew.complete(details("new"))
        runCurrent()
        assertFalse(presenter.state.value.busy)
    }

    @Test
    fun `metadata failure is visible and does not leave busy set`() = runTest {
        val source = FakeSource().apply { readDetails = { throw IOException("test failure") } }
        val presenter = ReportDetailsPresenter(this, source)
        presenter.load("report")
        runCurrent()
        assertFalse(presenter.state.value.busy)
        assertEquals("Report could not be loaded", presenter.state.value.message)
    }

    @Test
    fun `missing chunk ends pagination and failed deletion preserves content`() = runTest {
        val source = FakeSource().apply { remove = { false } }
        val presenter = ReportDetailsPresenter(this, source)
        presenter.load("report")
        presenter.open("report")
        runCurrent()
        presenter.delete("report")
        runCurrent()
        assertEquals("first", presenter.state.value.loadedReportText)
        assertEquals("No reports were deleted", presenter.state.value.message)
        source.readChunk = { _, _ -> null }
        presenter.loadMore()
        runCurrent()
        assertNull(presenter.state.value.nextReportOffsetBytes)
        assertFalse(presenter.state.value.loadingText)
    }

    private class FakeSource : ReportDetailsDataSource {
        var readDetails: suspend (String) -> FbbReportDetails? = { ReportDetailsPresenterTest.details(it) }
        var readChunk: suspend (String, Long) -> FbbReportTextChunk? = { id, offset ->
            chunk(id, offset, 5L, "first")
        }
        var find: suspend (String, String) -> List<FbbReportSearchMatch> = { id, query ->
            listOf(FbbReportSearchMatch(id, 1, query))
        }
        var remove: suspend (String) -> Boolean = { true }
        override suspend fun details(sessionId: String) = readDetails(sessionId)
        override suspend fun chunk(sessionId: String, offsetBytes: Long) = readChunk(sessionId, offsetBytes)
        override suspend fun search(sessionId: String, query: String) = find(sessionId, query)
        override suspend fun delete(sessionId: String) = remove(sessionId)
    }

    private companion object {
        fun details(id: String) = FbbReportDetails(
            descriptor = FbbReportDescriptor(id, "$id.txt", File("$id.txt"), 1L,
                FbbReportStatus.COMPLETED, false, 100L),
            endedAtEpochMillis = 2L, durationMillis = 1L, eventCount = 1,
            warningCount = 0, errorCount = 0, crashCount = 0,
        )

        fun chunk(id: String, offset: Long, next: Long?, text: String) =
            FbbReportTextChunk(id, offset, next, next == null, text)
    }
}
