package com.example.cutebotandroidsample

import kotlin.math.abs

/**
 * Processing engine for Gyroscope / Accelerometer tilt-based vehicle driving.
 *
 * Implements smooth exponential moving average (EMA) interpolation, deadzone filtering,
 * differential steering mix, and cornering speed reduction (with forward acceleration boost override).
 */
class GyroDriveProcessor(
    var maxPitchDeg: Float = 35.0f,
    var maxRollDeg: Float = 35.0f,
    var pitchDeadzone: Float = 4.0f,
    var rollDeadzone: Float = 4.0f,
    var smoothingAlpha: Float = 0.30f,
    var corneringReductionFactor: Float = 0.40f,
    var forwardBoostThreshold: Float = 0.50f,
    var maxSpeedLimit: Int = 100
) {
    private var smoothedPitch: Float = 0.0f
    private var smoothedRoll: Float = 0.0f

    data class DriveOutput(
        val rawLeftSpeed: Int,
        val rawRightSpeed: Int,
        val normalizedThrottle: Float,
        val normalizedSteering: Float,
        val corneringAttenuation: Float
    )

    fun resetSmoothing() {
        smoothedPitch = 0.0f
        smoothedRoll = 0.0f
    }

    /**
     * Process raw pitch and roll angles in degrees into smooth differential motor speeds.
     *
     * @param pitchDeg Pitch angle in degrees (positive = tilt forward, negative = tilt backward)
     * @param rollDeg Roll angle in degrees (positive = tilt right, negative = tilt left)
     * @return DriveOutput containing motor speeds (-100 to +100) and telemetry metadata
     */
    fun processTilt(pitchDeg: Float, rollDeg: Float): DriveOutput {
        // 1. Apply deadzone filtering
        val filteredPitch = applyDeadzone(pitchDeg, pitchDeadzone)
        val filteredRoll = applyDeadzone(rollDeg, rollDeadzone)

        // 2. Normalize inputs to [-1.0, 1.0]
        val normPitch = (filteredPitch / maxPitchDeg).coerceIn(-1.0f, 1.0f)
        val normRoll = (filteredRoll / maxRollDeg).coerceIn(-1.0f, 1.0f)

        // 3. Smooth with Exponential Moving Average (EMA) / Lerp
        val alpha = smoothingAlpha.coerceIn(0.05f, 1.0f)
        smoothedPitch = (smoothedPitch * (1.0f - alpha)) + (normPitch * alpha)
        smoothedRoll = (smoothedRoll * (1.0f - alpha)) + (normRoll * alpha)

        // 4. Calculate cornering speed reduction (attenuation)
        val rollMagnitude = abs(smoothedRoll)
        val boostFactor = if (smoothedPitch > forwardBoostThreshold) {
            ((smoothedPitch - forwardBoostThreshold) / (1.0f - forwardBoostThreshold)).coerceIn(0.0f, 1.0f)
        } else {
            0.0f
        }

        // Acceleration naturally reduces during turns, unless explicitly tilting forward to accelerate out of corners
        val corneringAttenuation = (1.0f - (corneringReductionFactor * rollMagnitude * (1.0f - boostFactor))).coerceIn(0.1f, 1.0f)
        val effectiveThrottle = smoothedPitch * corneringAttenuation

        // 5. Compute differential motor mix
        // Steering: roll positive = turn right (reduce right motor, increase left motor)
        // Roll negative = turn left (reduce left motor, increase right motor)
        val baseLeft = (effectiveThrottle + smoothedRoll) * maxSpeedLimit
        val baseRight = (effectiveThrottle - smoothedRoll) * maxSpeedLimit

        val leftMotor = applyMotorDeadband(baseLeft.toInt().coerceIn(-maxSpeedLimit, maxSpeedLimit))
        val rightMotor = applyMotorDeadband(baseRight.toInt().coerceIn(-maxSpeedLimit, maxSpeedLimit))

        return DriveOutput(
            rawLeftSpeed = leftMotor,
            rawRightSpeed = rightMotor,
            normalizedThrottle = effectiveThrottle,
            normalizedSteering = smoothedRoll,
            corneringAttenuation = corneringAttenuation
        )
    }

    private fun applyMotorDeadband(speed: Int, minUsableSpeed: Int = 25): Int {
        if (speed == 0) return 0
        val mag = abs(speed)
        val remapped = minUsableSpeed + ((maxSpeedLimit - minUsableSpeed) * mag / 100)
        return if (speed > 0) remapped.coerceIn(minUsableSpeed, maxSpeedLimit) else -remapped.coerceIn(minUsableSpeed, maxSpeedLimit)
    }

    private fun applyDeadzone(value: Float, deadzone: Float): Float {
        return when {
            value > deadzone -> value - deadzone
            value < -deadzone -> value + deadzone
            else -> 0.0f
        }
    }
}
