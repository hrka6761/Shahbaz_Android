package ir.hrka.shahbaz.autopilot

import ir.hrka.shahbaz.flightcontracts.Quaterniond
import kotlin.math.PI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** State, safety-boundary, and rejection coverage for range-only terminal landing. */
class GroundRangeLandingAidTest {
    private val config = AutopilotConfig(
        groundRangeRequiredConsecutiveSamples = 3,
        touchdownGroundRangeMeters = 0.15,
    )

    @Test
    fun `replaying an acquisition cannot reduce its accepted timing uncertainty`() {
        val aid = GroundRangeLandingAid(config)
        val original = observation(1.5, 1_000.ms).copy(timestampUncertaintyNanos = 100.ms)
        assertEquals(LandingRangeAidState.ACQUIRING, decision(aid, 1_000.ms, original).state)
        val replay = decision(aid, 1_151.ms, original.copy(timestampUncertaintyNanos = 0L))
        assertEquals(GroundRangeRejection.STALE_OR_FUTURE, replay.rejection)
        assertFalse(replay.controlsGroundRelativeHeight)
    }

    @Test
    fun `a recovered range sample does not report a velocity across an unobserved gap`() {
        val aid = engagedAid()
        val recovered = decision(aid, 1_400.ms, observation(1.4, 1_400.ms))
        assertEquals(LandingRangeAidState.ACTIVE, recovered.state)
        assertNull(recovered.verticalVelocityMetersPerSecond)
        assertEquals(0.0, recovered.descentFeedForwardMetersPerSecond, 0.0)
        val next = decision(aid, 1_450.ms, observation(1.39, 1_450.ms))
        assertEquals(-0.2, next.verticalVelocityMetersPerSecond!!, 1e-9)
    }

    @Test
    fun `range clock uncertainty consumes freshness budget without overflow`() {
        val aid = GroundRangeLandingAid(config)
        val accepted = decision(aid, 1_000.ms, observation(1.5, 900.ms).copy(
            timestampUncertaintyNanos = 150.ms,
        ))
        assertEquals(LandingRangeAidState.ACQUIRING, accepted.state)
        listOf(151.ms, Long.MAX_VALUE).forEach { uncertainty ->
            val rejected = decision(aid, 1_000.ms, observation(1.5, 900.ms).copy(
                timestampUncertaintyNanos = uncertainty,
            ))
            assertEquals(GroundRangeRejection.STALE_OR_FUTURE, rejected.rejection)
            assertFalse(rejected.controlsGroundRelativeHeight)
        }
        assertThrows(IllegalArgumentException::class.java) {
            observation(1.5, 900.ms).copy(timestampUncertaintyNanos = -1L)
        }
    }

    @Test
    fun `first fresh sample at exactly two metres immediately transfers height ownership`() {
        val output = decision(
            GroundRangeLandingAid(config),
            now = 1_000.ms,
            observation = observation(2.0, 1_000.ms),
        )

        assertEquals(LandingRangeAidState.ACQUIRING, output.state)
        assertTrue(output.controlsGroundRelativeHeight)
        assertFalse(output.controlsFinalDescent)
        assertEquals(2.0, output.verticalDistanceMeters!!, TOLERANCE)
        assertEquals(2.0, output.targetVerticalDistanceMeters!!, TOLERANCE)
        assertEquals(0.0, output.descentFeedForwardMetersPerSecond, 0.0)
    }

    @Test
    fun `three distinct continuous samples engage and duplicate frames never count twice`() {
        val aid = GroundRangeLandingAid(config)
        val first = observation(1.50, 1_000.ms)

        assertEquals(
            LandingRangeAidState.ACQUIRING,
            decision(aid, 1_000.ms, first).state,
        )
        assertEquals(
            LandingRangeAidState.ACQUIRING,
            decision(aid, 1_010.ms, first).state,
        )
        assertEquals(
            LandingRangeAidState.ACQUIRING,
            decision(aid, 1_050.ms, observation(1.49, 1_050.ms)).state,
        )

        val engaged = decision(aid, 1_100.ms, observation(1.48, 1_100.ms))
        assertEquals(LandingRangeAidState.ACTIVE, engaged.state)
        assertTrue(engaged.controlsGroundRelativeHeight)
        assertTrue(engaged.controlsFinalDescent)
        assertEquals(1.50, engaged.targetVerticalDistanceMeters!!, TOLERANCE)
        assertEquals(-0.2, engaged.verticalVelocityMetersPerSecond!!, TOLERANCE)
    }

    @Test
    fun `active target descends from range only and stops at calibrated gear clearance`() {
        val aid = engagedAid()

        val advancing = decision(aid, 1_200.ms, observation(1.43, 1_200.ms))
        assertEquals(1.475, advancing.targetVerticalDistanceMeters!!, TOLERANCE)
        assertEquals(-0.5, advancing.verticalVelocityMetersPerSecond!!, TOLERANCE)
        assertEquals(
            config.finalDescentRateMetersPerSecond,
            advancing.descentFeedForwardMetersPerSecond,
            0.0,
        )

        // Continue with distinct observations; a multi-second callback gap is not descent time.
        var atClearance = advancing
        for (millis in 1_300..7_300 step 100) {
            val range = (1.43 - (millis - 1_200) / 1_000.0 * 0.25).coerceAtLeast(0.15)
            atClearance = decision(aid, millis.ms, observation(range, millis.ms), lead = 3.0)
        }
        assertEquals(
            config.touchdownGroundRangeMeters,
            atClearance.targetVerticalDistanceMeters!!,
            TOLERANCE,
        )
        assertEquals(0.0, atClearance.descentFeedForwardMetersPerSecond, 0.0)
        assertTrue(atClearance.controlsFinalDescent)
    }

    @Test
    fun `trajectory target cannot lead the measured surface by more than configured distance`() {
        val aid = engagedAid()

        var output = decision(aid, 1_200.ms, observation(1.40, 1_200.ms), lead = 0.10)
        for (millis in 1_300..5_100 step 100) {
            output = decision(aid, millis.ms, observation(1.40, millis.ms), lead = 0.10)
        }

        assertEquals(1.30, output.targetVerticalDistanceMeters!!, TOLERANCE)
        assertEquals(0.0, output.descentFeedForwardMetersPerSecond, 0.0)
    }

    @Test
    fun `duplicate timestamp cannot reinterpret range or advance target clock`() {
        val aid = engagedAid()
        val accepted = decision(aid, 1_200.ms, observation(1.43, 1_200.ms))

        val inconsistentDuplicate = decision(
            aid,
            now = 1_210.ms,
            observation = observation(1.30, 1_200.ms),
            attitude = Quaterniond.fromEuler(0.1, 0.0, 0.0),
        )

        assertEquals(
            accepted.verticalDistanceMeters!!,
            inconsistentDuplicate.verticalDistanceMeters!!,
            TOLERANCE,
        )
        assertEquals(
            accepted.targetVerticalDistanceMeters!!,
            inconsistentDuplicate.targetVerticalDistanceMeters!!,
            TOLERANCE,
        )
    }

    @Test
    fun `missing range is ignored before proximity and holds after first accepted sample`() {
        val highAid = GroundRangeLandingAid(config)
        val high = decision(highAid, 1_000.ms, null)
        assertEquals(LandingRangeAidState.INACTIVE, high.state)
        assertFalse(high.lossGraceExpired)
        assertFalse(high.controlsGroundRelativeHeight)

        val lowAid = GroundRangeLandingAid(config)
        decision(lowAid, 1_000.ms, observation(1.9, 1_000.ms))
        val low = decision(lowAid, 1_010.ms, null)
        assertEquals(LandingRangeAidState.HOLDING_FOR_VALID_RANGE, low.state)
        assertFalse(low.lossGraceExpired)
        assertEquals(GroundRangeRejection.MISSING, low.rejection)
        assertNull(low.targetVerticalDistanceMeters)
    }

    @Test
    fun `active sensor loss holds immediately and exposes grace expiry`() {
        val aid = engagedAid()

        val briefLoss = decision(aid, 1_200.ms, null)
        assertEquals(LandingRangeAidState.HOLDING_FOR_VALID_RANGE, briefLoss.state)
        assertFalse(briefLoss.lossGraceExpired)

        val prolongedLoss = decision(aid, 1_401.ms, null)
        assertEquals(LandingRangeAidState.HOLDING_FOR_VALID_RANGE, prolongedLoss.state)
        assertTrue(prolongedLoss.lossGraceExpired)
    }

    @Test
    fun `recovery rebases descent time instead of catching up through invalid interval`() {
        val aid = engagedAid()
        val beforeLoss = decision(aid, 1_200.ms, observation(1.43, 1_200.ms))
        assertEquals(1.475, beforeLoss.targetVerticalDistanceMeters!!, TOLERANCE)

        assertEquals(
            LandingRangeAidState.HOLDING_FOR_VALID_RANGE,
            decision(aid, 2_200.ms, null).state,
        )
        val recovered = decision(aid, 2_250.ms, observation(1.42, 2_250.ms))
        assertEquals(1.475, recovered.targetVerticalDistanceMeters!!, TOLERANCE)
        assertEquals(0.0, recovered.descentFeedForwardMetersPerSecond, 0.0)
        val duplicateRecovery = decision(aid, 2_251.ms, observation(1.42, 2_250.ms))
        assertEquals(0.0, duplicateRecovery.descentFeedForwardMetersPerSecond, 0.0)

        val resumed = decision(aid, 2_350.ms, observation(1.40, 2_350.ms))
        assertEquals(1.450, resumed.targetVerticalDistanceMeters!!, TOLERANCE)
    }

    @Test
    fun `source gap without missing callback cannot advance descent target`() {
        val aid = engagedAid()
        val before = decision(aid, 1_200.ms, observation(1.43, 1_200.ms))
        val afterGap = decision(aid, 3_200.ms, observation(1.42, 3_200.ms))
        assertEquals(before.targetVerticalDistanceMeters, afterGap.targetVerticalDistanceMeters)
        assertEquals(0.0, afterGap.descentFeedForwardMetersPerSecond, 0.0)
        val resumed = decision(aid, 3_300.ms, observation(1.41, 3_300.ms))
        assertEquals(before.targetVerticalDistanceMeters!! - 0.025, resumed.targetVerticalDistanceMeters!!, TOLERANCE)
    }

    @Test
    fun `acquisition range noise does not move arrested descent target`() {
        val aid = GroundRangeLandingAid(config)
        val first = decision(aid, 1_000.ms, observation(1.50, 1_000.ms))
        val second = decision(aid, 1_050.ms, observation(1.53, 1_050.ms))
        val third = decision(aid, 1_100.ms, observation(1.48, 1_100.ms))
        assertEquals(first.targetVerticalDistanceMeters, second.targetVerticalDistanceMeters)
        assertEquals(first.targetVerticalDistanceMeters, third.targetVerticalDistanceMeters)
    }

    @Test
    fun `acquisition restarts after sample gap and does not prematurely activate`() {
        val aid = GroundRangeLandingAid(config)
        decision(aid, 1_000.ms, observation(1.8, 1_000.ms))
        decision(aid, 1_050.ms, observation(1.79, 1_050.ms))

        val afterGap = decision(aid, 1_251.ms, observation(1.78, 1_251.ms))
        val second = decision(aid, 1_301.ms, observation(1.77, 1_301.ms))
        val third = decision(aid, 1_351.ms, observation(1.76, 1_351.ms))

        assertEquals(LandingRangeAidState.ACQUIRING, afterGap.state)
        assertEquals(LandingRangeAidState.ACQUIRING, second.state)
        assertEquals(LandingRangeAidState.ACTIVE, third.state)
    }

    @Test
    fun `every observation rejection is explicit and cannot own terminal height`() {
        val stale = decision(
            GroundRangeLandingAid(config),
            1_000.ms,
            observation(1.0, 700.ms),
        )
        val future = decision(
            GroundRangeLandingAid(config),
            1_000.ms,
            observation(1.0, 1_001.ms),
        )
        val lowQuality = decision(
            GroundRangeLandingAid(config),
            1_000.ms,
            observation(1.0, 1_000.ms, quality = 49),
        )
        val tilted = decision(
            GroundRangeLandingAid(config),
            1_000.ms,
            observation(1.0, 1_000.ms),
            attitude = Quaterniond.fromEuler(PI / 4.0, 0.0, 0.0),
        )
        val aboveRange = decision(
            GroundRangeLandingAid(config),
            1_000.ms,
            observation(2.000_001, 1_000.ms),
        )

        val discontinuousAid = GroundRangeLandingAid(config)
        decision(discontinuousAid, 1_000.ms, observation(1.8, 1_000.ms))
        val discontinuity = decision(
            discontinuousAid,
            1_050.ms,
            observation(1.0, 1_050.ms),
        )
        val regression = decision(
            discontinuousAid,
            1_060.ms,
            observation(1.8, 999.ms),
        )

        val results = listOf(
            stale to GroundRangeRejection.STALE_OR_FUTURE,
            future to GroundRangeRejection.STALE_OR_FUTURE,
            lowQuality to GroundRangeRejection.LOW_QUALITY,
            tilted to GroundRangeRejection.EXCESSIVE_TILT,
            aboveRange to GroundRangeRejection.OUTSIDE_CONTROL_RANGE,
            discontinuity to GroundRangeRejection.DISCONTINUITY,
            regression to GroundRangeRejection.TIMESTAMP_REGRESSION,
        )
        results.forEach { (result, expected) ->
            assertEquals(expected, result.rejection)
            assertFalse(result.controlsGroundRelativeHeight)
            assertFalse(result.controlsFinalDescent)
        }
    }

    @Test
    fun `tilt projection converts slant range into vertical height`() {
        val output = decision(
            GroundRangeLandingAid(config),
            1_000.ms,
            observation(2.0, 1_000.ms),
            attitude = Quaterniond.fromEuler(PI / 6.0, 0.0, 0.0),
        )

        assertEquals(2.0 * kotlin.math.cos(PI / 6.0), output.verticalDistanceMeters!!, TOLERANCE)
    }

    @Test
    fun `reset clears terminal handover latch and acquired trajectory`() {
        val aid = engagedAid()
        aid.reset()

        val output = decision(aid, 1_200.ms, null)

        assertEquals(LandingRangeAidState.INACTIVE, output.state)
        assertFalse(output.lossGraceExpired)
    }

    @Test
    fun `observation configuration and update reject every invalid boundary`() {
        listOf(Double.NaN, Double.NEGATIVE_INFINITY, 0.0, -0.1).forEach { distance ->
            assertThrows(IllegalArgumentException::class.java) {
                AutopilotGroundRangeObservation(distance, 100, 0L)
            }
        }
        listOf(-1, 101).forEach { quality ->
            assertThrows(IllegalArgumentException::class.java) {
                AutopilotGroundRangeObservation(1.0, quality, 0L)
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            AutopilotGroundRangeObservation(1.0, 100, -1L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            AutopilotConfig(groundRangeRequiredConsecutiveSamples = 1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            AutopilotConfig(touchdownGroundRangeMeters = 0.0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            AutopilotConfig(touchdownGroundRangeMeters = 2.0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            AutopilotConfig(
                touchdownGroundRangeMeters = 0.6,
                maximumTouchdownGroundRangeMeters = 0.5,
            )
        }

        val aid = GroundRangeLandingAid(config)
        assertThrows(IllegalArgumentException::class.java) {
            aid.update(-1L, null, Quaterniond.IDENTITY, 1.0)
        }
        listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY).forEach { lead ->
            assertThrows(IllegalArgumentException::class.java) {
                aid.update(0L, null, Quaterniond.IDENTITY, lead)
            }
        }
    }

    private fun engagedAid(): GroundRangeLandingAid = GroundRangeLandingAid(config).also { aid ->
        decision(aid, 1_000.ms, observation(1.50, 1_000.ms))
        decision(aid, 1_050.ms, observation(1.49, 1_050.ms))
        decision(aid, 1_100.ms, observation(1.48, 1_100.ms))
    }

    private fun decision(
        aid: GroundRangeLandingAid,
        now: Long,
        observation: AutopilotGroundRangeObservation?,
        attitude: Quaterniond = Quaterniond.IDENTITY,
        lead: Double = 3.0,
    ) = aid.update(
        nowNanos = now,
        observation = observation,
        attitudeBodyToNed = attitude,
        maximumTrajectoryLeadMeters = lead,
    )

    private fun observation(distance: Double, timestamp: Long, quality: Int = 100) =
        AutopilotGroundRangeObservation(distance, quality, timestamp)

    private val Int.ms: Long
        get() = this * 1_000_000L

    private companion object {
        const val TOLERANCE = 1e-9
    }
}
