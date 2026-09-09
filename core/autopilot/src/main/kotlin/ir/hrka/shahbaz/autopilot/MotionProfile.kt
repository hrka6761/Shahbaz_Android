package ir.hrka.shahbaz.autopilot

import kotlin.math.sqrt

/** One deterministic sample from a one-dimensional motion profile. */
internal data class MotionProfileSample(
    val positionMeters: Double,
    val velocityMetersPerSecond: Double,
    val complete: Boolean,
)

/**
 * Rest-to-rest motion over a non-negative distance with symmetric constant acceleration.
 *
 * The profile is trapezoidal when [maximumSpeedMetersPerSecond] can be reached and triangular
 * otherwise. This class is pure calculation: elapsed time is supplied by the caller and no
 * platform clock or Android type is used.
 */
internal class SymmetricMotionProfile(
    val distanceMeters: Double,
    val maximumSpeedMetersPerSecond: Double,
    val maximumAccelerationMetersPerSecondSquared: Double,
) {
    val durationSeconds: Double
    val peakSpeedMetersPerSecond: Double
    val accelerationDurationSeconds: Double
    val cruiseDurationSeconds: Double

    private val accelerationDistanceMeters: Double

    init {
        require(distanceMeters.isFinite() && distanceMeters >= 0.0) {
            "Distance must be finite and non-negative"
        }
        require(
            maximumSpeedMetersPerSecond.isFinite() &&
                maximumSpeedMetersPerSecond > 0.0,
        ) {
            "Maximum speed must be finite and positive"
        }
        require(
            maximumAccelerationMetersPerSecondSquared.isFinite() &&
                maximumAccelerationMetersPerSecondSquared > 0.0,
        ) {
            "Maximum acceleration must be finite and positive"
        }

        if (distanceMeters == 0.0) {
            durationSeconds = 0.0
            peakSpeedMetersPerSecond = 0.0
            accelerationDurationSeconds = 0.0
            cruiseDurationSeconds = 0.0
            accelerationDistanceMeters = 0.0
        } else {
            // Splitting the square root avoids overflowing distance * acceleration.
            val unconstrainedPeakSpeed =
                sqrt(distanceMeters) * sqrt(maximumAccelerationMetersPerSecondSquared)
            if (unconstrainedPeakSpeed <= maximumSpeedMetersPerSecond) {
                peakSpeedMetersPerSecond = unconstrainedPeakSpeed
                accelerationDurationSeconds =
                    sqrt(distanceMeters) / sqrt(maximumAccelerationMetersPerSecondSquared)
                cruiseDurationSeconds = 0.0
                accelerationDistanceMeters = distanceMeters / 2.0
            } else {
                peakSpeedMetersPerSecond = maximumSpeedMetersPerSecond
                accelerationDurationSeconds =
                    maximumSpeedMetersPerSecond / maximumAccelerationMetersPerSecondSquared
                accelerationDistanceMeters =
                    maximumSpeedMetersPerSecond * accelerationDurationSeconds / 2.0
                val cruiseDistanceMeters =
                    (distanceMeters - 2.0 * accelerationDistanceMeters).coerceAtLeast(0.0)
                cruiseDurationSeconds = cruiseDistanceMeters / maximumSpeedMetersPerSecond
            }
            durationSeconds = 2.0 * accelerationDurationSeconds + cruiseDurationSeconds
            require(
                durationSeconds.isFinite() &&
                    peakSpeedMetersPerSecond.isFinite() &&
                    accelerationDurationSeconds.isFinite() &&
                    cruiseDurationSeconds.isFinite() &&
                    accelerationDistanceMeters.isFinite(),
            ) {
                "Motion-profile parameters must produce finite derived values"
            }
        }
    }

    /** Samples position and forward velocity at a finite, non-negative elapsed time. */
    fun sample(elapsedSeconds: Double): MotionProfileSample {
        require(elapsedSeconds.isFinite() && elapsedSeconds >= 0.0) {
            "Elapsed time must be finite and non-negative"
        }
        if (distanceMeters == 0.0 || elapsedSeconds >= durationSeconds) {
            return MotionProfileSample(
                positionMeters = distanceMeters,
                velocityMetersPerSecond = 0.0,
                complete = true,
            )
        }

        if (elapsedSeconds <= accelerationDurationSeconds) {
            val velocity = maximumAccelerationMetersPerSecondSquared * elapsedSeconds
            return MotionProfileSample(
                positionMeters = velocity * elapsedSeconds / 2.0,
                velocityMetersPerSecond = velocity,
                complete = false,
            )
        }

        val decelerationStartedAtSeconds =
            accelerationDurationSeconds + cruiseDurationSeconds
        if (elapsedSeconds < decelerationStartedAtSeconds) {
            val cruiseElapsedSeconds = elapsedSeconds - accelerationDurationSeconds
            return MotionProfileSample(
                positionMeters = accelerationDistanceMeters +
                    peakSpeedMetersPerSecond * cruiseElapsedSeconds,
                velocityMetersPerSecond = peakSpeedMetersPerSecond,
                complete = false,
            )
        }

        // Calculate backward from the exact endpoint to retain symmetry and avoid accumulated error.
        val remainingSeconds = durationSeconds - elapsedSeconds
        val velocity = maximumAccelerationMetersPerSecondSquared * remainingSeconds
        return MotionProfileSample(
            positionMeters = (distanceMeters - velocity * remainingSeconds / 2.0)
                .coerceIn(0.0, distanceMeters),
            velocityMetersPerSecond = velocity.coerceAtLeast(0.0),
            complete = false,
        )
    }
}

/** One sample from the open-ended approach used before valid ground range is acquired. */
internal data class LandingApproachSample(
    val altitudeAboveOriginMeters: Double,
    /** Positive NED-down feed-forward speed. */
    val descentRateMetersPerSecond: Double,
)

/**
 * Produces a smoothly accelerated descent with no assumed destination-ground altitude.
 *
 * The caller uses pressure/local altitude only during this above-range approach and limits target
 * lead against the aircraft. The first accepted downward range at or below the engagement ceiling
 * replaces this schedule with ground-relative control.
 */
internal class LandingApproachDescentProfile(
    val initialAltitudeAboveOriginMeters: Double,
    val maximumDescentRateMetersPerSecond: Double,
    val maximumAccelerationMetersPerSecondSquared: Double,
) {
    private val accelerationDurationSeconds: Double

    init {
        require(initialAltitudeAboveOriginMeters.isFinite()) {
            "Initial altitude must be finite"
        }
        require(
            maximumDescentRateMetersPerSecond.isFinite() &&
                maximumDescentRateMetersPerSecond > 0.0,
        ) {
            "Maximum descent rate must be finite and positive"
        }
        require(
            maximumAccelerationMetersPerSecondSquared.isFinite() &&
                maximumAccelerationMetersPerSecondSquared > 0.0,
        ) {
            "Landing acceleration must be finite and positive"
        }

        accelerationDurationSeconds =
            maximumDescentRateMetersPerSecond / maximumAccelerationMetersPerSecondSquared
        require(accelerationDurationSeconds.isFinite())
    }

    /** Samples the ramp without inventing an absolute landing-surface altitude. */
    fun sample(elapsedSeconds: Double): LandingApproachSample {
        require(elapsedSeconds.isFinite() && elapsedSeconds >= 0.0) {
            "Elapsed time must be finite and non-negative"
        }
        val descentRate: Double
        val descentDistance: Double
        if (elapsedSeconds < accelerationDurationSeconds) {
            descentRate = maximumAccelerationMetersPerSecondSquared * elapsedSeconds
            descentDistance = 0.5 * maximumAccelerationMetersPerSecondSquared *
                elapsedSeconds * elapsedSeconds
        } else {
            descentRate = maximumDescentRateMetersPerSecond
            descentDistance =
                0.5 * maximumDescentRateMetersPerSecond * accelerationDurationSeconds +
                maximumDescentRateMetersPerSecond *
                (elapsedSeconds - accelerationDurationSeconds)
        }
        val altitude = initialAltitudeAboveOriginMeters - descentDistance
        require(altitude.isFinite()) { "Landing approach sample overflowed" }
        return LandingApproachSample(
            altitudeAboveOriginMeters = altitude,
            descentRateMetersPerSecond = descentRate,
        )
    }
}
