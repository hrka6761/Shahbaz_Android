package ir.hrka.shahbaz.feature.settings

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.shahbaz.flightblackbox.FbbReportStorageStats
import com.shahbaz.flightblackbox.FlightBlackBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/** Last successful report summary plus current loading/error state. */
data class SettingsUiState(
    val stats: FbbReportStorageStats = FbbReportStorageStats(
        reportCount = 0,
        activeReportCount = 0,
        totalBytes = 0L,
    ),
    val errorCount: Int = 0,
    val warningCount: Int = 0,
    val busy: Boolean = false,
    val message: String? = null,
)

/** Android lifecycle and IO adapter for the diagnostics summary. */
class SettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val presenter = SettingsPresenter(viewModelScope) {
        withContext(Dispatchers.IO) {
            val reports = FlightBlackBox.reports(application)
            val details = reports.getAllReportDetails()
            SettingsSnapshot(
                stats = reports.storageStats(),
                errorCount = details.sumOf { it.errorCount },
                warningCount = details.sumOf { it.warningCount },
            )
        }
    }
    val uiState: StateFlow<SettingsUiState> = presenter.state

    init { refresh() }

    fun refresh() = presenter.refresh()
}
