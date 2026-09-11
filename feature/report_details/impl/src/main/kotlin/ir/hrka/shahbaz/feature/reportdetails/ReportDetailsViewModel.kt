package ir.hrka.shahbaz.feature.reportdetails

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.shahbaz.flightblackbox.FbbEventType
import com.shahbaz.flightblackbox.FbbPersistence
import com.shahbaz.flightblackbox.FbbReportDetails
import com.shahbaz.flightblackbox.FbbReportSearchMatch
import com.shahbaz.flightblackbox.FbbReportStatus
import com.shahbaz.flightblackbox.FlightBlackBox
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Metadata and the explicitly loaded text window for the selected report. */
data class ReportDetailsUiState(
    val sessionId: String? = null,
    val report: FbbReportDetails? = null,
    val loadedReportText: String = "",
    val nextReportOffsetBytes: Long? = null,
    val searchQuery: String = "",
    val searchMatches: List<FbbReportSearchMatch> = emptyList(),
    val busy: Boolean = false,
    val message: String? = null,
    val loadingText: Boolean = false,
)

/** Android storage/export adapter for the independently tested report request coordinator. */
class ReportDetailsViewModel(application: Application) : AndroidViewModel(application) {
    private val presenter = ReportDetailsPresenter(
        scope = viewModelScope,
        source = object : ReportDetailsDataSource {
            override suspend fun details(sessionId: String) = withContext(Dispatchers.IO) {
                FlightBlackBox.reports(application).getReportDetails(sessionId)
            }

            override suspend fun chunk(sessionId: String, offsetBytes: Long) = withContext(Dispatchers.IO) {
                FlightBlackBox.reports(application).readReportChunk(sessionId, offsetBytes = offsetBytes)
            }

            override suspend fun search(sessionId: String, query: String) = withContext(Dispatchers.IO) {
                FlightBlackBox.reports(application).searchReport(sessionId, query, maxMatches = 50)
            }

            override suspend fun delete(sessionId: String) = withContext(Dispatchers.IO) {
                val deleted = FlightBlackBox.reports(application).deleteReport(sessionId)
                // Audit with the completed storage action even if navigation cancels its UI result.
                FlightBlackBox.record(
                    type = FbbEventType.USER,
                    description = "Report details deleted one flight black box report",
                    metadata = mapOf("sessionId" to sessionId, "deleted" to if (deleted) 1 else 0),
                    persistence = FbbPersistence.IMPORTANT,
                )
                deleted
            }
        },
        onOpened = { sessionId ->
            FlightBlackBox.record(
                type = FbbEventType.UI,
                description = "Report details viewer opened",
                metadata = mapOf("sessionId" to sessionId),
            )
        },
    )

    val uiState = presenter.state

    fun loadReportDetails(sessionId: String) = presenter.load(sessionId)
    fun openReport(sessionId: String) = presenter.open(sessionId)
    fun loadMoreReportText() = presenter.loadMore()
    fun searchReport(query: String) = presenter.search(query)
    fun deleteReport(sessionId: String) = presenter.delete(sessionId)
    fun showMessage(message: String) = presenter.showMessage(message)
    fun clearMessage() = presenter.showMessage(null)

    fun reportFile(sessionId: String): File? =
        FlightBlackBox.reports(getApplication()).getReportFile(sessionId)

    /** File lookup, provider opening and streaming can all block; none run on the UI thread. */
    fun exportReport(sessionId: String, destination: Uri) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val source = reportFile(sessionId) ?: error("Report file is no longer available")
                    val output = getApplication<Application>().contentResolver.openOutputStream(destination)
                        ?: error("Could not open destination")
                    output.use { destinationStream ->
                        source.inputStream().use { it.copyTo(destinationStream) }
                    }
                }
                showMessage("Report exported")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                showMessage("Report export failed")
            }
        }
    }
}

/** Active reports remain protected independently by the storage layer. */
val FbbReportDetails.isActiveReport: Boolean
    get() = descriptor.active || descriptor.status == FbbReportStatus.ACTIVE
