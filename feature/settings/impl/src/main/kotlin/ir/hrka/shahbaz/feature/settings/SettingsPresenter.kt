package ir.hrka.shahbaz.feature.settings

import com.shahbaz.flightblackbox.FbbReportStorageStats
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class SettingsSnapshot(
    val stats: FbbReportStorageStats,
    val errorCount: Int,
    val warningCount: Int,
)

/** Latest refresh wins, including when an older blocking storage call ignores cancellation. */
internal class SettingsPresenter(
    private val scope: CoroutineScope,
    private val load: suspend () -> SettingsSnapshot,
) {
    private val mutableState = MutableStateFlow(SettingsUiState())
    val state = mutableState.asStateFlow()
    private var refreshJob: Job? = null

    fun refresh() {
        refreshJob?.cancel()
        mutableState.update { it.copy(busy = true, message = null) }
        refreshJob = scope.launch {
            try {
                val snapshot = load()
                currentCoroutineContext().ensureActive()
                mutableState.update {
                    it.copy(stats = snapshot.stats, errorCount = snapshot.errorCount,
                        warningCount = snapshot.warningCount, busy = false)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                mutableState.update { it.copy(busy = false, message = "Report summary could not be loaded") }
            }
        }
    }
}
