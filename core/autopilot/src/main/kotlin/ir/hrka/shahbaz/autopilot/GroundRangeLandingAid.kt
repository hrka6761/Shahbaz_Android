package ir.hrka.shahbaz.autopilot

import ir.hrka.shahbaz.flightcontracts.Quaterniond
import ir.hrka.shahbaz.flightcontracts.Vector3d
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max

/** Why a downward observation was not eligible for final-descent control. */
internal enum class GroundRangeRejection {
    MISSING,
    STALE_OR_FUTURE,
    LOW_QUALITY,
    EXCESSIVE_TILT,
    OUTSIDE_CONTROL_RANGE,
    TIMESTAMP_REGRESSION,
    DISCONTINUITY,
}

/** One deterministic decision from the landing-range handover state machine. */
internal data class GroundRangeLandingDecision(
    val state: LandingRangeAidState,
    val verticalDistanceMeters: Double? = null,
    val verticalVelocityMetersPerSecond: Double? = null,
    val targetVerticalDistanceMeters: Double? = null,
    val descentFeedForwardMetersPerSecond: Double = 0.0,
    val rejection: GroundRangeRejection? = null,
    val lossGraceExpired: Boolean = false,
) {
    /** True whenever current range, rather than pressure altitude, must own vertical position. */
    val controlsGroundRelativeHeight: Boolean
        get() = (state == LandingRangeAidState.ACQUIRING ||
            state == LandingRangeAidState.ACTIVE) &&
            verticalDistanceMeters != null && targetVerticalDistanceMeters != null

    val controlsFinalDescent: Boolean
        get() = state == LandingRangeAidState.ACTIVE &&
            targetVerticalDistanceMeters != null
}

/**
 * Conservative, allocation-free handover to range-only terminal height control.
 *
 * The first valid observation at or below the engagement ceiling immediately arrests the normal
 * descent while multiple distinct observations are acquired. Once active, the handover latches
 * through touchdown: pressure altitude can no longer become the landing-height reference.
 */
internal class GroundRangeLandingAid(
    private val config: AutopilotConfig,
) {
    private var active = false
    private var groundProximityLatched = false
    private var consecutiveAcceptedSamples = 0
    private var lastAcceptedObservedAtNanos: Long? = null
    private var lastAcceptedTimeUncertaintyNanos = 0L
    private var lastAcceptedVerticalDistanceMeters: Double? = null
    private var lastVerticalVelocityMetersPerSecond: Double? = null
    private var targetVerticalDistanceMeters: Double? = null
    private var targetObservedAtNanos: Long? = null
    private var targetClockNeedsRebase = false
    private var lastDescentFeedForwardMetersPerSecond = 0.0

    fun reset() {
        active = false
        groundProximityLatched = false
        consecutiveAcceptedSamples = 0
        lastAcceptedObservedAtNanos = null
        lastAcceptedTimeUncertaintyNanos = 0L
        lastAcceptedVerticalDistanceMeters = null
        lastVerticalVelocityMetersPerSecond = null
        targetVerticalDistanceMeters = null
        targetObservedAtNanos = null
        targetClockNeedsRebase = false
        lastDescentFeedForwardMetersPerSecond = 0.0
    }

    fun update(
        nowNanos: Long,
        observation: AutopilotGroundRangeObservation?,
        attitudeBodyToNed: Quaterniond,
        maximumTrajectoryLeadMeters: Double,
    ): GroundRangeLandingDecision {
        require(nowNanos >= 0L)
        require(maximumTrajectoryLeadMeters.isFinite() && maximumTrajectoryLeadMeters > 0.0)

        val validation = validateObservation(
            nowNanos = nowNanos,
            observation = observation,
            attitudeBodyToNed = attitudeBodyToNed,
        )
        if (validation.rejection != null) {
            expireAcquisitionIfNeeded(nowNanos)
            return unavailableDecision(
                nowNanos = nowNanos,
                rejection = validation.rejection,
            )
        }

        val verticalDistance = requireNotNull(validation.verticalDistanceMeters)
        val observedAt = requireNotNull(observation).observedAtNanos
        val priorObservedAt = lastAcceptedObservedAtNanos
        val isNewSample = priorObservedAt == null || observedAt > priorObservedAt
        val sampleGap = priorObservedAt != null &&
            observedAt - priorObservedAt > millisToNanos(config.groundRangeMaximumSampleGapMillis)
        // A stalled caller may never deliver an explicit missing observation. A source-time gap
        // still contains no valid descent evidence and must never become downward catch-up.
        if (active && sampleGap) targetClockNeedsRebase = true

        if (isNewSample) {
            val priorDistance = lastAcceptedVerticalDistanceMeters
            val sampleVelocity = if (priorObservedAt != null && priorDistance != null) {
                val elapsedSeconds = (observedAt - priorObservedAt) / NANOS_PER_SECOND
                if (elapsedSeconds > 0.0) {
                    (verticalDistance - priorDistance) / elapsedSeconds
                } else {
                    null
                }
            } else {
                null
            }
            val continuous = priorObservedAt != null &&
                observedAt - priorObservedAt <=
                millisToNanos(config.groundRangeMaximumSampleGapMillis)
            consecutiveAcceptedSamples = if (continuous) {
                consecutiveAcceptedSamples + 1
            } else {
                1
            }
            lastAcceptedObservedAtNanos = observedAt
            lastAcceptedTimeUncertaintyNanos = observation.timestampUncertaintyNanos
            lastAcceptedVerticalDistanceMeters = verticalDistance
            lastVerticalVelocityMetersPerSecond = sampleVelocity.takeIf { continuous }
        }

        if (!groundProximityLatched && verticalDistance > config.groundRangeEngageHeightMeters) {
            return GroundRangeLandingDecision(LandingRangeAidState.INACTIVE)
        }
        groundProximityLatched = true
        // Acquisition arrests descent at one fixed clearance. Replacing this hold target with
        // each raw range sample would turn optical noise into commanded vertical movement.
        if (targetVerticalDistanceMeters == null) targetVerticalDistanceMeters = verticalDistance

        if (!active) {
            if (
                consecutiveAcceptedSamples >= config.groundRangeRequiredConsecutiveSamples
            ) {
                active = true
                targetObservedAtNanos = observedAt
            } else {
                return GroundRangeLandingDecision(
                    state = LandingRangeAidState.ACQUIRING,
                    verticalDistanceMeters = verticalDistance,
                    verticalVelocityMetersPerSecond = lastVerticalVelocityMetersPerSecond,
                    targetVerticalDistanceMeters = targetVerticalDistanceMeters,
                )
            }
        }

        val previousTarget = requireNotNull(targetVerticalDistanceMeters)
        val priorTargetTimestamp = requireNotNull(targetObservedAtNanos)
        val rebasing = targetClockNeedsRebase
        val elapsedSeconds = if (
            isNewSample && !targetClockNeedsRebase && observedAt > priorTargetTimestamp
        ) {
            (observedAt - priorTargetTimestamp) / NANOS_PER_SECOND
        } else {
            0.0
        }
        val scheduledTarget = (previousTarget -
            config.finalDescentRateMetersPerSecond * elapsedSeconds).coerceAtLeast(
            config.touchdownGroundRangeMeters,
        )
        val leadLimitedTarget = max(
            scheduledTarget,
            verticalDistance - maximumTrajectoryLeadMeters,
        ).coerceAtLeast(config.touchdownGroundRangeMeters)
        if (isNewSample) {
            targetVerticalDistanceMeters = leadLimitedTarget
            targetObservedAtNanos = observedAt
            targetClockNeedsRebase = false
            lastDescentFeedForwardMetersPerSecond = if (
                leadLimitedTarget > config.touchdownGroundRangeMeters && !rebasing &&
                leadLimitedTarget <= scheduledTarget
            ) {
                config.finalDescentRateMetersPerSecond
            } else {
                0.0
            }
        }
        val targetDistance = requireNotNull(targetVerticalDistanceMeters)
        return GroundRangeLandingDecision(
            state = LandingRangeAidState.ACTIVE,
            verticalDistanceMeters = verticalDistance,
            verticalVelocityMetersPerSecond = lastVerticalVelocityMetersPerSecond,
            targetVerticalDistanceMeters = targetDistance,
            descentFeedForwardMetersPerSecond = if (targetClockNeedsRebase) 0.0 else
                lastDescentFeedForwardMetersPerSecond,
        )
    }

    private fun validateObservation(
        nowNanos: Long,
        observation: AutopilotGroundRangeObservation?,
        attitudeBodyToNed: Quaterniond,
    ): ObservationValidation {
        if (observation == null) return ObservationValidation(GroundRangeRejection.MISSING)
        // A repeated acquisition cannot gain freshness by presenting a smaller clock bound.
        val timeUncertainty = if (observation.observedAtNanos == lastAcceptedObservedAtNanos) {
            maxOf(observation.timestampUncertaintyNanos, lastAcceptedTimeUncertaintyNanos)
        } else observation.timestampUncertaintyNanos
        if (
            observation.observedAtNanos > nowNanos ||
            nowNanos - observation.observedAtNanos >
            millisToNanos(config.maximumGroundRangeAgeMillis) ||
            timeUncertainty >
            millisToNanos(config.maximumGroundRangeAgeMillis) -
            (nowNanos - observation.observedAtNanos)
        ) {
            return ObservationValidation(GroundRangeRejection.STALE_OR_FUTURE)
        }
        if (observation.signalQualityPercent < config.groundRangeMinimumQualityPercent) {
            return ObservationValidation(GroundRangeRejection.LOW_QUALITY)
        }
        if (observation.distanceMeters > config.groundRangeEngageHeightMeters) {
            return ObservationValidation(GroundRangeRejection.OUTSIDE_CONTROL_RANGE)
        }

        val bodyDownInNed = attitudeBodyToNed.normalized().rotate(Vector3d(0.0, 0.0, 1.0))
        val verticalProjection = bodyDownInNed.z
        if (verticalProjection < cos(config.groundRangeMaximumTiltRadians)) {
            return ObservationValidation(GroundRangeRejection.EXCESSIVE_TILT)
        }
        val verticalDistance = observation.distanceMeters * verticalProjection
        if (!verticalDistance.isFinite() || verticalDistance <= 0.0) {
            return ObservationValidation(GroundRangeRejection.EXCESSIVE_TILT)
        }

        val previousTimestamp = lastAcceptedObservedAtNanos
        val previousDistance = lastAcceptedVerticalDistanceMeters
        // A transport/store may present the same immutable sample across several controller
        // iterations. Reuse the projection accepted for that sample rather than letting a newer
        // attitude (or inconsistent duplicate payload) reinterpret old range data and move the
        // altitude target.
        if (
            previousTimestamp != null &&
            previousDistance != null &&
            observation.observedAtNanos == previousTimestamp
        ) {
            return ObservationValidation(verticalDistanceMeters = previousDistance)
        }
        if (previousTimestamp != null && observation.observedAtNanos < previousTimestamp) {
            return ObservationValidation(GroundRangeRejection.TIMESTAMP_REGRESSION)
        }
        if (
            previousTimestamp != null &&
            previousDistance != null &&
            observation.observedAtNanos > previousTimestamp
        ) {
            val elapsedSeconds = (observation.observedAtNanos - previousTimestamp) /
                NANOS_PER_SECOND
            val maximumChange = config.groundRangeJumpAllowanceMeters +
                config.groundRangeMaximumVerticalRateMetersPerSecond * elapsedSeconds
            if (abs(verticalDistance - previousDistance) > maximumChange) {
                return ObservationValidation(GroundRangeRejection.DISCONTINUITY)
            }
        }
        return ObservationValidation(verticalDistanceMeters = verticalDistance)
    }

    private fun expireAcquisitionIfNeeded(nowNanos: Long) {
        val lastAcceptedAt = lastAcceptedObservedAtNanos
        if (
            !active &&
            (lastAcceptedAt == null || nowNanos - lastAcceptedAt >
                millisToNanos(config.groundRangeMaximumSampleGapMillis))
        ) {
            consecutiveAcceptedSamples = 0
        }
    }

    private fun unavailableDecision(
        nowNanos: Long,
        rejection: GroundRangeRejection,
    ): GroundRangeLandingDecision {
        // Freeze trajectory time as soon as active ranging is lost. The first recovered sample
        // rebases this clock instead of converting the invalid interval into a downward catch-up.
        if (active) targetClockNeedsRebase = true
        val holdRequired = groundProximityLatched
        return GroundRangeLandingDecision(
            state = if (holdRequired) {
                LandingRangeAidState.HOLDING_FOR_VALID_RANGE
            } else {
                LandingRangeAidState.INACTIVE
            },
            rejection = rejection,
            lossGraceExpired = if (holdRequired) {
                lastAcceptedObservedAtNanos?.let { lastAccepted ->
                    nowNanos >= lastAccepted &&
                        nowNanos - lastAccepted > millisToNanos(config.groundRangeLossGraceMillis)
                } ?: true
            } else {
                false
            },
        )
    }

    private data class ObservationValidation(
        val rejection: GroundRangeRejection? = null,
        val verticalDistanceMeters: Double? = null,
    )
}

private fun millisToNanos(milliseconds: Long): Long =
    if (milliseconds > Long.MAX_VALUE / 1_000_000L) Long.MAX_VALUE else milliseconds * 1_000_000L

private const val NANOS_PER_SECOND = 1_000_000_000.0
