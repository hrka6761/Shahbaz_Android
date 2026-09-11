package ir.hrka.shahbaz.feature.reports

import com.shahbaz.flightblackbox.FbbReportDetails
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Suspended storage boundary; Android supplies IO dispatch and tests control completion order. */
internal interface ReportsDataSource {
    suspend fun load(): List<FbbReportDetails>
    suspend fun delete(sessionIds: Set<String>): Int
}

/** Main-thread-confined selection and requests; storage mutations serialize with list reads. */
internal class ReportsPresenter(
    private val scope: CoroutineScope,
    private val source: ReportsDataSource,
) {
    private val mutableState = MutableStateFlow(ReportsUiState())
    val state = mutableState.asStateFlow()
    private val storageMutex = Mutex()
    private var refreshJob: Job? = null
    private var deleteJob: Job? = null

    fun refresh() {
        // Deletion already reloads under the same lock; do not queue redundant directory scans.
        if (deleteJob?.isActive == true) return
        refreshJob?.cancel()
        mutableState.update { it.copy(busy = true, message = null) }
        refreshJob = scope.launch {
            try {
                val reports = storageMutex.withLock { source.load() }
                currentCoroutineContext().ensureActive()
                publish(reports)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                mutableState.update { it.copy(busy = false, message = "Reports could not be loaded") }
            }
        }
    }

    fun enterSelectionMode(sessionId: String) {
        if (deleteJob?.isActive == true) return
        mutableState.update { state ->
            state.copy(selectionMode = true, selectedSessionIds =
                if (state.canSelect(sessionId)) state.selectedSessionIds + sessionId else state.selectedSessionIds)
        }
    }

    fun toggleReportSelection(sessionId: String) {
        if (deleteJob?.isActive == true) return
        mutableState.update { state ->
            if (!state.canSelect(sessionId)) return@update state
            state.copy(selectedSessionIds = if (sessionId in state.selectedSessionIds)
                state.selectedSessionIds - sessionId else state.selectedSessionIds + sessionId)
        }
    }

    fun setAllReportsSelected(selected: Boolean) {
        if (deleteJob?.isActive == true) return
        mutableState.update { state ->
            state.copy(selectionMode = true, selectedSessionIds = if (selected)
                state.reports.filterNot { it.isActiveReport }.map { it.descriptor.sessionId }.toSet()
                else emptySet())
        }
    }

    fun clearSelection() {
        mutableState.update { it.copy(selectionMode = false, selectedSessionIds = emptySet()) }
    }

    fun deleteSelectedReports() {
        if (deleteJob?.isActive == true) return
        val selected = state.value.selectedSessionIds.filter { state.value.canSelect(it) }.toSet()
        if (selected.isEmpty()) return
        refreshJob?.cancel()
        mutableState.update { it.copy(busy = true, message = null) }
        deleteJob = scope.launch {
            storageMutex.withLock {
                var deleted: Int? = null
                try {
                    deleted = source.delete(selected)
                    currentCoroutineContext().ensureActive()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    currentCoroutineContext().ensureActive()
                    // A batch can fail after removing some files. Always reconcile from storage.
                }
                val deletionMessage = when {
                    deleted == null -> "Report deletion failed"
                    deleted > 0 -> "$deleted report(s) deleted"
                    else -> "No reports were deleted"
                }
                try {
                    val reports = source.load()
                    currentCoroutineContext().ensureActive()
                    publish(reports)
                    mutableState.update { it.copy(message = deletionMessage) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    currentCoroutineContext().ensureActive()
                    // Do not retain a list that may now contain deleted files.
                    mutableState.update {
                        it.copy(reports = emptyList(), selectedSessionIds = emptySet(), busy = false,
                            message = "$deletionMessage; reports could not be reloaded")
                    }
                }
                if (deleted != null) {
                    clearSelection()
                }
            }
        }
    }

    fun clearMessage() {
        mutableState.update { it.copy(message = null) }
    }

    private fun publish(reports: List<FbbReportDetails>) {
        val selectable = reports.filterNot { it.isActiveReport }.map { it.descriptor.sessionId }.toSet()
        mutableState.update {
            it.copy(reports = reports, selectedSessionIds = it.selectedSessionIds.intersect(selectable), busy = false)
        }
    }

    private fun ReportsUiState.canSelect(sessionId: String): Boolean =
        reports.firstOrNull { it.descriptor.sessionId == sessionId }?.isActiveReport == false
}
