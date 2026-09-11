package ir.hrka.shahbaz.feature.reportdetails

import com.shahbaz.flightblackbox.FbbReportDetails
import com.shahbaz.flightblackbox.FbbReportSearchMatch
import com.shahbaz.flightblackbox.FbbReportTextChunk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Suspended storage boundary; Android supplies IO dispatch, tests control completion order. */
internal interface ReportDetailsDataSource {
    suspend fun details(sessionId: String): FbbReportDetails?
    suspend fun chunk(sessionId: String, offsetBytes: Long): FbbReportTextChunk?
    suspend fun search(sessionId: String, query: String): List<FbbReportSearchMatch>
    suspend fun delete(sessionId: String): Boolean
}

/** Main-thread-confined report requests, with independent cancellation for metadata, text and search. */
internal class ReportDetailsPresenter(
    private val scope: CoroutineScope,
    private val source: ReportDetailsDataSource,
    private val onOpened: (String) -> Unit = {},
    private val onDeleted: (String, Boolean) -> Unit = { _, _ -> },
) {
    private val mutableState = MutableStateFlow(ReportDetailsUiState())
    val state = mutableState.asStateFlow()
    private var metadataJob: Job? = null
    private var textJob: Job? = null
    private var searchJob: Job? = null
    private var deleteJob: Job? = null

    fun load(sessionId: String) {
        selectSession(sessionId)
        if (deleteJob?.isActive == true) return
        metadataJob?.cancel()
        mutableState.update { it.copy(busy = true) }
        metadataJob = scope.launch {
            try {
                val report = source.details(sessionId)
                currentCoroutineContext().ensureActive()
                if (report == null) {
                    textJob?.cancel()
                    searchJob?.cancel()
                    mutableState.value = ReportDetailsUiState(sessionId = sessionId)
                } else {
                    mutableState.update { it.copy(report = report, busy = false) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                mutableState.update { it.copy(busy = false, message = "Report could not be loaded") }
            }
        }
    }

    fun open(sessionId: String) {
        selectSession(sessionId)
        if (deleteJob?.isActive == true) return
        textJob?.cancel()
        searchJob?.cancel()
        mutableState.update {
            it.copy(loadingText = true, loadedReportText = "", nextReportOffsetBytes = null,
                searchQuery = "", searchMatches = emptyList())
        }
        readChunk(sessionId, 0L, append = false)
    }

    fun loadMore() {
        val current = state.value
        val sessionId = current.sessionId ?: return
        val offset = current.nextReportOffsetBytes ?: return
        // Reserve the page synchronously, before launch, so repeated taps cannot read it twice.
        if (current.loadingText || deleteJob?.isActive == true) return
        mutableState.update { it.copy(loadingText = true) }
        readChunk(sessionId, offset, append = true)
    }

    fun search(query: String) {
        val sessionId = state.value.sessionId ?: return
        if (deleteJob?.isActive == true) return
        searchJob?.cancel()
        mutableState.update { it.copy(searchQuery = query, searchMatches = emptyList()) }
        if (query.isBlank()) return
        searchJob = scope.launch {
            try {
                // Avoid scanning an entire report for each intermediate keystroke.
                delay(SEARCH_DEBOUNCE_MILLIS)
                val matches = source.search(sessionId, query)
                currentCoroutineContext().ensureActive()
                mutableState.update { it.copy(searchMatches = matches) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                showMessage("Report search failed")
            }
        }
    }

    fun delete(sessionId: String) {
        if (state.value.sessionId != sessionId || deleteJob?.isActive == true) return
        metadataJob?.cancel()
        textJob?.cancel()
        searchJob?.cancel()
        mutableState.update { it.copy(busy = true, loadingText = false) }
        deleteJob = scope.launch {
            try {
                val deleted = source.delete(sessionId)
                currentCoroutineContext().ensureActive()
                if (deleted) {
                    mutableState.value = ReportDetailsUiState(sessionId = sessionId, message = "Report deleted")
                } else {
                    mutableState.update { it.copy(busy = false, message = "No reports were deleted") }
                }
                onDeleted(sessionId, deleted)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                mutableState.update { it.copy(busy = false, message = "Report deletion failed") }
            }
        }
    }

    fun showMessage(message: String?) {
        mutableState.update { it.copy(message = message) }
    }

    private fun selectSession(sessionId: String) {
        if (state.value.sessionId == sessionId) return
        metadataJob?.cancel()
        textJob?.cancel()
        searchJob?.cancel()
        deleteJob?.cancel()
        mutableState.value = ReportDetailsUiState(sessionId = sessionId)
    }

    private fun readChunk(sessionId: String, offset: Long, append: Boolean) {
        textJob = scope.launch {
            try {
                val chunk = source.chunk(sessionId, offset)
                currentCoroutineContext().ensureActive()
                if (chunk == null) {
                    mutableState.update {
                        it.copy(loadingText = false, nextReportOffsetBytes = null,
                            message = "Report file is no longer available")
                    }
                    return@launch
                }
                mutableState.update {
                    it.copy(
                        loadedReportText = if (append) it.loadedReportText + chunk.text else chunk.text,
                        nextReportOffsetBytes = chunk.nextOffsetBytes,
                        loadingText = false,
                    )
                }
                if (!append) onOpened(sessionId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                mutableState.update { it.copy(loadingText = false, message = "Report text could not be loaded") }
            }
        }
    }

    private companion object {
        const val SEARCH_DEBOUNCE_MILLIS = 200L
    }
}
