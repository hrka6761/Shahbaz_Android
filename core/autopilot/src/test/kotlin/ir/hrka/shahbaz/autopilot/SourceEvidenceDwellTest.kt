package ir.hrka.shahbaz.autopilot

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceEvidenceDwellTest {
    @Test
    fun `repeated snapshots cannot replace distinct observation time`() {
        val dwell = SourceEvidenceDwell()
        assertFalse(update(dwell, 1_000, 1_000))
        for (now in 1_100L..2_000L step 100L) assertFalse(update(dwell, now, 1_000))
        assertTrue(update(dwell, 2_100, 2_100))
    }

    @Test
    fun `unobserved loop outage and source outage restart confirmation`() {
        val loopGap = SourceEvidenceDwell()
        assertFalse(update(loopGap, 1_000, 1_000))
        assertFalse(update(loopGap, 2_000, 2_000))
        for (now in 2_100L..2_900L step 100L) assertFalse(update(loopGap, now, now))
        assertTrue(update(loopGap, 3_000, 3_000))

        val sourceGap = SourceEvidenceDwell()
        assertFalse(update(sourceGap, 1_000, 1_000))
        for (now in 1_100L..2_500L step 100L) assertFalse(update(sourceGap, now, 1_000))
        assertFalse(update(sourceGap, 2_600, 2_600))
    }

    @Test
    fun `invalid future or regressing evidence cannot extend confirmation`() {
        val dwell = SourceEvidenceDwell()
        assertFalse(update(dwell, 1_000, 1_000))
        assertFalse(update(dwell, 1_100, 1_200))
        assertFalse(update(dwell, 1_200, 1_100))
        assertFalse(update(dwell, 1_300, 1_000))
        assertFalse(update(dwell, 1_400, 1_400, eligible = false))
        assertFalse(update(dwell, 1_500, 1_500))
    }

    private fun update(
        dwell: SourceEvidenceDwell,
        now: Long,
        observed: Long,
        eligible: Boolean = true,
    ): Boolean = dwell.update(
        nowNanos = now * 1_000_000L,
        evidenceAtNanos = observed * 1_000_000L,
        eligible = eligible,
        durationNanos = 1_000_000_000L,
        maximumEvidenceGapNanos = 1_500_000_000L,
        maximumEvaluationGapNanos = 250_000_000L,
    )
}
