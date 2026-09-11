package ir.hrka.shahbaz.autopilot

/**
 * Confirms a condition over distinct source observations, not repeated executions of the loop.
 * Gaps in either observation delivery or control execution restart the confirmation window.
 */
internal class SourceEvidenceDwell {
    private var startedAtNanos: Long? = null
    private var lastEvidenceAtNanos: Long? = null
    private var lastEvaluatedAtNanos: Long? = null

    fun reset() {
        startedAtNanos = null
        lastEvidenceAtNanos = null
        lastEvaluatedAtNanos = null
    }

    fun update(
        nowNanos: Long,
        evidenceAtNanos: Long?,
        eligible: Boolean,
        durationNanos: Long,
        maximumEvidenceGapNanos: Long,
        maximumEvaluationGapNanos: Long,
    ): Boolean {
        if (!eligible || evidenceAtNanos == null || evidenceAtNanos > nowNanos) {
            reset()
            return false
        }
        val previousEvidence = lastEvidenceAtNanos
        val previousEvaluation = lastEvaluatedAtNanos
        if (previousEvidence != null && evidenceAtNanos < previousEvidence) {
            reset()
            return false
        }
        if (
            previousEvidence == null || previousEvaluation == null ||
            evidenceAtNanos - previousEvidence > maximumEvidenceGapNanos ||
            nowNanos - previousEvaluation > maximumEvaluationGapNanos
        ) {
            startedAtNanos = evidenceAtNanos
        }
        lastEvidenceAtNanos = evidenceAtNanos
        lastEvaluatedAtNanos = nowNanos
        return evidenceAtNanos - requireNotNull(startedAtNanos) >= durationNanos
    }
}
