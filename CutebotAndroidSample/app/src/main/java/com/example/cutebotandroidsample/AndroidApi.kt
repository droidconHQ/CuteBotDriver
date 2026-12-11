package com.example.cutebotandroidsample

import android.annotation.SuppressLint
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothStatusCodes
import android.os.Build
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

// ==========================================
// Strongly-Typed Telemetry Data Models
// ==========================================
sealed class CutebotTelemetry {
    data class Distance(val cm: Int) : CutebotTelemetry()
    data class LineTracker(val code: Int, val description: String) : CutebotTelemetry()
    data class Acceleration(val x: Int, val y: Int, val z: Int) : CutebotTelemetry()
    data class LightLevel(val level: Int) : CutebotTelemetry()
    data class Temperature(val celsius: Int) : CutebotTelemetry()
    data class Yaw(val degrees: Int) : CutebotTelemetry()
    data class MagneticForce(val x: Int, val y: Int, val z: Int) : CutebotTelemetry()
    data class All(
        val distanceCm: Int,
        val lineCode: Int,
        val lineDescription: String,
        val accelX: Int,
        val accelY: Int,
        val accelZ: Int,
        val lightLevel: Int,
        val temperatureCelsius: Int
    ) : CutebotTelemetry()
    object Zeroed : CutebotTelemetry()
    data class Pong(val latencyMs: Long = 0L) : CutebotTelemetry()
    data class Raw(val text: String) : CutebotTelemetry()
}

// Optional listener interface for telemetry callbacks
interface CutebotTelemetryListener {
    fun onDistance(cm: Int) {}
    fun onLineStatus(code: Int, description: String) {}
    fun onAcceleration(x: Int, y: Int, z: Int) {}
    fun onLightLevel(level: Int) {}
    fun onTemperature(celsius: Int) {}
    fun onYaw(degrees: Int) {}
    fun onMagneticForce(x: Int, y: Int, z: Int) {}
    fun onAllTelemetry(all: CutebotTelemetry.All) {}
    fun onZeroed() {}
    fun onPong(latencyMs: Long = 0L) {}
    fun onRawTelemetry(raw: String) {}
}

object CutebotController {
    val UART_SERVICE_UUID: UUID = UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E")
    val UART_RX_CHAR_UUID: UUID = UUID.fromString("6E400003-B5A3-F393-E0A9-E50E24DCCA9E") // Phone writes here
    val UART_TX_CHAR_UUID: UUID = UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E") // Phone receives notifications here
    val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")

    const val BROWNOUT_MESSAGE = "Robot may have experienced a battery brownout. Check AAA batteries!"
    const val BROWNOUT_WINDOW_MS = 3000L
    private const val MAX_OTHER_QUEUE_SIZE = 16

    // Callbacks for received telemetry & brownout alerts
    var telemetryListener: CutebotTelemetryListener? = null
    var onTelemetry: ((CutebotTelemetry) -> Unit)? = null
    var onBrownoutWarning: ((String) -> Unit)? = null

    // Software steering trim (-30..30): positive shifts power left->right (steers right)
    var steeringTrim: Int = 0
        set(value) {
            field = value.coerceIn(-30, 30)
        }

    // Automated BLE queue throttler settings
    var throttleIntervalMs: Long = 70L
    var pingStartTimeMs: Long = 0L
    internal var currentTimeProvider: () -> Long = { System.currentTimeMillis() }
    internal var rawWriteOverride: ((String) -> Unit)? = null

    // Internal buffer for BLE packet assembly
    private var rxBuffer = ""

    // Throttler queue state
    private val queueLock = Any()
    private val scheduler = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "CutebotBleThrottler").apply { isDaemon = true }
    }
    internal var lastWriteTimeMs: Long = 0L
    private var pendingMotorCommand: String? = null
    private val pendingOtherCommands = ArrayDeque<String>()
    private var preferOtherNext = false
    private var activeGattForQueue: BluetoothGatt? = null
    private var scheduledFlush: ScheduledFuture<*>? = null

    // Brownout state
    private var lastUnexpectedDisconnectMs: Long? = null

    internal fun isMotorCommand(command: String): Boolean {
        val cmd = command.substringBefore(",").trim()
        return cmd == "F" || cmd == "B" || cmd == "L" || cmd == "R" ||
            cmd == "ML" || cmd == "MR" || cmd == "MS" || cmd == "AUTO_STRAIGHT"
    }

    internal fun computeTrimmedMotors(
        speed: Int,
        forward: Boolean,
        trim: Int = steeringTrim
    ): Pair<Int, Int> {
        val clampedTrim = trim.coerceIn(-30, 30)
        return if (forward) {
            val left = (speed + clampedTrim).coerceIn(-100, 100)
            val right = (speed - clampedTrim).coerceIn(-100, 100)
            left to right
        } else {
            val left = (-speed - clampedTrim).coerceIn(-100, 100)
            val right = (-speed + clampedTrim).coerceIn(-100, 100)
            left to right
        }
    }

    // Core transmission function (rate-limited & interleaved; emergency stop 'S' bypasses throttle)
    fun sendRawCommand(gatt: BluetoothGatt?, command: String) {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) return

        if (trimmed == "S") {
            synchronized(queueLock) {
                pendingMotorCommand = null
                lastWriteTimeMs = currentTimeProvider()
                activeGattForQueue = gatt
                if (pendingOtherCommands.isEmpty()) {
                    scheduledFlush?.cancel(false)
                    scheduledFlush = null
                }
            }
            writeImmediate(gatt, "S")
            return
        }

        var immediateCommand: String? = null
        synchronized(queueLock) {
            activeGattForQueue = gatt
            val now = currentTimeProvider()
            val elapsed = now - lastWriteTimeMs
            val hasBacklog = pendingMotorCommand != null || pendingOtherCommands.isNotEmpty()

            if (elapsed >= throttleIntervalMs && !hasBacklog) {
                lastWriteTimeMs = now
                immediateCommand = trimmed
            } else {
                if (isMotorCommand(trimmed)) {
                    pendingMotorCommand = trimmed
                } else {
                    if (!(trimmed.startsWith("?") && pendingOtherCommands.contains(trimmed))) {
                        if (pendingOtherCommands.size >= MAX_OTHER_QUEUE_SIZE) {
                            pendingOtherCommands.removeFirst()
                        }
                        pendingOtherCommands.addLast(trimmed)
                    }
                }
                scheduleFlushLocked(maxOf(1L, throttleIntervalMs - elapsed))
            }
        }

        immediateCommand?.let { writeImmediate(gatt, it) }
    }

    private fun scheduleFlushLocked(delayMs: Long) {
        val current = scheduledFlush
        if (current != null && !current.isDone) return
        scheduledFlush = scheduler.schedule({ flushNextCommand() }, delayMs, TimeUnit.MILLISECONDS)
    }

    internal fun flushNextCommand() {
        var nextCmd: String? = null
        var gattToUse: BluetoothGatt? = null

        synchronized(queueLock) {
            scheduledFlush = null
            gattToUse = activeGattForQueue
            val hasMotor = pendingMotorCommand != null
            val hasOther = pendingOtherCommands.isNotEmpty()

            if (!hasMotor && !hasOther) return

            val sendOther = when {
                hasMotor && hasOther -> preferOtherNext
                hasOther -> true
                else -> false
            }

            if (sendOther) {
                nextCmd = pendingOtherCommands.removeFirst()
                preferOtherNext = false
            } else {
                nextCmd = pendingMotorCommand
                pendingMotorCommand = null
                preferOtherNext = true
            }

            lastWriteTimeMs = currentTimeProvider()
            if (pendingMotorCommand != null || pendingOtherCommands.isNotEmpty()) {
                scheduleFlushLocked(maxOf(1L, throttleIntervalMs))
            }
        }

        nextCmd?.let { writeImmediate(gattToUse, it) }
    }

    fun clearCommandQueue() {
        synchronized(queueLock) {
            pendingMotorCommand = null
            pendingOtherCommands.clear()
            scheduledFlush?.cancel(false)
            scheduledFlush = null
            preferOtherNext = false
            activeGattForQueue = null
        }
    }

    @SuppressLint("MissingPermission")
    private fun writeImmediate(gatt: BluetoothGatt?, command: String) {
        rawWriteOverride?.let {
            it.invoke(command)
            return
        }
        val activeGatt = gatt ?: return
        val service = activeGatt.getService(UART_SERVICE_UUID) ?: return
        val rxChar = service.getCharacteristic(UART_RX_CHAR_UUID) ?: run {
            android.util.Log.e("BLE", "Failed to find RX Characteristic!")
            return
        }
        android.util.Log.d("BLE", "Transmitting: $command")
        val payload = "$command#".toByteArray(Charsets.UTF_8)
        val writeType = if ((rxChar.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            activeGatt.writeCharacteristic(rxChar, payload, writeType)
        } else {
            @Suppress("DEPRECATION")
            rxChar.value = payload
            @Suppress("DEPRECATION")
            rxChar.writeType = writeType
            @Suppress("DEPRECATION")
            activeGatt.writeCharacteristic(rxChar)
        }
    }

    // ==========================================
    // Battery Brownout Detection
    // ==========================================
    fun notifyDisconnected(intentional: Boolean = false) {
        resetBuffer()
        clearCommandQueue()
        stopTelemetryPolling()
        lastUnexpectedDisconnectMs = if (intentional) null else currentTimeProvider()
    }

    fun notifyConnected(): Boolean {
        val prev = lastUnexpectedDisconnectMs
        lastUnexpectedDisconnectMs = null
        if (prev != null && (currentTimeProvider() - prev) <= BROWNOUT_WINDOW_MS) {
            onBrownoutWarning?.invoke(BROWNOUT_MESSAGE)
            return true
        }
        return false
    }

    fun resetBrownoutState() {
        lastUnexpectedDisconnectMs = null
    }

    // Enable telemetry notifications/indications on the TX characteristic
    @SuppressLint("MissingPermission")
    fun enableNotifications(gatt: BluetoothGatt, enable: Boolean = true): Boolean {
        val service = gatt.getService(UART_SERVICE_UUID) ?: run {
            android.util.Log.e("BLE", "Failed to find UART Service!")
            return false
        }
        val txChar = service.getCharacteristic(UART_TX_CHAR_UUID) ?: run {
            android.util.Log.e("BLE", "Failed to find TX Characteristic!")
            return false
        }
        if (!gatt.setCharacteristicNotification(txChar, enable)) {
            android.util.Log.e("BLE", "Failed to set characteristic notification/indication!")
            return false
        }
        val descriptor = txChar.getDescriptor(CCCD_UUID) ?: run {
            android.util.Log.e("BLE", "Failed to find CCCD Descriptor!")
            return false
        }

        // micro:bit V2 uses INDICATE (not NOTIFY) on its UART TX characteristic.
        val descriptorVal = when {
            !enable -> BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
            (txChar.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0 -> {
                android.util.Log.d("BLE", "TX Characteristic supports INDICATE; enabling indications.")
                BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            }
            (txChar.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0 -> {
                android.util.Log.d("BLE", "TX Characteristic supports NOTIFY; enabling notifications.")
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            }
            else -> {
                android.util.Log.w("BLE", "TX Characteristic properties (${txChar.properties}) did not match NOTIFY or INDICATE; defaulting to INDICATE.")
                BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            }
        }

        @Suppress("DEPRECATION")
        descriptor.value = descriptorVal
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val status = gatt.writeDescriptor(descriptor, descriptorVal)
            android.util.Log.d("BLE", "writeDescriptor (Tiramisu+) returned status: $status")
            status == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            val success = gatt.writeDescriptor(descriptor)
            android.util.Log.d("BLE", "writeDescriptor returned success: $success")
            success
        }
    }

    // ==========================================
    // Telemetry Reception & Packet Parsing
    // ==========================================

    /**
     * Call this from BluetoothGattCallback.onCharacteristicChanged to parse incoming telemetry
     */
    fun handleNotification(bytes: ByteArray) {
        val chunk = String(bytes, Charsets.UTF_8)
        android.util.Log.d("BLE", "Raw telemetry chunk received: $chunk")
        rxBuffer += chunk
        while (rxBuffer.contains("#")) {
            val packet = rxBuffer.substringBefore("#").trim()
            rxBuffer = rxBuffer.substringAfter("#")
            if (packet.isNotEmpty()) {
                val parsed = parsePacket(packet)
                android.util.Log.d("BLE", "Parsed telemetry packet: $parsed")
                dispatchTelemetry(parsed)
            }
        }
    }

    /**
     * Reset the incoming buffer (e.g. on disconnect)
     */
    fun resetBuffer() {
        rxBuffer = ""
    }

    private fun describeLineCode(code: Int): String = when (code) {
        0 -> "White (0)"
        1 -> "Right Black (1)"
        2 -> "Left Black (2)"
        3 -> "Both Black (3)"
        else -> "Unknown ($code)"
    }

    private fun parsePacket(packet: String): CutebotTelemetry {
        val clean = packet.trim()
        return when {
            clean.startsWith("ALL:") -> {
                val parts = clean.removePrefix("ALL:").split(",")
                val dist = parts.getOrNull(0)?.trim()?.toIntOrNull() ?: 0
                val lineCode = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: 0
                val ax = parts.getOrNull(2)?.trim()?.toIntOrNull() ?: 0
                val ay = parts.getOrNull(3)?.trim()?.toIntOrNull() ?: 0
                val az = parts.getOrNull(4)?.trim()?.toIntOrNull() ?: 0
                val light = parts.getOrNull(5)?.trim()?.toIntOrNull() ?: 0
                val temp = parts.getOrNull(6)?.trim()?.toIntOrNull() ?: 0
                CutebotTelemetry.All(
                    distanceCm = dist,
                    lineCode = lineCode,
                    lineDescription = describeLineCode(lineCode),
                    accelX = ax,
                    accelY = ay,
                    accelZ = az,
                    lightLevel = light,
                    temperatureCelsius = temp
                )
            }
            clean.startsWith("DIST:") -> {
                val cm = clean.removePrefix("DIST:").trim().toIntOrNull() ?: 0
                CutebotTelemetry.Distance(cm)
            }
            clean.startsWith("LINE:") -> {
                val code = clean.removePrefix("LINE:").trim().toIntOrNull() ?: 0
                CutebotTelemetry.LineTracker(code, describeLineCode(code))
            }
            clean.startsWith("YAW:") -> {
                val deg = clean.removePrefix("YAW:").trim().toIntOrNull() ?: 0
                CutebotTelemetry.Yaw(deg)
            }
            clean.startsWith("MAG:") -> {
                val coords = clean.removePrefix("MAG:").split(",")
                val x = coords.getOrNull(0)?.trim()?.toIntOrNull() ?: 0
                val y = coords.getOrNull(1)?.trim()?.toIntOrNull() ?: 0
                val z = coords.getOrNull(2)?.trim()?.toIntOrNull() ?: 0
                CutebotTelemetry.MagneticForce(x, y, z)
            }
            clean.startsWith("ACCEL:") -> {
                val coords = clean.removePrefix("ACCEL:").split(",")
                val x = coords.getOrNull(0)?.trim()?.toIntOrNull() ?: 0
                val y = coords.getOrNull(1)?.trim()?.toIntOrNull() ?: 0
                val z = coords.getOrNull(2)?.trim()?.toIntOrNull() ?: 0
                CutebotTelemetry.Acceleration(x, y, z)
            }
            clean.startsWith("LIGHT:") -> {
                val level = clean.removePrefix("LIGHT:").trim().toIntOrNull() ?: 0
                CutebotTelemetry.LightLevel(level)
            }
            clean.startsWith("TEMP:") -> {
                val temp = clean.removePrefix("TEMP:").trim().toIntOrNull() ?: 0
                CutebotTelemetry.Temperature(temp)
            }
            clean.startsWith("ZEROED") -> {
                CutebotTelemetry.Zeroed
            }
            clean.startsWith("PONG") -> {
                val latency = if (pingStartTimeMs > 0) (currentTimeProvider() - pingStartTimeMs) else 0L
                CutebotTelemetry.Pong(latency)
            }
            else -> CutebotTelemetry.Raw(clean)
        }
    }

    private fun dispatchTelemetry(telemetry: CutebotTelemetry) {
        onTelemetry?.invoke(telemetry)

        val l = telemetryListener ?: return
        when (telemetry) {
            is CutebotTelemetry.Distance -> l.onDistance(telemetry.cm)
            is CutebotTelemetry.LineTracker -> l.onLineStatus(telemetry.code, telemetry.description)
            is CutebotTelemetry.Acceleration -> l.onAcceleration(telemetry.x, telemetry.y, telemetry.z)
            is CutebotTelemetry.LightLevel -> l.onLightLevel(telemetry.level)
            is CutebotTelemetry.Temperature -> l.onTemperature(telemetry.celsius)
            is CutebotTelemetry.Yaw -> l.onYaw(telemetry.degrees)
            is CutebotTelemetry.MagneticForce -> l.onMagneticForce(telemetry.x, telemetry.y, telemetry.z)
            is CutebotTelemetry.All -> l.onAllTelemetry(telemetry)
            is CutebotTelemetry.Zeroed -> l.onZeroed()
            is CutebotTelemetry.Pong -> l.onPong(telemetry.latencyMs)
            is CutebotTelemetry.Raw -> l.onRawTelemetry(telemetry.text)
        }
    }

    // ==========================================
    // Gyro Remote Control & Autonomy Assist APIs
    // ==========================================
    val gyroProcessor = GyroDriveProcessor()
    val autonomyProcessor = AutonomyAssistProcessor()

    var isTelemetryPollingEnabled: Boolean = false
    private var telemetryPollingTask: ScheduledFuture<*>? = null

    /**
     * Process phone tilt angles and autonomy assist, sending corrected motor speeds to the car.
     */
    fun driveWithGyroAndAssist(
        gatt: BluetoothGatt?,
        pitchDeg: Float,
        rollDeg: Float,
        distanceCm: Int?,
        lineCode: Int?
    ): AssistOutput {
        val gyroOutput = gyroProcessor.processTilt(pitchDeg, rollDeg)
        val assistOutput = autonomyProcessor.evaluate(
            manualLeft = gyroOutput.rawLeftSpeed,
            manualRight = gyroOutput.rawRightSpeed,
            distanceCm = distanceCm,
            lineCode = lineCode
        )

        // Apply software steering trim
        val trimmedLeft = (assistOutput.finalLeftSpeed + if (steeringTrim > 0) steeringTrim else 0).coerceIn(-100, 100)
        val trimmedRight = (assistOutput.finalRightSpeed - if (steeringTrim < 0) -steeringTrim else 0).coerceIn(-100, 100)

        val targetGatt = gatt ?: activeGattForQueue
        if (targetGatt != null) {
            setMotorSpeeds(targetGatt, trimmedLeft, trimmedRight)
            if (autoLightingEnabled) {
                updateDynamicLighting(
                    gatt = targetGatt,
                    steeringRoll = gyroOutput.normalizedSteering * 35.0f,
                    isReversing = (gyroOutput.rawLeftSpeed < 0 && gyroOutput.rawRightSpeed < 0),
                    alertLevel = assistOutput.alertLevel
                )
            }
            if (autoAudioVisualEnabled) {
                updateDynamicAudioVisual(targetGatt, assistOutput.alertLevel)
            }
        }
        return assistOutput
    }

    var autoLightingEnabled: Boolean = true
    private var lastLightingState: String = ""

    /**
     * Dynamically sets headlights and underglow based on steering tilt, acceleration, and track limits.
     * Earns contest bonus points for Illumination & Signaling!
     */
    fun updateDynamicLighting(
        gatt: BluetoothGatt?,
        steeringRoll: Float,
        isReversing: Boolean,
        alertLevel: AssistAlertLevel
    ) {
        if (!autoLightingEnabled) return
        val targetGatt = gatt ?: activeGattForQueue
        if (targetGatt == null && rawWriteOverride == null) return

        val stateKey = when {
            alertLevel == AssistAlertLevel.EMERGENCY_BRAKE -> "BRAKE"
            isReversing -> "REVERSE"
            steeringRoll < -10.0f -> "TURN_LEFT"
            steeringRoll > 10.0f -> "TURN_RIGHT"
            alertLevel == AssistAlertLevel.LINE_CORRECTION_LEFT || alertLevel == AssistAlertLevel.LINE_CORRECTION_RIGHT -> "NUDGE"
            else -> "ON_TRACK"
        }

        if (stateKey == lastLightingState) return
        lastLightingState = stateKey

        when (stateKey) {
            "BRAKE", "REVERSE" -> {
                setHeadlights(targetGatt, 255, 0, 0)
                setUnderglow(targetGatt, 255, 0, 0)
            }
            "TURN_LEFT" -> {
                setLeftHeadlight(targetGatt, 255, 165, 0)
                setRightHeadlight(targetGatt, 0, 0, 0)
                setUnderglow(targetGatt, 0, 255, 255)
            }
            "TURN_RIGHT" -> {
                setRightHeadlight(targetGatt, 255, 165, 0)
                setLeftHeadlight(targetGatt, 0, 0, 0)
                setUnderglow(targetGatt, 0, 255, 255)
            }
            "NUDGE" -> {
                setHeadlights(targetGatt, 255, 255, 0)
                setUnderglow(targetGatt, 255, 140, 0)
            }
            "ON_TRACK" -> {
                setHeadlights(targetGatt, 255, 255, 255)
                setUnderglow(targetGatt, 0, 255, 0)
            }
        }
    }

    val chiptunePlayer = CutebotChiptunePlayer()

    fun playChiptune(gatt: BluetoothGatt?, notes: List<ChiptuneNote>) {
        chiptunePlayer.playMelody(gatt ?: activeGattForQueue, notes)
    }

    fun stopChiptune() {
        chiptunePlayer.stop()
    }

    /**
     * Executes official F1 5-Red-Lights Race Start Countdown sequence:
     * 5 Red Light Beeps -> Randomized Delay -> LIGHTS OUT Green Launch!
     */
    fun launchF1RaceStart(gatt: BluetoothGatt?, launchSpeed: Int = 70, onLaunch: (() -> Unit)? = null) {
        val target = gatt ?: activeGattForQueue
        if (target == null && rawWriteOverride == null) return
        stopChiptune()
        scheduler.execute {
            // 5 Red Lights Sequence (500ms intervals)
            repeat(5) {
                setHeadlights(target, 255, 0, 0)
                setUnderglow(target, 255, 0, 0)
                playTone(target, 440, 100)
                displayIcon(target, "NO")
                try {
                    Thread.sleep(500L)
                } catch (_: InterruptedException) {
                    return@execute
                }
            }

            // Random FIA start gantry delay (300ms - 700ms)
            try {
                Thread.sleep((300..700).random().toLong())
            } catch (_: InterruptedException) {
                return@execute
            }

            // LIGHTS OUT AND AWAY WE GO!
            setHeadlights(target, 0, 255, 0)
            setUnderglow(target, 0, 255, 0)
            playTone(target, 880, 300)
            displayIcon(target, "HAPPY")
            moveForward(target, launchSpeed)
            onLaunch?.invoke()
        }
    }

    var autoAudioVisualEnabled: Boolean = true
    private var lastAudioVisualState: String = ""

    /**
     * Dynamically triggers micro:bit 5x5 screen icons and sound effects based on track events.
     * Earns contest bonus points for Category 3: Audio & Visual Feedback!
     */
    fun updateDynamicAudioVisual(
        gatt: BluetoothGatt?,
        alertLevel: AssistAlertLevel
    ) {
        if (!autoAudioVisualEnabled) return
        val targetGatt = gatt ?: activeGattForQueue
        if (targetGatt == null && rawWriteOverride == null) return

        val stateKey = alertLevel.name
        if (stateKey == lastAudioVisualState) return
        lastAudioVisualState = stateKey

        when (alertLevel) {
            AssistAlertLevel.EMERGENCY_BRAKE -> {
                playBeep(targetGatt)
                displayIcon(targetGatt, "SKULL")
            }
            AssistAlertLevel.LINE_CORRECTION_LEFT, AssistAlertLevel.LINE_CORRECTION_RIGHT -> {
                playTone(targetGatt, 880, 100)
                displayIcon(targetGatt, "NO")
            }
            AssistAlertLevel.WALL_WARNING -> {
                playBeep(targetGatt)
                displayIcon(targetGatt, "NO")
            }
            AssistAlertLevel.CLEAR -> {
                displayIcon(targetGatt, "HAPPY")
            }
        }
    }

    /**
     * Start periodic telemetry polling over BLE (e.g., ?ALL telemetry every 100ms)
     */
    fun startTelemetryPolling(gatt: BluetoothGatt?, intervalMs: Long = 100L) {
        val targetGatt = gatt ?: activeGattForQueue ?: return
        synchronized(queueLock) {
            stopTelemetryPolling()
            isTelemetryPollingEnabled = true
            telemetryPollingTask = scheduler.scheduleWithFixedDelay({
                if (isTelemetryPollingEnabled) {
                    requestAllTelemetry(targetGatt)
                }
            }, 0L, intervalMs, TimeUnit.MILLISECONDS)
        }
    }

    fun stopTelemetryPolling() {
        synchronized(queueLock) {
            isTelemetryPollingEnabled = false
            telemetryPollingTask?.cancel(false)
            telemetryPollingTask = null
        }
    }

    // ==========================================
    // Movement Controls
    // ==========================================
    fun moveForward(gatt: BluetoothGatt?, speed: Int = 50) {
        if (steeringTrim != 0) {
            val (left, right) = computeTrimmedMotors(speed, forward = true)
            sendRawCommand(gatt, "MS,$left,$right")
        } else if (speed == 50) {
            sendRawCommand(gatt, "F")
        } else {
            sendRawCommand(gatt, "F,$speed")
        }
    }

    fun moveBackward(gatt: BluetoothGatt?, speed: Int = 50) {
        if (steeringTrim != 0) {
            val (left, right) = computeTrimmedMotors(speed, forward = false)
            sendRawCommand(gatt, "MS,$left,$right")
        } else if (speed == 50) {
            sendRawCommand(gatt, "B")
        } else {
            sendRawCommand(gatt, "B,$speed")
        }
    }

    fun turnLeft(gatt: BluetoothGatt?, speed: Int = 50) =
        if (speed == 50) sendRawCommand(gatt, "L") else sendRawCommand(gatt, "L,$speed")
    fun turnRight(gatt: BluetoothGatt?, speed: Int = 50) =
        if (speed == 50) sendRawCommand(gatt, "R") else sendRawCommand(gatt, "R,$speed")
    fun stop(gatt: BluetoothGatt?) = sendRawCommand(gatt, "S")

    // Fine-grained motor control (-100 to 100)
    fun setLeftMotor(gatt: BluetoothGatt?, speed: Int) = sendRawCommand(gatt, "ML,$speed")
    fun setRightMotor(gatt: BluetoothGatt?, speed: Int) = sendRawCommand(gatt, "MR,$speed")
    fun setMotorSpeeds(gatt: BluetoothGatt?, left: Int, right: Int) = sendRawCommand(gatt, "MS,$left,$right")

    // Heading stabilization & tare
    fun tareHeading(gatt: BluetoothGatt?) = sendRawCommand(gatt, "TARE")
    fun autoStraight(gatt: BluetoothGatt?, speed: Int = 50) = sendRawCommand(gatt, "AUTO_STRAIGHT,$speed")

    // ==========================================
    // Headlights & Underglow (RGB: 0 to 255)
    // ==========================================
    fun setHeadlights(gatt: BluetoothGatt?, r: Int, g: Int, b: Int) = sendRawCommand(gatt, "HL,$r,$g,$b")
    fun setLeftHeadlight(gatt: BluetoothGatt?, r: Int, g: Int, b: Int) = sendRawCommand(gatt, "HLL,$r,$g,$b")
    fun setRightHeadlight(gatt: BluetoothGatt?, r: Int, g: Int, b: Int) = sendRawCommand(gatt, "HLR,$r,$g,$b")
    fun turnLightsOff(gatt: BluetoothGatt?) = sendRawCommand(gatt, "HO")

    fun setUnderglow(gatt: BluetoothGatt?, r: Int, g: Int, b: Int) = sendRawCommand(gatt, "UG,$r,$g,$b")
    fun setLeftUnderglow(gatt: BluetoothGatt?, r: Int, g: Int, b: Int) = sendRawCommand(gatt, "UGL,$r,$g,$b")
    fun setRightUnderglow(gatt: BluetoothGatt?, r: Int, g: Int, b: Int) = sendRawCommand(gatt, "UGR,$r,$g,$b")
    fun turnUnderglowOff(gatt: BluetoothGatt?) = sendRawCommand(gatt, "UGO")

    // ==========================================
    // Audio & Buzzer Controls
    // ==========================================
    fun playHorn(gatt: BluetoothGatt?) = sendRawCommand(gatt, "HORN")
    fun playBeep(gatt: BluetoothGatt?) = sendRawCommand(gatt, "BEEP")
    fun playTone(gatt: BluetoothGatt?, frequency: Int, durationMs: Int) = sendRawCommand(gatt, "TONE,$frequency,$durationMs")
    fun stopSound(gatt: BluetoothGatt?) = sendRawCommand(gatt, "QUIET")

    // ==========================================
    // micro:bit 5x5 Display Controls
    // ==========================================
    fun displayText(gatt: BluetoothGatt?, text: String) = sendRawCommand(gatt, "DISP,$text")
    fun displayIcon(gatt: BluetoothGatt?, iconName: String) = sendRawCommand(gatt, "ICON,$iconName")
    fun clearDisplay(gatt: BluetoothGatt?) = sendRawCommand(gatt, "CLS")

    // ==========================================
    // Sensor Requests
    // ==========================================
    fun requestAllTelemetry(gatt: BluetoothGatt?) = sendRawCommand(gatt, "?ALL")
    fun requestDistance(gatt: BluetoothGatt?) = sendRawCommand(gatt, "?DIST")
    fun requestLineStatus(gatt: BluetoothGatt?) = sendRawCommand(gatt, "?LINE")
    fun requestYaw(gatt: BluetoothGatt?) = sendRawCommand(gatt, "?YAW")
    fun requestMagneticForce(gatt: BluetoothGatt?) = sendRawCommand(gatt, "?MAG")
    fun requestAcceleration(gatt: BluetoothGatt?) = sendRawCommand(gatt, "?ACCEL")
    fun requestLightLevel(gatt: BluetoothGatt?) = sendRawCommand(gatt, "?LIGHT")
    fun requestTemperature(gatt: BluetoothGatt?) = sendRawCommand(gatt, "?TEMP")

    // ==========================================
    // Diagnostics / Ping
    // ==========================================
    fun ping(gatt: BluetoothGatt?) {
        pingStartTimeMs = currentTimeProvider()
        sendRawCommand(gatt, "PING")
    }
}
