package ir.hrka.shahbaz.feature.reports

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.shahbaz.flightblackbox.FbbEventType
import com.shahbaz.flightblackbox.FbbPersistence
import com.shahbaz.flightblackbox.FbbReportDetails
import com.shahbaz.flightblackbox.FbbReportStatus
import com.shahbaz.flightblackbox.FlightBlackBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/** Immutable report list, selection, and storage-operation feedback. */
data class ReportsUiState(
    val reports: List<FbbReportDetails> = emptyList(),
    val selectedSessionIds: Set<String> = emptySet(),
    val selectionMode: Boolean = false,
    val busy: Boolean = true,
    val message: String? = null,
)

/** Android lifecycle and IO adapter for report presentation. */
class ReportsViewModel(application: Application) : AndroidViewModel(application) {
    private val presenter = ReportsPresenter(
        scope = viewModelScope,
        source = object : ReportsDataSource {
            override suspend fun load(): List<FbbReportDetails> = withContext(Dispatchers.IO) {
                FlightBlackBox.reports(application).getAllReportDetails()
            }

            override suspend fun delete(sessionIds: Set<String>): Int = withContext(Dispatchers.IO) {
                val deleted = FlightBlackBox.reports(application).deleteReports(sessionIds)
                // Audit the mutation before cancellable delivery back to the screen.
                FlightBlackBox.record(
                    type = FbbEventType.USER,
                    description = "Reports deleted selected flight black box reports",
                    metadata = mapOf("count" to sessionIds.size, "deleted" to deleted),
                    persistence = FbbPersistence.IMPORTANT,
                )
                deleted
            }
        },
    )
    val uiState: StateFlow<ReportsUiState> = presenter.state

    init { refresh() }

    fun refresh() = presenter.refresh()
    fun enterSelectionMode(sessionId: String) = presenter.enterSelectionMode(sessionId)
    fun toggleReportSelection(sessionId: String) = presenter.toggleReportSelection(sessionId)
    fun setAllReportsSelected(selected: Boolean) = presenter.setAllReportsSelected(selected)
    fun clearSelection() = presenter.clearSelection()
    fun deleteSelectedReports() = presenter.deleteSelectedReports()
    fun clearMessage() = presenter.clearMessage()
}

/** Either active descriptor signal prevents selection; storage independently enforces deletion safety. */
val FbbReportDetails.isActiveReport: Boolean
    get() = descriptor.active || descriptor.status == FbbReportStatus.ACTIVE
