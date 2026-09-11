package ir.hrka.shahbaz.feature.settings

import com.shahbaz.flightblackbox.FbbReportStorageStats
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

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsPresenterTest {
    @Test
    fun `successful refresh publishes all summary fields and releases busy`() = runTest {
        val expected = snapshot(3)
        val presenter = SettingsPresenter(this) { expected }
        presenter.refresh()
        assertTrue(presenter.state.value.busy)
        runCurrent()
        assertEquals(expected.stats, presenter.state.value.stats)
        assertEquals(expected.errorCount, presenter.state.value.errorCount)
        assertEquals(expected.warningCount, presenter.state.value.warningCount)
        assertFalse(presenter.state.value.busy)
        assertNull(presenter.state.value.message)
    }

    @Test
    fun `failed refresh retains last summary and retry clears the visible error`() = runTest {
        var fail = false
        val presenter = SettingsPresenter(this) {
            if (fail) throw IOException("unavailable") else snapshot(2)
        }
        presenter.refresh()
        runCurrent()
        fail = true
        presenter.refresh()
        runCurrent()
        assertEquals(snapshot(2).stats, presenter.state.value.stats)
        assertFalse(presenter.state.value.busy)
        assertEquals("Report summary could not be loaded", presenter.state.value.message)
        fail = false
        presenter.refresh()
        assertNull(presenter.state.value.message)
        runCurrent()
        assertFalse(presenter.state.value.busy)
    }

    @Test
    fun `late success cannot overwrite a newer completed refresh`() = runTest {
        val late = CompletableDeferred<SettingsSnapshot>()
        var calls = 0
        val presenter = SettingsPresenter(this) {
            if (++calls == 1) withContext(NonCancellable) { late.await() } else snapshot(2)
        }
        presenter.refresh()
        runCurrent()
        presenter.refresh()
        runCurrent()
        late.complete(snapshot(1))
        runCurrent()
        assertEquals(snapshot(2).stats, presenter.state.value.stats)
        assertFalse(presenter.state.value.busy)
    }

    @Test
    fun `cancelled request throwing late cannot clear the new loading state`() = runTest {
        val failOld = CompletableDeferred<Unit>()
        val completeNew = CompletableDeferred<SettingsSnapshot>()
        var calls = 0
        val presenter = SettingsPresenter(this) {
            if (++calls == 1) withContext(NonCancellable) {
                failOld.await()
                throw IOException("old request failed")
            } else completeNew.await()
        }
        presenter.refresh()
        runCurrent()
        presenter.refresh()
        runCurrent()
        failOld.complete(Unit)
        runCurrent()
        assertTrue(presenter.state.value.busy)
        assertNull(presenter.state.value.message)
        completeNew.complete(snapshot(2))
        runCurrent()
        assertFalse(presenter.state.value.busy)
        assertEquals(snapshot(2).stats, presenter.state.value.stats)
    }

    @Test
    fun `queued refresh burst cancels redundant scans before they start`() = runTest {
        var calls = 0
        val presenter = SettingsPresenter(this) { calls++; snapshot(1) }
        repeat(10) { presenter.refresh() }
        runCurrent()
        assertEquals(1, calls)
        assertFalse(presenter.state.value.busy)
    }

    private companion object {
        fun snapshot(count: Int) = SettingsSnapshot(
            stats = FbbReportStorageStats(reportCount = count, activeReportCount = 1, totalBytes = count * 100L),
            errorCount = count * 2,
            warningCount = count * 3,
        )
    }
}
