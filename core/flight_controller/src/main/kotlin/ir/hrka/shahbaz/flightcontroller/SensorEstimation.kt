package ir.hrka.shahbaz.flightcontroller

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Explicit sensor models, in SI units. Defaults are conservative starting assumptions, not
 * calibration results. Acceleration spectral density is continuous white-noise power (m²/s³),
 * not a per-sample blend coefficient. Systematic floors must not be tuned away to pass a mission.
 */
data class StateEstimationConfig(
    val barometerStandardDeviationMeters: Double = 0.5,
    val locationStandardDeviationMeters: Double = 3.0,
    val locationVerticalStandardDeviationMeters: Double = 5.0,
    val rangeStandardDeviationMeters: Double = 0.03,
    val altitudeUncertaintyFloorMeters: Double = 0.05,
    val horizontalPositionUncertaintyFloorMeters: Double = 1.0,
    val groundRangeUncertaintyFloorMeters: Double = 0.01,
    val altitudeAccelerationSpectralDensity: Double = 2.0,
    val horizontalAccelerationSpectralDensity: Double = 1.0,
    val groundAccelerationSpectralDensity: Double = 0.5,
    val initialVelocityStandardDeviationMetersPerSecond: Double = 1.0,
    val innovationGateStandardDeviations: Double = 5.0,
    val gyroStandardDeviationRadPerSecond: Double = 0.01,
    val attitudeStandardDeviationRadians: Double = 1.0 * PI / 180.0,
    val attitudeCorrectionTimeConstantSeconds: Double = 0.2,
    val gyroLowPassCutoffHertz: Double = 20.0,
    val derivativeLowPassCutoffHertz: Double = 5.0,
    val absoluteAttitudeMaxAgeMillis: Long = 500,
    val rangeAttitudeMaximumSkewMillis: Long = 100,
    /** Smooth proportional/integral feedback to zero inside the estimated one-sigma noise band. */
    val feedbackNoiseBandStandardDeviations: Double = 1.0,
    /** Raw specific force is not gravity in a manoeuvre; fallback requires explicit calibration. */
    val allowAccelerationMagneticFallback: Boolean = false,
) {
    init {
        require(listOf(
            barometerStandardDeviationMeters, locationStandardDeviationMeters,
            locationVerticalStandardDeviationMeters, rangeStandardDeviationMeters,
            altitudeUncertaintyFloorMeters, horizontalPositionUncertaintyFloorMeters,
            groundRangeUncertaintyFloorMeters, altitudeAccelerationSpectralDensity,
            horizontalAccelerationSpectralDensity, groundAccelerationSpectralDensity,
            initialVelocityStandardDeviationMetersPerSecond, innovationGateStandardDeviations,
            gyroStandardDeviationRadPerSecond, attitudeStandardDeviationRadians,
            attitudeCorrectionTimeConstantSeconds, gyroLowPassCutoffHertz,
            derivativeLowPassCutoffHertz,
        ).all { it.isFinite() && it > 0.0 })
        require(listOf(
            barometerStandardDeviationMeters, locationStandardDeviationMeters,
            locationVerticalStandardDeviationMeters, rangeStandardDeviationMeters,
            altitudeUncertaintyFloorMeters, horizontalPositionUncertaintyFloorMeters,
            groundRangeUncertaintyFloorMeters, initialVelocityStandardDeviationMetersPerSecond,
            gyroStandardDeviationRadPerSecond, attitudeStandardDeviationRadians,
        ).all { val variance = it * it; variance.isFinite() && variance > 0.0 }) {
            "Sensor standard deviations must produce finite, nonzero variances"
        }
        require(absoluteAttitudeMaxAgeMillis > 0 && rangeAttitudeMaximumSkewMillis > 0)
        require(feedbackNoiseBandStandardDeviations.isFinite() && feedbackNoiseBandStandardDeviations >= 0.0)
    }
}

/** State and covariance at the last accepted measurement time; publication never renews evidence. */
internal data class AxisEstimate(
    val position: Double,
    val velocity: Double?,
    val positionStandardDeviation: Double,
    val velocityStandardDeviation: Double?,
    val observedAtNanos: Long,
    val evidenceFresh: Boolean,
)

/**
 * Two-state [position, velocity] Kalman filter with a constant-velocity transition and white
 * acceleration process noise. Only this small linear model is claimed, not an aircraft EKF.
 * Innovation rejection leaves both state and accepted timestamp unchanged. Covariance prediction
 * uses the complete interval to the candidate acquisition, including skipped/rejected samples.
 */
internal class KinematicAxisFilter(
    private val accelerationSpectralDensity: Double,
    private val initialVelocitySigma: Double,
    private val uncertaintyFloor: Double,
    private val gateSigma: Double,
    private val maximumContinuousGapNanos: Long,
) {
    private var position = 0.0
    private var velocity = 0.0
    private var p00 = 0.0
    private var p01 = 0.0
    private var p11 = initialVelocitySigma * initialVelocitySigma
    private var acceptedAt: Long? = null
    private var processedAt: Long? = null
    private var hasVelocity = false
    private var acceptedTimeUncertaintyNanos = 0L

    fun reset() {
        position = 0.0
        velocity = 0.0
        p00 = 0.0
        p01 = 0.0
        p11 = initialVelocitySigma * initialVelocitySigma
        acceptedAt = null
        processedAt = null
        hasVelocity = false
        acceptedTimeUncertaintyNanos = 0L
    }

    fun update(value: Double, timestampNanos: Long, sigma: Double, timestampUncertaintyNanos: Long = 0L): Boolean {
        if (processedAt?.let { timestampNanos <= it } == true) return false
        processedAt = timestampNanos
        val measurementVariance = sigma * sigma
        if (!value.isFinite() || !sigma.isFinite() || sigma <= 0.0 ||
            !measurementVariance.isFinite() || measurementVariance <= 0.0) return false
        val timeSigmaSeconds = timestampUncertaintyNanos / 1e9
        val prior = acceptedAt
        if (prior == null) {
            // The aircraft's initial velocity is uncertain too. A delayed first observation
            // must not establish an artificially precise position/baseline before any fusion.
            val initialVariance = measurementVariance + timeSigmaSeconds * timeSigmaSeconds * p11
            if (!initialVariance.isFinite()) return false
            position = value
            p00 = initialVariance
            acceptedAt = timestampNanos
            acceptedTimeUncertaintyNanos = timestampUncertaintyNanos
            return true
        }
        val dt = (timestampNanos - prior) / 1_000_000_000.0
        val predictedPosition = position + velocity * dt
        val a = p00 + 2.0 * dt * p01 + dt * dt * p11 + accelerationSpectralDensity * dt * dt * dt / 3.0
        val b = p01 + dt * p11 + accelerationSpectralDensity * dt * dt / 2.0
        val c = p11 + accelerationSpectralDensity * dt
        // Clock uncertainty is position uncertainty proportional to velocity (including its error).
        val r = measurementVariance + timeSigmaSeconds * timeSigmaSeconds * (velocity * velocity + c)
        val innovation = value - predictedPosition
        val innovationVariance = a + r
        if (!innovationVariance.isFinite() || innovationVariance <= 0.0 ||
            innovation * innovation > gateSigma * gateSigma * innovationVariance) {
            return false
        }
        val k0 = a / innovationVariance
        val k1 = b / innovationVariance
        val correctedPosition = predictedPosition + k0 * innovation
        val correctedVelocity = velocity + k1 * innovation
        // Joseph covariance update avoids loss of positive definiteness by cancellation.
        val oneMinusK0 = 1.0 - k0
        val correctedP00 = max(0.0, oneMinusK0 * oneMinusK0 * a + k0 * k0 * r)
        val correctedP01 = oneMinusK0 * (b - k1 * a) + k0 * k1 * r
        val correctedP11 = max(0.0, c - 2.0 * k1 * b + k1 * k1 * a + k1 * k1 * r)
        if (!correctedPosition.isFinite() || !correctedVelocity.isFinite() ||
            !correctedP00.isFinite() || !correctedP01.isFinite() || !correctedP11.isFinite()) return false
        position = correctedPosition
        velocity = correctedVelocity
        p00 = correctedP00
        p01 = correctedP01
        p11 = correctedP11
        hasVelocity = timestampNanos - prior <= maximumContinuousGapNanos
        acceptedAt = timestampNanos
        acceptedTimeUncertaintyNanos = timestampUncertaintyNanos
        return true
    }

    /** Predict to the control epoch; the evidence time still identifies the accepted observation. */
    fun estimate(nowNanos: Long): AxisEstimate? {
        val stamp = acceptedAt ?: return null
        val age = max(0.0, (nowNanos - stamp) / 1_000_000_000.0)
        val ageNanos = nowNanos - stamp
        val positionVariance = p00 + 2.0 * age * p01 + age * age * p11 +
            accelerationSpectralDensity * age * age * age / 3.0
        val predictedPosition = position + velocity * age
        val positionSigma = sqrt(max(0.0, positionVariance) + uncertaintyFloor * uncertaintyFloor)
        val velocitySigma = sqrt(p11 + accelerationSpectralDensity * age)
        if (!predictedPosition.isFinite() || !positionSigma.isFinite() || !velocitySigma.isFinite()) return null
        return AxisEstimate(
            position = predictedPosition,
            velocity = velocity.takeIf { hasVelocity },
            positionStandardDeviation = positionSigma,
            velocityStandardDeviation = if (hasVelocity) velocitySigma else null,
            observedAtNanos = stamp,
            evidenceFresh = ageNanos >= 0 && ageNanos <= maximumContinuousGapNanos &&
                acceptedTimeUncertaintyNanos <= maximumContinuousGapNanos - ageNanos,
        )
    }
}

/** Sample-time low-pass derivative: held, duplicate, and reordered data are not differentiated. */
internal class SampleDerivative(private val cutoffHertz: Double) {
    private var value: Double? = null
    private var timestampNanos: Long? = null
    private var derivative = 0.0

    fun reset() {
        value = null
        timestampNanos = null
        derivative = 0.0
    }

    fun update(measurement: Double, observedAtNanos: Long?, maximumGapNanos: Long): Double {
        if (observedAtNanos == null) return 0.0
        val previous = timestampNanos
        if (previous != null && observedAtNanos <= previous) return derivative
        if (previous != null && observedAtNanos - previous <= maximumGapNanos) {
            val dt = (observedAtNanos - previous) / 1_000_000_000.0
            val raw = (measurement - requireNotNull(value)) / dt
            derivative += (1.0 - exp(-2.0 * PI * cutoffHertz * dt)) * (raw - derivative)
        } else {
            derivative = 0.0
        }
        value = measurement
        timestampNanos = observedAtNanos
        return derivative
    }
}

/** Continuous error dead zone defined by modeled uncertainty, with no discontinuous command step. */
internal fun noiseAwareError(error: Double, sigma: Double?, width: Double): Double {
    if (sigma == null || width == 0.0) return error
    return kotlin.math.sign(error) * max(0.0, abs(error) - width * sigma)
}
