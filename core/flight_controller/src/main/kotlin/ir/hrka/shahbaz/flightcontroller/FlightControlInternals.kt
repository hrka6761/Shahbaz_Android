package ir.hrka.shahbaz.flightcontroller

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

/** Feedback-cascade family used only to reset state across incompatible target transitions. */
internal enum class ControlKind {
    RATE,
    ATTITUDE,
    ALTITUDE,
    POSITION,
    GROUND_RELATIVE_POSITION,
    VELOCITY,
}

/** Returns the feedback-cascade family selected by this target. */
internal fun FlightControlSetpoint.controlKind(): ControlKind = when (this) {
    is RateControlTarget -> ControlKind.RATE
    is AttitudeControlTarget -> ControlKind.ATTITUDE
    is AltitudeControlTarget -> ControlKind.ALTITUDE
    is PositionControlTarget -> ControlKind.POSITION
    is GroundRelativePositionControlTarget -> ControlKind.GROUND_RELATIVE_POSITION
    is VelocityControlTarget -> ControlKind.VELOCITY
}

/** Internal output of one complete controller-cascade evaluation. */
internal data class ControllerComputation(
    /**
     * Exposes the controllerSetpoints value.
     */
    val controllerSetpoints: ControllerSetpoints,
    /**
     * Exposes the tracking value.
     */
    val tracking: ControlTracking,
)

/** Internal outer-loop result passed into attitude and rate control. */
internal data class PositionControllerResult(
    /**
     * Exposes the target value.
     */
    val target: AttitudeThrottleSetpoint,
    /**
     * Exposes the tracking value.
     */
    val tracking: ControlTracking,
)

/** Internal attitude/throttle target consumed by attitude and rate control. */
internal data class AttitudeThrottleSetpoint(
    /**
     * Exposes the attitude value.
     */
    val attitude: Quaterniond,
    /**
     * Exposes the bodyRates value.
     */
    val bodyRates: Vector3d?,
    /**
     * Exposes the throttle value.
     */
    val throttle: Double,
    /**
     * Exposes the yawRateFeedForward value.
     */
    val yawRateFeedForward: Double = 0.0,
)

/**
 * Bounded measurement/state estimator for the sensors currently available to Shahbaz.
 *
 * It accepts only fresh independently timestamped samples, never integrates the same gyroscope
 * sample twice, and estimates translational position/velocity with sample-time covariance filters
 * rather than raw finite differences. This is deliberately not a full inertial EKF.
 */
internal class StateEstimator(
    /**
     * Exposes the config value.
     */
    private val config: FlightControllerConfig,
) {
    private var attitudeBodyToNed = Quaterniond.IDENTITY
    private var attitudeObservedAtNanos: Long? = null
    private var lastGyroscopeTimestampNanos: Long? = null
    private var absoluteAttitudeObservedAtNanos: Long? = null
    private var lastAbsoluteProcessedAtNanos: Long? = null
    private var attitudePropagationValid = false
    private var absoluteAttitudeTimeUncertaintyNanos = 0L
    private var filteredGyroscope: Vector3d? = null
    private var attitudeSigma = config.estimation.attitudeStandardDeviationRadians
    private var gyroSigma = config.estimation.gyroStandardDeviationRadPerSecond
    private var selectedAltitudeSource: AltitudeSource? = null
    private var horizontalOriginSigma = 0.0
    private var altitudeOriginSigma = 0.0
    private val altitudeFilter = axisFilter(config.estimation.altitudeAccelerationSpectralDensity,
        config.estimation.altitudeUncertaintyFloorMeters, config.altitudeSensorMaxAgeMillis)
    private val northFilter = axisFilter(config.estimation.horizontalAccelerationSpectralDensity,
        config.estimation.horizontalPositionUncertaintyFloorMeters, config.positionSensorMaxAgeMillis)
    private val eastFilter = axisFilter(config.estimation.horizontalAccelerationSpectralDensity,
        config.estimation.horizontalPositionUncertaintyFloorMeters, config.positionSensorMaxAgeMillis)
    private val rangeFilter = axisFilter(config.estimation.groundAccelerationSpectralDensity,
        config.estimation.groundRangeUncertaintyFloorMeters, config.groundRangeSensorMaxAgeMillis)

    private fun axisFilter(noise: Double, floor: Double, ageMillis: Long) = KinematicAxisFilter(
        noise, config.estimation.initialVelocityStandardDeviationMetersPerSecond,
        floor, config.estimation.innovationGateStandardDeviations,
        sensorMillisToNanos(ageMillis),
    )

    private var originAltitudeMslMeters: Double? = null
    private var originAltitudeObservedAtNanos: Long? = null
    private var latestAltitudeAboveOriginMeters: Double? = null
    private var latestAltitudeTimestampNanos: Long? = null
    private var verticalVelocityMetersPerSecond: Double? = null
    private var verticalVelocityTimestampNanos: Long? = null

    private var originLocation: GeoPoint? = null
    private var originLocationObservedAtNanos: Long? = null
    private var latestHorizontalPositionNedMeters: Vector3d? = null
    private var latestLocationTimestampNanos: Long? = null
    private var horizontalVelocityNedMetersPerSecond: Vector3d? = null
    private var horizontalVelocityTimestampNanos: Long? = null

    private var latestHeightAboveGroundMeters: Double? = null
    private var latestGroundRangeTimestampNanos: Long? = null
    private var groundRelativeVerticalVelocityMetersPerSecond: Double? = null
    private var groundRelativeVerticalVelocityTimestampNanos: Long? = null

    /** Clears attitude, local origin, and differentiated velocity state. */
    fun reset() {
        altitudeFilter.reset()
        northFilter.reset()
        eastFilter.reset()
        rangeFilter.reset()
        selectedAltitudeSource = null
        horizontalOriginSigma = 0.0
        altitudeOriginSigma = 0.0
        filteredGyroscope = null
        absoluteAttitudeObservedAtNanos = null
        lastAbsoluteProcessedAtNanos = null
        attitudePropagationValid = false
        absoluteAttitudeTimeUncertaintyNanos = 0L
        attitudeSigma = config.estimation.attitudeStandardDeviationRadians
        gyroSigma = config.estimation.gyroStandardDeviationRadPerSecond
        attitudeBodyToNed = Quaterniond.IDENTITY
        attitudeObservedAtNanos = null
        lastGyroscopeTimestampNanos = null
        originAltitudeMslMeters = null
        originAltitudeObservedAtNanos = null
        latestAltitudeAboveOriginMeters = null
        latestAltitudeTimestampNanos = null
        verticalVelocityMetersPerSecond = null
        verticalVelocityTimestampNanos = null
        originLocation = null
        originLocationObservedAtNanos = null
        latestHorizontalPositionNedMeters = null
        latestLocationTimestampNanos = null
        horizontalVelocityNedMetersPerSecond = null
        horizontalVelocityTimestampNanos = null
        latestHeightAboveGroundMeters = null
        latestGroundRangeTimestampNanos = null
        groundRelativeVerticalVelocityMetersPerSecond = null
        groundRelativeVerticalVelocityTimestampNanos = null
    }

    /** Updates all observable states from fresh samples in [input]. */
    fun update(input: FlightControllerInput): VehicleStateEstimate {
        updateAttitude(input)
        updateAltitude(input)
        updateHorizontalPosition(input)
        updateGroundRange(input)
        publishKinematicState(input.timestampNanos)

        val fullPosition = if (
            latestHorizontalPositionNedMeters != null && latestAltitudeAboveOriginMeters != null
        ) {
            Vector3d(
                latestHorizontalPositionNedMeters!!.x,
                latestHorizontalPositionNedMeters!!.y,
                -latestAltitudeAboveOriginMeters!!,
            )
        } else {
            null
        }
        val fullVelocity = if (
            horizontalVelocityNedMetersPerSecond != null && verticalVelocityMetersPerSecond != null
        ) {
            Vector3d(
                horizontalVelocityNedMetersPerSecond!!.x,
                horizontalVelocityNedMetersPerSecond!!.y,
                -verticalVelocityMetersPerSecond!!,
            )
        } else {
            null
        }
        val positionTimestamp = if (fullPosition != null) {
            minOf(requireNotNull(latestLocationTimestampNanos), requireNotNull(latestAltitudeTimestampNanos))
        } else {
            null
        }
        val velocityTimestamp = if (fullVelocity != null) {
            minOf(
                requireNotNull(horizontalVelocityTimestampNanos),
                requireNotNull(verticalVelocityTimestampNanos),
            )
        } else {
            null
        }
        val gyro = input.phone.angularVelocityBodyRadPerSecond.freshAt(
            input.timestampNanos,
            config.criticalSensorMaxAgeMillis,
        )
        val altitudeUncertainty = altitudeFilter.estimate(input.timestampNanos)
        val northUncertainty = northFilter.estimate(input.timestampNanos)
        val eastUncertainty = eastFilter.estimate(input.timestampNanos)
        val rangeUncertainty = rangeFilter.estimate(input.timestampNanos)
        val absoluteAttitudeFresh = absoluteAttitudeObservedAtNanos?.let {
            val age = input.timestampNanos - it
            val budget = sensorMillisToNanos(config.estimation.absoluteAttitudeMaxAgeMillis)
            age >= 0 && age <= budget && absoluteAttitudeTimeUncertaintyNanos <= budget - age
        } == true
        val altitudeFresh = altitudeUncertainty?.evidenceFresh == true
        val horizontalFresh = northUncertainty?.evidenceFresh == true && eastUncertainty?.evidenceFresh == true
        val rangeFresh = rangeUncertainty?.evidenceFresh == true
        return VehicleStateEstimate(
            localReference = LocalNavigationReference(
                horizontalOrigin = originLocation,
                horizontalOriginObservedAtNanos = originLocationObservedAtNanos,
                altitudeOriginAboveMeanSeaLevelMeters = originAltitudeMslMeters,
                altitudeOriginObservedAtNanos = originAltitudeObservedAtNanos,
            ),
            attitudeBodyToNed = attitudeBodyToNed,
            angularVelocityBodyRadPerSecond = filteredGyroscope.takeIf { gyro != null },
            localPositionNedMeters = fullPosition,
            localVelocityNedMetersPerSecond = fullVelocity,
            horizontalPositionNedMeters = latestHorizontalPositionNedMeters,
            horizontalVelocityNedMetersPerSecond = horizontalVelocityNedMetersPerSecond,
            altitudeAboveOriginMeters = latestAltitudeAboveOriginMeters,
            verticalVelocityMetersPerSecond = verticalVelocityMetersPerSecond,
            heightAboveGroundMeters = latestHeightAboveGroundMeters,
            groundRelativeVerticalVelocityMetersPerSecond =
                groundRelativeVerticalVelocityMetersPerSecond,
            attitudeObservedAtNanos = attitudeObservedAtNanos.takeIf { absoluteAttitudeFresh && attitudePropagationValid },
            angularVelocityObservedAtNanos = lastGyroscopeTimestampNanos.takeIf { gyro != null },
            altitudeObservedAtNanos = latestAltitudeTimestampNanos.takeIf { altitudeFresh },
            verticalVelocityObservedAtNanos = verticalVelocityTimestampNanos.takeIf { altitudeFresh },
            positionObservedAtNanos = positionTimestamp.takeIf { altitudeFresh && horizontalFresh },
            velocityObservedAtNanos = velocityTimestamp.takeIf { altitudeFresh && horizontalFresh },
            horizontalPositionObservedAtNanos = latestLocationTimestampNanos.takeIf { horizontalFresh },
            horizontalVelocityObservedAtNanos = horizontalVelocityTimestampNanos.takeIf { horizontalFresh },
            groundRangeObservedAtNanos = latestGroundRangeTimestampNanos.takeIf { rangeFresh },
            groundRelativeVerticalVelocityObservedAtNanos =
                groundRelativeVerticalVelocityTimestampNanos.takeIf { rangeFresh },
            altitudeStandardDeviationMeters = altitudeUncertainty?.positionStandardDeviation?.let {
                sqrt(it * it + altitudeOriginSigma * altitudeOriginSigma)
            },
            verticalVelocityStandardDeviationMetersPerSecond = altitudeUncertainty?.velocityStandardDeviation,
            horizontalPositionStandardDeviationMeters = if (northUncertainty != null && eastUncertainty != null) {
                sqrt(northUncertainty.positionStandardDeviation.pow(2) +
                    eastUncertainty.positionStandardDeviation.pow(2) + 2.0 * horizontalOriginSigma.pow(2))
            } else null,
            horizontalVelocityStandardDeviationMetersPerSecond = if (
                northUncertainty?.velocityStandardDeviation != null && eastUncertainty?.velocityStandardDeviation != null
            ) sqrt(northUncertainty.velocityStandardDeviation.pow(2) + eastUncertainty.velocityStandardDeviation.pow(2)) else null,
            groundRangeStandardDeviationMeters = rangeUncertainty?.positionStandardDeviation,
            groundRelativeVerticalVelocityStandardDeviationMetersPerSecond = rangeUncertainty?.velocityStandardDeviation,
            attitudeStandardDeviationRadians = attitudeSigma.takeIf { absoluteAttitudeFresh },
            angularVelocityStandardDeviationRadPerSecond = gyroSigma.takeIf { gyro != null },
        )
    }

    /** Predict slow measurements to the loop epoch without creating new sensor evidence. */
    private fun publishKinematicState(now: Long) {
        altitudeFilter.estimate(now)?.let {
            latestAltitudeAboveOriginMeters = it.position - requireNotNull(originAltitudeMslMeters)
            verticalVelocityMetersPerSecond = it.velocity
        }
        val north = northFilter.estimate(now)
        val east = eastFilter.estimate(now)
        if (north != null && east != null) {
            latestHorizontalPositionNedMeters = Vector3d(north.position, east.position, 0.0)
            horizontalVelocityNedMetersPerSecond = if (north.velocity != null && east.velocity != null)
                Vector3d(north.velocity, east.velocity, 0.0) else null
        }
        rangeFilter.estimate(now)?.let {
            latestHeightAboveGroundMeters = it.position.takeIf { height -> height > 0.0 }
            groundRelativeVerticalVelocityMetersPerSecond = it.velocity
        }
    }

    /** Updates fused/fallback attitude and integrates each new gyroscope sample at most once. */
    private fun updateAttitude(input: FlightControllerInput) {
        val now = input.timestampNanos
        val absolute = input.phone.attitudeBodyToNed.freshAt(now, config.criticalSensorMaxAgeMillis)
            ?: fallbackAttitude(input)
        val gyro = input.phone.angularVelocityBodyRadPerSecond.freshAt(
            now,
            config.criticalSensorMaxAgeMillis,
        )
        val priorGyro = lastGyroscopeTimestampNanos
        if (gyro != null && (priorGyro == null || gyro.timestampNanos > priorGyro)) {
            gyroSigma = gyro.standardDeviation ?: config.estimation.gyroStandardDeviationRadPerSecond
            val dt = priorGyro?.let { (gyro.timestampNanos - it) / 1_000_000_000.0 }
            val contiguous = dt != null && gyro.timestampNanos - priorGyro!! <=
                sensorMillisToNanos(config.criticalSensorMaxAgeMillis)
            if (priorGyro != null && !contiguous) attitudePropagationValid = false
            filteredGyroscope = if (contiguous && filteredGyroscope != null) {
                filteredGyroscope!! + (gyro.value - filteredGyroscope!!) *
                    (1.0 - exp(-2.0 * PI * config.estimation.gyroLowPassCutoffHertz * dt!!))
            } else gyro.value
            if (contiguous && attitudeObservedAtNanos != null && attitudePropagationValid) {
                // Integrate only uncovered time. Never shrink a missing-data interval into 20 ms.
                val integrationStart = maxOf(priorGyro!!, attitudeObservedAtNanos!!)
                val integrationDt = max(0.0, (gyro.timestampNanos - integrationStart) / 1_000_000_000.0)
                attitudeBodyToNed = (
                    attitudeBodyToNed * Quaterniond.fromAngularVelocity(gyro.value, integrationDt)
                    ).normalized()
                attitudeObservedAtNanos = maxOf(attitudeObservedAtNanos!!, gyro.timestampNanos)
                attitudeSigma = sqrt(attitudeSigma * attitudeSigma + gyroSigma * gyroSigma * integrationDt * integrationDt)
            }
            lastGyroscopeTimestampNanos = gyro.timestampNanos
        }
        if (absolute != null && lastAbsoluteProcessedAtNanos?.let { absolute.timestampNanos <= it } != true) {
            lastAbsoluteProcessedAtNanos = absolute.timestampNanos
            val sigma = max(config.estimation.attitudeStandardDeviationRadians,
                absolute.standardDeviation ?: config.estimation.attitudeStandardDeviationRadians)
            if (absoluteAttitudeObservedAtNanos == null) {
                attitudeBodyToNed = absolute.value.normalized()
                attitudeObservedAtNanos = absolute.timestampNanos
                absoluteAttitudeObservedAtNanos = absolute.timestampNanos
                attitudeSigma = sigma
                attitudePropagationValid = true
                absoluteAttitudeTimeUncertaintyNanos = absolute.timestampUncertaintyNanos
                return
            }
            // Bring the delayed absolute observation forward to the propagated attitude time with
            // the available current rate. A bounded skew and enlarged uncertainty limit this
            // approximation; this is not an out-of-sequence inertial measurement smoother.
            val priorEpoch = attitudeObservedAtNanos ?: absolute.timestampNanos
            val comparisonEpoch = maxOf(priorEpoch, absolute.timestampNanos)
            val skew = (comparisonEpoch - absolute.timestampNanos) / 1e9
            val forwardDt = (comparisonEpoch - priorEpoch) / 1e9
            if (maxOf(skew, forwardDt) > config.criticalSensorMaxAgeMillis / 1_000.0) return
            val alignedAbsolute = absolute.value * Quaterniond.fromAngularVelocity(gyro?.value ?: Vector3d.ZERO, skew)
            val alignedPrior = attitudeBodyToNed * Quaterniond.fromAngularVelocity(gyro?.value ?: Vector3d.ZERO, forwardDt)
            var error = (alignedPrior.inverse() * alignedAbsolute).normalized()
            if (error.w < 0.0) error = Quaterniond(-error.w, -error.x, -error.y, -error.z)
            val rotationError = Vector3d(error.x, error.y, error.z) * 2.0
            val innovationSigma = sqrt(attitudeSigma * attitudeSigma + sigma * sigma +
                gyroSigma * gyroSigma * (skew + forwardDt + absolute.timestampUncertaintyNanos / 1e9).pow(2))
            if (rotationError.norm() <= config.estimation.innovationGateStandardDeviations * innovationSigma) {
                val correctionDt = (absolute.timestampNanos - absoluteAttitudeObservedAtNanos!!) / 1e9
                val alpha = 1.0 - exp(-correctionDt / config.estimation.attitudeCorrectionTimeConstantSeconds)
                attitudeBodyToNed = (alignedPrior * Quaterniond.fromAxisAngle(
                    rotationError, rotationError.norm() * alpha)).normalized()
                attitudeObservedAtNanos = comparisonEpoch
                absoluteAttitudeObservedAtNanos = absolute.timestampNanos
                attitudeSigma = max(sigma, attitudeSigma * (1.0 - alpha))
                attitudePropagationValid = true
                absoluteAttitudeTimeUncertaintyNanos = absolute.timestampUncertaintyNanos
            }
        }
    }

    /** Builds tilt-compensated magnetic-NED attitude when no fused attitude sample exists. */
    private fun fallbackAttitude(input: FlightControllerInput): TimedSensorValue<Quaterniond>? {
        if (!config.estimation.allowAccelerationMagneticFallback) return null
        val acceleration = input.phone.accelerationBodyMps2.freshAt(
            input.timestampNanos,
            config.criticalSensorMaxAgeMillis,
        ) ?: return null
        val magnetic = input.phone.magneticFieldBodyMicroTesla.freshAt(
            input.timestampNanos,
            config.criticalSensorMaxAgeMillis,
        ) ?: return null
        val accelerationMagnitude = acceleration.value.norm()
        val magneticMagnitude = magnetic.value.norm()
        if (accelerationMagnitude !in 4.0..15.0 || magneticMagnitude !in 5.0..100.0) return null

        val downBody = (-acceleration.value).normalized()
        val magneticHorizontal = magnetic.value - downBody * magnetic.value.dot(downBody)
        if (magneticHorizontal.norm() < 1e-6) return null
        val northBody = magneticHorizontal.normalized()
        val eastBody = downBody.cross(northBody).normalized()
        val attitude = Quaterniond.fromRotationMatrix(
            doubleArrayOf(
                northBody.x, northBody.y, northBody.z,
                eastBody.x, eastBody.y, eastBody.z,
                downBody.x, downBody.y, downBody.z,
            ),
        )
        return TimedSensorValue(
            value = attitude,
            timestampNanos = minOf(acceleration.timestampNanos, magnetic.timestampNanos),
            // Acceleration/magnetic fallback is less observable than Android's fused attitude.
            standardDeviation = config.estimation.attitudeStandardDeviationRadians * 3.0,
            timestampUncertaintyNanos = saturatingSensorTimeAdd(maxOf(acceleration.timestampUncertaintyNanos,
                magnetic.timestampUncertaintyNanos), abs(acceleration.timestampNanos - magnetic.timestampNanos)),
        )
    }

    /** Updates altitude and vertical velocity from the preferred fresh absolute-altitude source. */
    private fun updateAltitude(input: FlightControllerInput) {
        val observation = altitudeObservation(input) ?: return
        if (!altitudeFilter.update(observation.value, observation.timestampNanos,
                observation.standardDeviation ?: config.estimation.barometerStandardDeviationMeters,
                observation.timestampUncertaintyNanos)) return
        val filtered = altitudeFilter.estimate(input.timestampNanos) ?: return
        if (originAltitudeMslMeters == null) {
            originAltitudeMslMeters = filtered.position
            originAltitudeObservedAtNanos = filtered.observedAtNanos
            altitudeOriginSigma = filtered.positionStandardDeviation
        }
        latestAltitudeAboveOriginMeters = filtered.position - requireNotNull(originAltitudeMslMeters)
        latestAltitudeTimestampNanos = filtered.observedAtNanos
        verticalVelocityMetersPerSecond = filtered.velocity
        verticalVelocityTimestampNanos = filtered.observedAtNanos.takeIf { filtered.velocity != null }
    }

    /** Selects one fresh MSL-altitude observation in deterministic priority order. */
    private fun altitudeObservation(input: FlightControllerInput): TimedSensorValue<Double>? {
        val now = input.timestampNanos
        fun observation(source: AltitudeSource): TimedSensorValue<Double>? = when (source) {
            AltitudeSource.BOARD_PRESSURE -> input.external.pressurePascal
                .freshAt(now, config.altitudeSensorMaxAgeMillis)?.let {
                    pressureObservation(it.value.toDouble(), it.timestampNanos, it.standardDeviation,
                        it.timestampUncertaintyNanos)
                }
            AltitudeSource.BOARD_ALTITUDE -> input.external.altitudeAboveMeanSeaLevelMeters
                .freshAt(now, config.altitudeSensorMaxAgeMillis)
            AltitudeSource.PHONE_PRESSURE -> input.phone.pressureHectopascal
                .freshAt(now, config.altitudeSensorMaxAgeMillis)?.let {
                    pressureObservation(it.value * 100.0, it.timestampNanos,
                        it.standardDeviation?.times(100.0), it.timestampUncertaintyNanos)
                }
            AltitudeSource.LOCATION -> input.phone.location
                .freshAt(now, config.positionSensorMaxAgeMillis)?.let { location ->
                    location.value.altitudeAboveMeanSeaLevelMeters?.let {
                        TimedSensorValue(it, location.timestampNanos,
                            location.value.verticalAccuracyMeters ?: config.estimation.locationVerticalStandardDeviationMeters,
                            location.timestampUncertaintyNanos)
                    }
                }
        }
        // A reset defines the altitude datum. A source outage must become stale, not silently
        // substitute GNSS/phone pressure with an unrelated datum or QNH offset during flight.
        selectedAltitudeSource?.let { return observation(it) }
        for (source in AltitudeSource.entries) {
            observation(source)?.let {
                selectedAltitudeSource = source
                return it
            }
        }
        return null
    }

    private fun pressureObservation(pressurePa: Double, stamp: Long, sigmaPa: Double?, timeUncertainty: Long): TimedSensorValue<Double>? {
        if (!pressurePa.isFinite() || pressurePa <= 0.0) return null
        val ratio = pressurePa / (config.qnhHectopascal * 100.0)
        val sensitivity = 44_330.0 * 0.19029495718363465 / (config.qnhHectopascal * 100.0) *
            ratio.pow(0.19029495718363465 - 1.0)
        val altitude = pressureAltitudeMeters(pressurePa, config.qnhHectopascal)
        val sigma = sigmaPa?.let { it * sensitivity } ?: config.estimation.barometerStandardDeviationMeters
        if (!altitude.isFinite() || !sigma.isFinite() || sigma <= 0.0) return null
        return TimedSensorValue(altitude, stamp, sigma, timeUncertainty)
    }

    /** Updates independent local horizontal position/velocity covariance filters. */
    private fun updateHorizontalPosition(input: FlightControllerInput) {
        val location = input.phone.location.freshAt(
            input.timestampNanos,
            config.positionSensorMaxAgeMillis,
        ) ?: return
        val latestTimestamp = latestLocationTimestampNanos
        if (latestTimestamp != null && location.timestampNanos <= latestTimestamp) return
        val sigma = location.standardDeviation ?: config.estimation.locationStandardDeviationMeters
        if (!(sigma * sigma).isFinite() || sigma * sigma <= 0.0) return
        val current = localHorizontalNedFromOrigin(originLocation ?: location.value, location.value)
        val timeSigma = location.timestampUncertaintyNanos
        northFilter.update(current.x, location.timestampNanos, sigma, timeSigma)
        eastFilter.update(current.y, location.timestampNanos, sigma, timeSigma)
        val north = northFilter.estimate(input.timestampNanos) ?: return
        val east = eastFilter.estimate(input.timestampNanos) ?: return
        if (originLocation == null) {
            originLocation = location.value
            originLocationObservedAtNanos = location.timestampNanos
            horizontalOriginSigma = maxOf(north.positionStandardDeviation, east.positionStandardDeviation)
        }
        latestHorizontalPositionNedMeters = Vector3d(north.position, east.position, 0.0)
        latestLocationTimestampNanos = minOf(north.observedAtNanos, east.observedAtNanos)
        horizontalVelocityNedMetersPerSecond = if (north.velocity != null && east.velocity != null) {
            Vector3d(north.velocity, east.velocity, 0.0)
        } else null
        horizontalVelocityTimestampNanos = latestLocationTimestampNanos.takeIf { horizontalVelocityNedMetersPerSecond != null }
    }

    /**
     * Projects each new downward slant range onto NED-down and filters only range samples.
     * Pressure altitude is deliberately absent from this path.
     */
    private fun updateGroundRange(input: FlightControllerInput) {
        val observation = input.external.downwardRangeMeters.freshAt(
            input.timestampNanos,
            config.groundRangeSensorMaxAgeMillis,
        ) ?: return
        val latestTimestamp = latestGroundRangeTimestampNanos
        if (latestTimestamp != null && observation.timestampNanos <= latestTimestamp) return

        val attitudeTime = attitudeObservedAtNanos ?: return
        val skew = abs(attitudeTime - observation.timestampNanos)
        if (skew > sensorMillisToNanos(config.estimation.rangeAttitudeMaximumSkewMillis)) return
        if (absoluteAttitudeObservedAtNanos?.let {
                input.timestampNanos - it > sensorMillisToNanos(config.estimation.absoluteAttitudeMaxAgeMillis)
            } != false) return

        val bodyDownInNed = attitudeBodyToNed.rotate(Vector3d(0.0, 0.0, 1.0))
        val verticalProjection = bodyDownInNed.z
        if (verticalProjection < cos(config.groundRangeMaximumTiltRadians)) return
        val height = observation.value * verticalProjection
        if (!height.isFinite() || height <= 0.0) return

        val rangeSigma = observation.standardDeviation ?: config.estimation.rangeStandardDeviationMeters
        val projectionSigma = observation.value * sqrt(max(0.0, 1.0 - verticalProjection * verticalProjection)) *
            (attitudeSigma + (filteredGyroscope?.norm() ?: 0.0) * skew / 1e9)
        val sigma = sqrt((rangeSigma * verticalProjection).pow(2) + projectionSigma.pow(2))
        if (!rangeFilter.update(height, observation.timestampNanos, sigma,
                observation.timestampUncertaintyNanos)) return
        val filtered = rangeFilter.estimate(input.timestampNanos) ?: return
        latestHeightAboveGroundMeters = filtered.position.takeIf { it > 0.0 } ?: return
        latestGroundRangeTimestampNanos = filtered.observedAtNanos
        groundRelativeVerticalVelocityMetersPerSecond = filtered.velocity
        groundRelativeVerticalVelocityTimestampNanos = filtered.observedAtNanos.takeIf { filtered.velocity != null }
    }

    /** Converts WGS-84 fixes to local horizontal NED meters for short distances. */
    private fun localHorizontalNedFromOrigin(origin: GeoPoint, location: GeoPoint): Vector3d {
        val earthRadiusMeters = 6_378_137.0
        val dLat = (location.latitudeDegrees - origin.latitudeDegrees) * PI / 180.0
        val longitudeDeltaDegrees = normalizeLongitudeDeltaDegrees(
            location.longitudeDegrees - origin.longitudeDegrees,
        )
        val dLon = longitudeDeltaDegrees * PI / 180.0
        val meanLat = (location.latitudeDegrees + origin.latitudeDegrees) * 0.5 * PI / 180.0
        return Vector3d(
            x = dLat * earthRadiusMeters,
            y = dLon * earthRadiusMeters * cos(meanLat),
            z = 0.0,
        )
    }

    /** Normalizes longitude deltas so local position remains continuous across the antimeridian. */
    private fun normalizeLongitudeDeltaDegrees(deltaDegrees: Double): Double =
        ((deltaDegrees + 180.0) % 360.0 + 360.0) % 360.0 - 180.0
}

/** Position/velocity controller that produces a body attitude and collective throttle. */
internal class PositionController(
    /**
     * Exposes the config value.
     */
    private val config: FlightControllerConfig,
) {
    private var velocityIntegral = Vector3d.ZERO
    private val velocityDerivatives = List(3) { SampleDerivative(config.estimation.derivativeLowPassCutoffHertz) }

    /** Clears velocity-integral and derivative history. */
    fun reset() {
        velocityIntegral = Vector3d.ZERO
        velocityDerivatives.forEach { it.reset() }
    }

    /** Converts local position error into a bounded velocity target, attitude, and throttle. */
    fun update(
        setpoint: PositionControlTarget,
        estimate: VehicleStateEstimate,
        dtSeconds: Double,
        allowIntegral: Boolean = true,
    ): PositionControllerResult {
        val position = requireNotNull(estimate.localPositionNedMeters)
        val velocity = requireNotNull(estimate.localVelocityNedMetersPerSecond)
        val positionError = setpoint.localPositionNedMeters - position
        val velocitySetpoint = constrainVelocitySetpoint(
            setpoint.localVelocityFeedForwardNedMetersPerSecond +
                componentMultiply(positionFeedback(positionError, estimate.horizontalPositionStandardDeviationMeters,
                    estimate.altitudeStandardDeviationMeters), config.positionGains),
        )
        return velocityToAttitudeTarget(
            velocitySetpoint = velocitySetpoint,
            measuredVelocity = velocity,
            yawNedRadians = setpoint.yawNedRadians,
            yawRateFeedForwardRadPerSecond = setpoint.yawRateFeedForwardRadPerSecond,
            estimate = estimate,
            dtSeconds = dtSeconds,
            positionError = positionError,
            allowIntegral = allowIntegral,
        )
    }

    /**
     * Holds horizontal position while closing the vertical loops exclusively from ground range.
     */
    fun updateGroundRelative(
        setpoint: GroundRelativePositionControlTarget,
        estimate: VehicleStateEstimate,
        dtSeconds: Double,
        allowIntegral: Boolean = true,
    ): PositionControllerResult {
        val horizontalPosition = requireNotNull(estimate.horizontalPositionNedMeters)
        val horizontalVelocity = requireNotNull(estimate.horizontalVelocityNedMetersPerSecond)
        val heightAboveGround = requireNotNull(estimate.heightAboveGroundMeters)
        // The first accepted range can arrest descent immediately. Until a second distinct sample
        // yields a range-derived rate, zero is the conservative damping observation; pressure
        // velocity is never substituted.
        val heightRate = estimate.groundRelativeVerticalVelocityMetersPerSecond ?: 0.0
        val heightError = setpoint.heightAboveGroundMeters - heightAboveGround
        val positionError = Vector3d(
            setpoint.horizontalPositionNedMeters.x - horizontalPosition.x,
            setpoint.horizontalPositionNedMeters.y - horizontalPosition.y,
            -heightError,
        )
        val velocitySetpoint = constrainVelocitySetpoint(
            positionFeedback(positionError, estimate.horizontalPositionStandardDeviationMeters,
                estimate.groundRangeStandardDeviationMeters).let { feedback ->
            Vector3d(
                feedback.x * config.positionGains.x,
                feedback.y * config.positionGains.y,
                setpoint.descentRateFeedForwardMetersPerSecond +
                    feedback.z * config.positionGains.z,
            ) },
        )
        return velocityToAttitudeTarget(
            velocitySetpoint = velocitySetpoint,
            measuredVelocity = Vector3d(
                horizontalVelocity.x,
                horizontalVelocity.y,
                -heightRate,
            ),
            yawNedRadians = setpoint.yawNedRadians,
            yawRateFeedForwardRadPerSecond = setpoint.yawRateFeedForwardRadPerSecond,
            estimate = estimate,
            dtSeconds = dtSeconds,
            positionError = positionError,
            allowIntegral = allowIntegral,
            groundRelative = true,
        )
    }

    /** Converts a local NED velocity target into attitude and throttle. */
    fun updateVelocity(
        setpoint: VelocityControlTarget,
        estimate: VehicleStateEstimate,
        dtSeconds: Double,
        allowIntegral: Boolean = true,
    ): PositionControllerResult = velocityToAttitudeTarget(
        velocitySetpoint = constrainVelocitySetpoint(setpoint.localVelocityNedMetersPerSecond),
        measuredVelocity = requireNotNull(estimate.localVelocityNedMetersPerSecond),
        yawNedRadians = setpoint.yawNedRadians,
        yawRateFeedForwardRadPerSecond = setpoint.yawRateFeedForwardRadPerSecond,
        estimate = estimate,
        dtSeconds = dtSeconds,
        positionError = null,
        allowIntegral = allowIntegral,
    )

    /** Controls altitude without inventing unavailable horizontal position or velocity. */
    fun updateAltitude(
        setpoint: AltitudeControlTarget,
        estimate: VehicleStateEstimate,
        dtSeconds: Double,
        allowIntegral: Boolean = true,
    ): PositionControllerResult {
        val altitude = requireNotNull(estimate.altitudeAboveOriginMeters)
        val verticalVelocity = requireNotNull(estimate.verticalVelocityMetersPerSecond)
        val altitudeError = setpoint.altitudeAboveOriginMeters - altitude
        val positionErrorNed = Vector3d(0.0, 0.0, -altitudeError)
        val velocitySetpointNed = constrainVelocitySetpoint(
            Vector3d(
                0.0,
                0.0,
                -setpoint.verticalVelocityFeedForwardMetersPerSecond +
                    noiseAwareError(positionErrorNed.z, estimate.altitudeStandardDeviationMeters,
                        config.estimation.feedbackNoiseBandStandardDeviations) * config.positionGains.z,
            ),
        )
        val result = velocityToAttitudeTarget(
            velocitySetpoint = velocitySetpointNed,
            measuredVelocity = Vector3d(0.0, 0.0, -verticalVelocity),
            yawNedRadians = setpoint.yawNedRadians,
            yawRateFeedForwardRadPerSecond = setpoint.yawRateFeedForwardRadPerSecond,
            estimate = estimate,
            dtSeconds = dtSeconds,
            positionError = positionErrorNed,
            allowIntegral = allowIntegral,
        )
        return result.copy(
            tracking = result.tracking.copy(
                positionErrorNedMeters = null,
                altitudeErrorMeters = altitudeError,
            ),
        )
    }

    /** Runs velocity PID with derivative-on-measurement and conditional anti-windup. */
    private fun velocityToAttitudeTarget(
        velocitySetpoint: Vector3d,
        measuredVelocity: Vector3d,
        yawNedRadians: Double?,
        yawRateFeedForwardRadPerSecond: Double,
        estimate: VehicleStateEstimate,
        dtSeconds: Double,
        positionError: Vector3d?,
        allowIntegral: Boolean,
        groundRelative: Boolean = false,
    ): PositionControllerResult {
        val rawVelocityError = velocitySetpoint - measuredVelocity
        val verticalSigma = if (groundRelative) estimate.groundRelativeVerticalVelocityStandardDeviationMetersPerSecond
            else estimate.verticalVelocityStandardDeviationMetersPerSecond
        val velocityError = positionFeedback(rawVelocityError,
            estimate.horizontalVelocityStandardDeviationMetersPerSecond, verticalSigma)
        val horizontalStamp = estimate.horizontalVelocityObservedAtNanos ?: estimate.velocityObservedAtNanos
        val verticalStamp = if (groundRelative) estimate.groundRelativeVerticalVelocityObservedAtNanos
            else estimate.verticalVelocityObservedAtNanos ?: estimate.velocityObservedAtNanos
        val measuredAcceleration = Vector3d(
            velocityDerivatives[0].update(measuredVelocity.x, horizontalStamp, sensorMillisToNanos(config.positionSensorMaxAgeMillis)),
            velocityDerivatives[1].update(measuredVelocity.y, horizontalStamp, sensorMillisToNanos(config.positionSensorMaxAgeMillis)),
            velocityDerivatives[2].update(measuredVelocity.z, verticalStamp, sensorMillisToNanos(
                if (groundRelative) config.groundRangeSensorMaxAgeMillis else config.altitudeSensorMaxAgeMillis)),
        )
        val accelerationDemand = componentMultiply(velocityError, config.velocityGains.proportional) +
            velocityIntegral -
            componentMultiply(measuredAcceleration, config.velocityGains.derivative)

        val rawRoll = accelerationDemand.y / STANDARD_GRAVITY
        val rawPitch = -accelerationDemand.x / STANDARD_GRAVITY
        val rawThrottle = config.hoverThrottle - accelerationDemand.z / STANDARD_GRAVITY * 0.5
        val horizontalSaturated = abs(rawRoll) > config.maxTiltRadians || abs(rawPitch) > config.maxTiltRadians
        val verticalPushesHigh = rawThrottle >= config.maximumFlyingThrottle && velocityError.z < 0.0
        val verticalPushesLow = rawThrottle <= config.minimumFlyingThrottle && velocityError.z > 0.0

        if (allowIntegral) {
            val increment = componentMultiply(velocityError, config.velocityGains.integral) * dtSeconds
            velocityIntegral = Vector3d(
                x = if (horizontalSaturated) velocityIntegral.x else velocityIntegral.x + increment.x,
                y = if (horizontalSaturated) velocityIntegral.y else velocityIntegral.y + increment.y,
                z = if (verticalPushesHigh || verticalPushesLow) velocityIntegral.z else velocityIntegral.z + increment.z,
            ).clampAbs(config.velocityGains.integralLimit)
        }

        val yaw = yawNedRadians ?: estimate.attitudeBodyToNed.toEuler().yawRadians
        return PositionControllerResult(
            target = AttitudeThrottleSetpoint(
                attitude = Quaterniond.fromEuler(
                    rollRadians = rawRoll.coerceIn(-config.maxTiltRadians, config.maxTiltRadians),
                    pitchRadians = rawPitch.coerceIn(-config.maxTiltRadians, config.maxTiltRadians),
                    yawRadians = yaw,
                ),
                bodyRates = null,
                throttle = rawThrottle.coerceIn(
                    config.minimumFlyingThrottle,
                    config.maximumFlyingThrottle,
                ),
                yawRateFeedForward = yawRateFeedForwardRadPerSecond,
            ),
            tracking = ControlTracking(
                positionErrorNedMeters = positionError,
                velocityErrorNedMetersPerSecond = rawVelocityError,
                altitudeErrorMeters = positionError?.let { -it.z },
            ),
        )
    }

    private fun positionFeedback(error: Vector3d, horizontalSigma: Double?, verticalSigma: Double?): Vector3d {
        val width = config.estimation.feedbackNoiseBandStandardDeviations
        return Vector3d(noiseAwareError(error.x, horizontalSigma, width),
            noiseAwareError(error.y, horizontalSigma, width), noiseAwareError(error.z, verticalSigma, width))
    }

    /** Constrains horizontal speed magnitude and asymmetric NED vertical rates. */
    private fun constrainVelocitySetpoint(value: Vector3d): Vector3d {
        val horizontalNorm = sqrt(value.x * value.x + value.y * value.y)
        val horizontalScale = if (horizontalNorm > config.maximumHorizontalVelocityMetersPerSecond) {
            config.maximumHorizontalVelocityMetersPerSecond / horizontalNorm
        } else {
            1.0
        }
        return Vector3d(
            x = value.x * horizontalScale,
            y = value.y * horizontalScale,
            z = value.z.coerceIn(
                -config.maximumClimbRateMetersPerSecond,
                config.maximumDescentRateMetersPerSecond,
            ),
        )
    }
}

/** Quaternion attitude controller producing body-rate setpoints. */
internal class AttitudeController(
    /**
     * Exposes the config value.
     */
    private val config: FlightControllerConfig,
) {
    private val gains = config.attitudeGains.asVector()

    /** Returns shortest small-angle error from [currentAttitude] to [desiredAttitude]. */
    fun error(currentAttitude: Quaterniond, desiredAttitude: Quaterniond): Vector3d {
        var error = (currentAttitude.inverse() * desiredAttitude).normalized()
        if (error.w < 0.0) {
            error = Quaterniond(-error.w, -error.x, -error.y, -error.z)
        }
        return Vector3d(error.x, error.y, error.z) * 2.0
    }

    /** Converts attitude error and yaw feed-forward into bounded body rates. */
    fun update(
        currentAttitude: Quaterniond,
        desiredAttitude: Quaterniond,
        yawRateFeedForward: Double,
    ): Vector3d {
        val feedback = componentMultiply(error(currentAttitude, desiredAttitude), gains)
        return Vector3d(
            feedback.x,
            feedback.y,
            feedback.z + yawRateFeedForward,
        ).clampAbs(config.maxBodyRateRadPerSecond)
    }
}

/** Angular-rate PID with derivative-on-measurement and saturation-aware conditional integration. */
internal class RateController(
    /**
     * Exposes the config value.
     */
    private val config: FlightControllerConfig,
) {
    private var integral = Vector3d.ZERO
    private val rateDerivatives = List(3) { SampleDerivative(config.estimation.derivativeLowPassCutoffHertz) }
    private var fallbackTimestampNanos = 0L

    /** Clears integral and measured-rate derivative history. */
    fun reset() {
        integral = Vector3d.ZERO
        rateDerivatives.forEach { it.reset() }
        fallbackTimestampNanos = 0L
    }

    /** Computes normalized body torque from desired and measured body rates. */
    fun update(
        rateSetpoint: Vector3d,
        measuredRates: Vector3d,
        dtSeconds: Double,
        allowIntegral: Boolean,
        measurementTimestampNanos: Long? = null,
    ): Vector3d {
        val error = rateSetpoint - measuredRates
        fallbackTimestampNanos += (dtSeconds * 1e9).toLong()
        val stamp = measurementTimestampNanos ?: fallbackTimestampNanos
        val gap = sensorMillisToNanos(config.criticalSensorMaxAgeMillis)
        val angularAcceleration = Vector3d(rateDerivatives[0].update(measuredRates.x, stamp, gap),
            rateDerivatives[1].update(measuredRates.y, stamp, gap), rateDerivatives[2].update(measuredRates.z, stamp, gap))
        val unconstrained = componentMultiply(error, config.rateGains.proportional) +
            integral -
            componentMultiply(angularAcceleration, config.rateGains.derivative) +
            componentMultiply(rateSetpoint, config.rateGains.feedForward)

        if (allowIntegral) {
            val largeErrorScale = Vector3d(
                integralScale(error.x),
                integralScale(error.y),
                integralScale(error.z),
            )
            val integrableError = Vector3d(
                conditionalError(error.x, unconstrained.x),
                conditionalError(error.y, unconstrained.y),
                conditionalError(error.z, unconstrained.z),
            )
            integral = (
                integral + componentMultiply(
                    componentMultiply(integrableError, config.rateGains.integral),
                    largeErrorScale,
                ) * dtSeconds
                ).clampAbs(config.rateGains.integralLimit)
        }
        return unconstrained.clampAbs(Vector3d(1.0, 1.0, 1.0))
    }

    /** Reduces integration smoothly for very large rate error, matching PX4's safety behavior. */
    private fun integralScale(error: Double): Double {
        val normalized = error / (400.0 * PI / 180.0)
        return max(0.0, 1.0 - normalized * normalized)
    }

    /** Blocks integration that would push an already saturated torque farther outward. */
    private fun conditionalError(error: Double, output: Double): Double = when {
        output >= 1.0 && error > 0.0 -> 0.0
        output <= -1.0 && error < 0.0 -> 0.0
        else -> error
    }
}

/** Quad-X allocation result and saturation diagnostic. */
internal data class MotorAllocation(
    /**
     * Exposes the motors value.
     */
    val motors: List<NormalizedMotorOutput>,
    /**
     * Exposes the saturated value.
     */
    val saturated: Boolean,
)

/** Configurable Quad-X torque/throttle allocator and PWM mapper. */
internal class QuadXControlAllocator(
    /**
     * Exposes the config value.
     */
    private val config: FlightControllerConfig,
) {
    /** Returns diagnostic stopped outputs; no PWM action is emitted while disarmed. */
    fun stopped(): List<NormalizedMotorOutput> = config.motorLayout.motors.map {
        NormalizedMotorOutput(
            channel = it.channel,
            normalized = 0.0,
            pulseMicros = config.disarmedMotorPulseMicros,
            label = it.label,
        )
    }

    /** Allocates normalized collective and torque into the configured four motor channels. */
    fun allocate(throttle: Double, torque: Vector3d): MotorAllocation {
        val safeThrottle = throttle.coerceFinite(
            config.minimumFlyingThrottle,
            config.maximumFlyingThrottle,
        )
        val safeTorque = torque.clampAbs(Vector3d(1.0, 1.0, 1.0))
        val raw = config.motorLayout.motors.map { motor ->
            safeThrottle +
                motor.rollScale * safeTorque.x +
                motor.pitchScale * safeTorque.y +
                motor.yawScale * safeTorque.z
        }
        val desaturated = desaturate(raw)
        val bounded = desaturated.map {
            it.coerceIn(config.minimumFlyingThrottle, config.maximumFlyingThrottle)
        }
        val saturated = raw.any { it !in 0.0..1.0 } ||
            raw.zip(desaturated).any { (before, after) -> abs(before - after) > 1e-12 } ||
            desaturated.zip(bounded).any { (before, after) -> abs(before - after) > 1e-12 }
        return MotorAllocation(
            motors = config.motorLayout.motors.zip(bounded).map { (motor, value) ->
                NormalizedMotorOutput(
                    channel = motor.channel,
                    normalized = value,
                    pulseMicros = value.mixToPulse(
                        config.minimumMotorPulseMicros,
                        config.maximumMotorPulseMicros,
                    ),
                    label = motor.label,
                )
            },
            saturated = saturated,
        )
    }

    /** Preserves motor differentials while translating/scaling values into normalized bounds. */
    private fun desaturate(values: List<Double>): List<Double> {
        var result = values
        val high = result.maxOrNull() ?: 0.0
        if (high > 1.0) {
            result = result.map { it - (high - 1.0) }
        }
        val low = result.minOrNull() ?: 0.0
        if (low < 0.0) {
            result = result.map { it - low }
        }
        val minimum = result.minOrNull() ?: 0.0
        val range = (result.maxOrNull() ?: 0.0) - minimum
        return if (range > 1.0) {
            result.map { (it - minimum) / range }
        } else {
            result.map { it.coerceUnit() }
        }
    }
}

/** Returns this sample only when its acquisition timestamp is current and not future. */
private fun <T> TimedSensorValue<T>?.freshAt(
    nowNanos: Long,
    maximumAgeMillis: Long,
): TimedSensorValue<T>? {
    /**
     * Exposes the sample value.
     */
    val sample = this ?: return null
    if (sample.timestampNanos > nowNanos) return null
    /**
     * Exposes the maximumAgeNanos value.
     */
    val maximumAgeNanos = if (maximumAgeMillis > Long.MAX_VALUE / 1_000_000L) {
        Long.MAX_VALUE
    } else {
        maximumAgeMillis * 1_000_000L
    }
    val age = nowNanos - sample.timestampNanos
    return if (age <= maximumAgeNanos && sample.timestampUncertaintyNanos <= maximumAgeNanos - age) sample else null
}

private enum class AltitudeSource { BOARD_PRESSURE, BOARD_ALTITUDE, PHONE_PRESSURE, LOCATION }

internal fun sensorMillisToNanos(millis: Long): Long =
    if (millis > Long.MAX_VALUE / 1_000_000L) Long.MAX_VALUE else millis * 1_000_000L

private fun saturatingSensorTimeAdd(first: Long, second: Long): Long =
    if (first > Long.MAX_VALUE - second) Long.MAX_VALUE else first + second

/** Multiplies vectors component by component. */
private fun componentMultiply(a: Vector3d, b: Vector3d): Vector3d =
    Vector3d(a.x * b.x, a.y * b.y, a.z * b.z)

/** Converts pressure in pascals to barometric MSL altitude using configured QNH. */
private fun pressureAltitudeMeters(pressurePa: Double, qnhHpa: Double): Double =
    44_330.0 * (1.0 - (pressurePa / (qnhHpa * 100.0)).pow(0.19029495718363465))

/** Standard gravitational acceleration in meters per second squared. */
private const val STANDARD_GRAVITY = 9.80665
