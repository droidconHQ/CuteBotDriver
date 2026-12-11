package com.example.cutebotandroidsample

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.roundToInt

/**
 * Handles reading device gyroscope and accelerometer tilt angles (pitch and roll).
 * Supports zero-tare calibration to set a neutral hand holding angle.
 */
class GyroSensorManager(
    context: Context,
    private val onTiltChanged: (pitchDeg: Float, rollDeg: Float) -> Unit
) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val rotationVectorSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val accelerometerSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val magnetometerSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)

    private var isListening = false
    private var tarePitchOffset = 0.0f
    private var tareRollOffset = 0.0f

    private val gravityValues = FloatArray(3)
    private val geomagneticValues = FloatArray(3)
    private var hasGravity = false
    private var hasGeomagnetic = false

    private val rotationMatrix = FloatArray(9)
    private val orientationAngles = FloatArray(3)

    var currentRawPitch = 0.0f
        private set
    var currentRawRoll = 0.0f
        private set

    var currentTaredPitch = 0.0f
        private set
    var currentTaredRoll = 0.0f
        private set

    fun startListening(): Boolean {
        if (isListening) return true

        val success = if (rotationVectorSensor != null) {
            sensorManager.registerListener(this, rotationVectorSensor, SensorManager.SENSOR_DELAY_GAME)
        } else if (accelerometerSensor != null && magnetometerSensor != null) {
            val a = sensorManager.registerListener(this, accelerometerSensor, SensorManager.SENSOR_DELAY_GAME)
            val m = sensorManager.registerListener(this, magnetometerSensor, SensorManager.SENSOR_DELAY_GAME)
            a && m
        } else {
            false
        }

        isListening = success
        return success
    }

    fun stopListening() {
        if (!isListening) return
        sensorManager.unregisterListener(this)
        isListening = false
    }

    /**
     * Tares current physical orientation as the neutral driving position (0°, 0°).
     */
    fun tareCurrentOrientation() {
        tarePitchOffset = currentRawPitch
        tareRollOffset = currentRawRoll
    }

    fun resetTare() {
        tarePitchOffset = 0.0f
        tareRollOffset = 0.0f
    }

    var isLandscapeMode: Boolean = true
    private val outRotationMatrix = FloatArray(9)

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                computeOrientation()
            }
            Sensor.TYPE_ACCELEROMETER -> {
                System.arraycopy(event.values, 0, gravityValues, 0, 3)
                hasGravity = true
                if (hasGeomagnetic) computeOrientationFromAccelMag()
            }
            Sensor.TYPE_MAGNETIC_FIELD -> {
                System.arraycopy(event.values, 0, geomagneticValues, 0, 3)
                hasGeomagnetic = true
                if (hasGravity) computeOrientationFromAccelMag()
            }
        }
    }

    private fun computeOrientationFromAccelMag() {
        if (SensorManager.getRotationMatrix(rotationMatrix, null, gravityValues, geomagneticValues)) {
            computeOrientation()
        }
    }

    private fun computeOrientation() {
        if (isLandscapeMode) {
            SensorManager.remapCoordinateSystem(
                rotationMatrix,
                SensorManager.AXIS_Y,
                SensorManager.AXIS_MINUS_X,
                outRotationMatrix
            )
            SensorManager.getOrientation(outRotationMatrix, orientationAngles)
        } else {
            SensorManager.getOrientation(rotationMatrix, orientationAngles)
        }

        // orientationAngles[1] = pitch (-pi/2 to pi/2 radians)
        // orientationAngles[2] = roll (-pi to pi radians)
        val rawPitchDeg = Math.toDegrees(orientationAngles[1].toDouble()).toFloat()
        val rawRollDeg = Math.toDegrees(orientationAngles[2].toDouble()).toFloat()

        currentRawPitch = rawPitchDeg
        currentRawRoll = rawRollDeg

        val taredPitch = (rawPitchDeg - tarePitchOffset).coerceIn(-90.0f, 90.0f)
        val taredRoll = (rawRollDeg - tareRollOffset).coerceIn(-90.0f, 90.0f)

        currentTaredPitch = taredPitch
        currentTaredRoll = taredRoll

        onTiltChanged(taredPitch, taredRoll)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
