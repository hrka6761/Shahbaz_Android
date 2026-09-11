package ir.hrka.shahbaz.feature.reports

import com.shahbaz.flightblackbox.FbbReportDescriptor
import com.shahbaz.flightblackbox.FbbReportDetails
import com.shahbaz.flightblackbox.FbbReportStatus
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Controlled storage completion proves stale reads cannot undo a deletion or a newer refresh. */
@OptIn(ExperimentalCoroutinesApi::class)
class ReportsPresenterTest {
    @Test
    fun `failed refresh releases busy and a retry clears the error`() = runTest {
        val source = FakeSource().apply { read = { throw IOException("unavailable") } }
        val presenter = ReportsPresenter(this, source)
        presenter.refresh()
        assertTrue(presenter.state.value.busy)
        runCurrent()
        assertFalse(presenter.state.value.busy)
        assertEquals("Reports could not be loaded", presenter.state.value.message)
        source.read = { listOf(report("available")) }
        presenter.refresh()
        assertNull(presenter.state.value.message)
        runCurrent()
        assertEquals("available", presenter.state.value.reports.single().descriptor.sessionId)
    }

    @Test
    fun `selection excludes both active signals and unknown reports`() = runTest {
        val source = FakeSource().apply {
            read = { listOf(report("done"), report("flag", active = true),
                report("status", status = FbbReportStatus.ACTIVE)) }
        }
        val presenter = ReportsPresenter(this, source)
        presenter.refresh()
        runCurrent()
        presenter.enterSelectionMode("flag")
        presenter.toggleReportSelection("status")
        presenter.toggleReportSelection("missing")
        assertTrue(presenter.state.value.selectionMode)
        assertTrue(presenter.state.value.selectedSessionIds.isEmpty())
        presenter.setAllReportsSelected(true)
        assertEquals(setOf("done"), presenter.state.value.selectedSessionIds)
        presenter.toggleReportSelection("done")
        assertTrue(presenter.state.value.selectedSessionIds.isEmpty())
        presenter.enterSelectionMode("done")
        assertEquals(setOf("done"), presenter.state.value.selectedSessionIds)
        presenter.clearSelection()
        assertFalse(presenter.state.value.selectionMode)
        assertTrue(presenter.state.value.selectedSessionIds.isEmpty())
    }

    @Test
    fun `refresh removes disappeared and newly active reports from selection`() = runTest {
        val source = FakeSource().apply { read = { listOf(report("gone"), report("active"), report("keep")) } }
        val presenter = ReportsPresenter(this, source)
        presenter.refresh()
        runCurrent()
        presenter.setAllReportsSelected(true)
        source.read = { listOf(report("active", active = true), report("keep")) }
        presenter.refresh()
        runCurrent()
        assertEquals(setOf("keep"), presenter.state.value.selectedSessionIds)
    }

    @Test
    fun `late cancelled refresh cannot publish while its successor is loading`() = runTest {
        val old = CompletableDeferred<List<FbbReportDetails>>()
        val newer = CompletableDeferred<List<FbbReportDetails>>()
        var calls = 0
        val source = FakeSource().apply { read = {
            if (++calls == 1) withContext(NonCancellable) { old.await() } else newer.await()
        } }
        val presenter = ReportsPresenter(this, source)
        presenter.refresh()
        runCurrent()
        presenter.refresh()
        runCurrent()
        old.complete(listOf(report("old")))
        runCurrent()
        assertTrue(presenter.state.value.busy)
        assertTrue(presenter.state.value.reports.isEmpty())
        newer.complete(listOf(report("new")))
        runCurrent()
        assertEquals("new", presenter.state.value.reports.single().descriptor.sessionId)
        assertFalse(presenter.state.value.busy)
    }

    @Test
    fun `late exception from a cancelled refresh cannot clear successor busy state`() = runTest {
        val old = CompletableDeferred<Unit>()
        val newer = CompletableDeferred<List<FbbReportDetails>>()
        var calls = 0
        val source = FakeSource().apply { read = {
            if (++calls == 1) withContext(NonCancellable) { old.await(); throw IOException("old failure") }
            else newer.await()
        } }
        val presenter = ReportsPresenter(this, source)
        presenter.refresh()
        runCurrent()
        presenter.refresh()
        runCurrent()
        old.complete(Unit)
        runCurrent()
        assertTrue(presenter.state.value.busy)
        assertNull(presenter.state.value.message)
        newer.complete(emptyList())
        runCurrent()
        assertFalse(presenter.state.value.busy)
    }

    @Test
    fun `deletion serializes behind a cancelled read then reloads the actual directory`() = runTest {
        val stale = CompletableDeferred<List<FbbReportDetails>>()
        val events = mutableListOf<String>()
        var calls = 0
        val source = FakeSource().apply {
            read = {
                events += "read"
                when (++calls) {
                    1 -> listOf(report("delete"), report("keep"))
                    2 -> withContext(NonCancellable) { stale.await() }
                    else -> listOf(report("keep"))
                }
            }
            remove = { ids -> assertEquals(setOf("delete"), ids); events += "delete"; 1 }
        }
        val presenter = ReportsPresenter(this, source)
        presenter.refresh()
        runCurrent()
        presenter.enterSelectionMode("delete")
        presenter.refresh()
        runCurrent()
        presenter.deleteSelectedReports()
        runCurrent()
        assertEquals(listOf("read", "read"), events)
        stale.complete(listOf(report("delete"), report("keep")))
        runCurrent()
        assertEquals(listOf("read", "read", "delete", "read"), events)
        assertEquals(listOf("keep"), presenter.state.value.reports.map { it.descriptor.sessionId })
        assertEquals("1 report(s) deleted", presenter.state.value.message)
        assertFalse(presenter.state.value.selectionMode)
        assertFalse(presenter.state.value.busy)
    }

    @Test
    fun `repeated delete and refresh taps cannot duplicate the pending mutation`() = runTest {
        val deleted = CompletableDeferred<Int>()
        var deletes = 0
        var reads = 0
        val source = FakeSource().apply {
            read = { reads++; if (reads == 1) listOf(report("delete")) else emptyList() }
            remove = { deletes++; deleted.await() }
        }
        val presenter = ReportsPresenter(this, source)
        presenter.refresh()
        runCurrent()
        presenter.setAllReportsSelected(true)
        repeat(5) { presenter.deleteSelectedReports(); presenter.refresh() }
        runCurrent()
        assertTrue(presenter.state.value.busy)
        assertEquals(1, deletes)
        assertEquals(1, reads)
        deleted.complete(1)
        runCurrent()
        assertEquals(2, reads)
        assertTrue(presenter.state.value.reports.isEmpty())
    }

    @Test
    fun `partial failed deletion reloads and preserves only remaining selectable ids`() = runTest {
        var removed = false
        val source = FakeSource().apply {
            read = { if (removed) listOf(report("keep")) else listOf(report("gone"), report("keep")) }
            remove = { removed = true; throw IOException("partial deletion") }
        }
        val presenter = ReportsPresenter(this, source)
        presenter.refresh()
        runCurrent()
        presenter.setAllReportsSelected(true)
        presenter.deleteSelectedReports()
        runCurrent()
        assertEquals(listOf("keep"), presenter.state.value.reports.map { it.descriptor.sessionId })
        assertEquals(setOf("keep"), presenter.state.value.selectedSessionIds)
        assertEquals("Report deletion failed", presenter.state.value.message)
        assertFalse(presenter.state.value.busy)
    }

    @Test
    fun `failed post deletion reload discards potentially deleted entries`() = runTest {
        val source = FakeSource()
        val presenter = ReportsPresenter(this, source)
        presenter.refresh()
        runCurrent()
        presenter.setAllReportsSelected(true)
        source.read = { throw IOException("reload failed") }
        presenter.deleteSelectedReports()
        runCurrent()
        assertTrue(presenter.state.value.reports.isEmpty())
        assertTrue(presenter.state.value.selectedSessionIds.isEmpty())
        assertFalse(presenter.state.value.busy)
        assertFalse(presenter.state.value.selectionMode)
        assertEquals("1 report(s) deleted; reports could not be reloaded", presenter.state.value.message)
        presenter.clearMessage()
        assertNull(presenter.state.value.message)
    }

    @Test
    fun `failed deletion and reload still releases busy with a visible error`() = runTest {
        val source = FakeSource()
        val presenter = ReportsPresenter(this, source)
        presenter.refresh()
        runCurrent()
        presenter.setAllReportsSelected(true)
        source.remove = { throw IOException("delete failed") }
        source.read = { throw IOException("reload failed") }
        presenter.deleteSelectedReports()
        runCurrent()
        assertFalse(presenter.state.value.busy)
        assertTrue(presenter.state.value.reports.isEmpty())
        assertEquals("Report deletion failed; reports could not be reloaded", presenter.state.value.message)
    }

    @Test
    fun `empty selection does not touch storage and a zero deletion reloads safely`() = runTest {
        var deletes = 0
        val source = FakeSource().apply { remove = { deletes++; 0 } }
        val presenter = ReportsPresenter(this, source)
        presenter.refresh()
        runCurrent()
        presenter.deleteSelectedReports()
        runCurrent()
        assertEquals(0, deletes)
        presenter.setAllReportsSelected(true)
        presenter.deleteSelectedReports()
        runCurrent()
        assertEquals(1, deletes)
        assertEquals(1, presenter.state.value.reports.size)
        assertEquals("No reports were deleted", presenter.state.value.message)
        assertFalse(presenter.state.value.busy)
        assertTrue(presenter.state.value.selectedSessionIds.isEmpty())
    }

    private class FakeSource : ReportsDataSource {
        var read: suspend () -> List<FbbReportDetails> = { listOf(report("report")) }
        var remove: suspend (Set<String>) -> Int = { it.size }
        override suspend fun load() = read()
        override suspend fun delete(sessionIds: Set<String>) = remove(sessionIds)
    }

    private companion object {
        fun report(id: String, active: Boolean = false, status: FbbReportStatus = FbbReportStatus.COMPLETED) =
            FbbReportDetails(
                descriptor = FbbReportDescriptor(id, "$id.txt", File("$id.txt"), 1L, status, active, 100L),
                endedAtEpochMillis = 2L, durationMillis = 1L, eventCount = 1,
                warningCount = 0, errorCount = 0, crashCount = 0,
            )
    }
}
