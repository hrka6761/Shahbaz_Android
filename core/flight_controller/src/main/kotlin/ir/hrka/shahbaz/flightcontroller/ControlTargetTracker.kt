package ir.hrka.shahbaz.flightcontroller

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt

/** Completion evidence belongs to a target value, not to heartbeat command sequence numbers. */
internal class ControlTargetTracker(private val config: FlightControllerConfig) {
    private var target: FlightControlSetpoint? = null
    private var firstEvidenceNanos: Long? = null
    private var latestEvidenceNanos: Long? = null
    private var sampleCount = 0
    private var reached = false

    fun reset() {
        target = null
        clearEvidence()
    }

    private fun clearEvidence() {
        firstEvidenceNanos = null
        latestEvidenceNanos = null
        sampleCount = 0
        reached = false
    }

    fun update(setpoint: FlightControlSetpoint, tracking: ControlTracking, estimate: VehicleStateEstimate): ControlTargetStatus {
        if (target != setpoint) {
            clearEvidence()
            target = setpoint
        }
        val scale = if (reached) config.targetReleaseToleranceMultiplier else 1.0
        fun inside(error: Double?, sigma: Double?, tolerance: Double): Boolean =
            error != null && sigma != null && abs(error) + config.targetConfidenceMultiplier * sigma <= tolerance * scale
        fun normSigma(horizontal: Double?, vertical: Double?): Double? =
            if (horizontal != null && vertical != null) sqrt(horizontal * horizontal + vertical * vertical) else null
        val attitudeOkay = inside(tracking.attitudeErrorRadians.norm(), estimate.attitudeStandardDeviationRadians,
            config.attitudeTargetToleranceRadians)
        val rateOkay = inside(tracking.rateErrorRadPerSecond.maxAbsComponent(), estimate.angularVelocityStandardDeviationRadPerSecond,
            config.rateTargetToleranceRadPerSecond)
        val horizontalSigma = estimate.horizontalPositionStandardDeviationMeters
        val horizontalVelocitySigma = estimate.horizontalVelocityStandardDeviationMetersPerSecond
        val verticalSigma = estimate.altitudeStandardDeviationMeters
        val verticalVelocitySigma = estimate.verticalVelocityStandardDeviationMetersPerSecond
        val rangeSigma = estimate.groundRangeStandardDeviationMeters
        val rangeVelocitySigma = estimate.groundRelativeVerticalVelocityStandardDeviationMetersPerSecond
        val withinBounds = when (setpoint) {
            is RateControlTarget -> rateOkay
            is AttitudeControlTarget -> attitudeOkay && rateOkay
            is AltitudeControlTarget -> inside(tracking.altitudeErrorMeters, verticalSigma, config.altitudeTargetToleranceMeters) &&
                inside(estimate.verticalVelocityMetersPerSecond?.minus(setpoint.verticalVelocityFeedForwardMetersPerSecond),
                    verticalVelocitySigma, config.velocityTargetToleranceMetersPerSecond)
            is PositionControlTarget -> inside(tracking.positionErrorNedMeters?.norm(), normSigma(horizontalSigma, verticalSigma),
                config.positionTargetToleranceMeters) && inside(estimate.localVelocityNedMetersPerSecond
                    ?.minus(setpoint.localVelocityFeedForwardNedMetersPerSecond)?.norm(),
                normSigma(horizontalVelocitySigma, verticalVelocitySigma), config.velocityTargetToleranceMetersPerSecond)
            is GroundRelativePositionControlTarget -> inside(tracking.positionErrorNedMeters?.norm(), normSigma(horizontalSigma, rangeSigma),
                config.positionTargetToleranceMeters) && inside(tracking.velocityErrorNedMetersPerSecond?.norm(),
                normSigma(horizontalVelocitySigma, rangeVelocitySigma), config.velocityTargetToleranceMetersPerSecond)
            is VelocityControlTarget -> inside(tracking.velocityErrorNedMetersPerSecond?.norm(),
                normSigma(horizontalVelocitySigma, verticalVelocitySigma), config.velocityTargetToleranceMetersPerSecond)
        }
        val yaw = when (setpoint) {
            is AltitudeControlTarget -> setpoint.yawNedRadians
            is PositionControlTarget -> setpoint.yawNedRadians
            is GroundRelativePositionControlTarget -> setpoint.yawNedRadians
            is VelocityControlTarget -> setpoint.yawNedRadians
            else -> null
        }
        val headingOkay = yaw == null || inside(
            ((yaw - estimate.attitudeBodyToNed.toEuler().yawRadians + PI) % (2.0 * PI) + 2.0 * PI) % (2.0 * PI) - PI,
            estimate.attitudeStandardDeviationRadians, config.attitudeTargetToleranceRadians,
        )
        val evidence = when (setpoint) {
            is RateControlTarget -> listOf(estimate.angularVelocityObservedAtNanos)
            is AttitudeControlTarget -> listOf(estimate.attitudeObservedAtNanos, estimate.angularVelocityObservedAtNanos)
            is AltitudeControlTarget -> listOf(estimate.altitudeObservedAtNanos, estimate.verticalVelocityObservedAtNanos)
            is PositionControlTarget -> listOf(estimate.positionObservedAtNanos, estimate.velocityObservedAtNanos)
            is GroundRelativePositionControlTarget -> listOf(estimate.horizontalPositionObservedAtNanos,
                estimate.horizontalVelocityObservedAtNanos, estimate.groundRangeObservedAtNanos,
                estimate.groundRelativeVerticalVelocityObservedAtNanos)
            is VelocityControlTarget -> listOf(estimate.velocityObservedAtNanos)
        }.let { if (yaw != null) it + estimate.attitudeObservedAtNanos else it }
        if (!withinBounds || !headingOkay || tracking.motorOutputSaturated || evidence.any { it == null }) {
            clearEvidence()
            return ControlTargetStatus.TRACKING
        }
        val stamp = evidence.filterNotNull().min()
        if (latestEvidenceNanos?.let { stamp < it } == true) clearEvidence()
        val maximumGapMillis = when (setpoint) {
            is RateControlTarget, is AttitudeControlTarget -> config.criticalSensorMaxAgeMillis
            is AltitudeControlTarget -> config.altitudeSensorMaxAgeMillis
            is GroundRelativePositionControlTarget -> maxOf(config.positionSensorMaxAgeMillis, config.groundRangeSensorMaxAgeMillis)
            else -> maxOf(config.positionSensorMaxAgeMillis, config.altitudeSensorMaxAgeMillis)
        }
        if (latestEvidenceNanos?.let { stamp - it > sensorMillisToNanos(maximumGapMillis) } == true) clearEvidence()
        if (latestEvidenceNanos == null || stamp > latestEvidenceNanos!!) {
            firstEvidenceNanos = firstEvidenceNanos ?: stamp
            latestEvidenceNanos = stamp
            sampleCount++
        }
        if (sampleCount >= config.targetMinimumSettledSamples &&
            stamp - requireNotNull(firstEvidenceNanos) >= sensorMillisToNanos(config.targetSettlingTimeMillis)) reached = true
        return if (reached) ControlTargetStatus.REACHED else ControlTargetStatus.TRACKING
    }
}
