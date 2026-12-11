package com.example.cutebotandroidsample

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {

    private var activeGatt: BluetoothGatt? by mutableStateOf(null)
    private var currentGatt: BluetoothGatt? = null
    private var activeScanCallback: ScanCallback? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var scanTimeoutRunnable: Runnable? = null
    private var connectionStatus by mutableStateOf("Disconnected")
    private var brownoutWarning by mutableStateOf<String?>(null)

    // Gyro & Autonomy State
    private var gyroSensorManager: GyroSensorManager? = null
    private var rawDistanceCm by mutableStateOf<Int?>(null)
    private var rawLineCode by mutableStateOf<Int?>(null)
    private var gyroPitch by mutableFloatStateOf(0.0f)
    private var gyroRoll by mutableFloatStateOf(0.0f)
    private var isGyroActive by mutableStateOf(false)
    private var assistOutputState by mutableStateOf<AssistOutput?>(null)
    private var selectedControlMode by mutableStateOf("GYRO") // "GYRO" or "DPAD"

    // MAC address of the robot you are connecting to
    var deviceAddress by mutableStateOf("")

    // Live Sensor Telemetry State (Updated via CutebotController.onTelemetry)
    private var telemetryDistance by mutableStateOf("--")
    private var telemetryLine by mutableStateOf("--")
    private var telemetryYaw by mutableStateOf("--")
    private var telemetryMag by mutableStateOf("--")
    private var telemetryAccel by mutableStateOf("--")
    private var telemetryLight by mutableStateOf("--")
    private var telemetryTemp by mutableStateOf("--")
    private var telemetryPing by mutableStateOf("--")

    // The BLE Callback to handle connection state and delegate sensor notifications to the API
    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                currentGatt = gatt
                runOnUiThread {
                    CutebotController.notifyConnected()
                    connectionStatus = "Connected! Discovering services..."
                }
                gatt.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                try {
                    gatt.close()
                } catch (_: Exception) {
                }
                if (currentGatt == gatt) {
                    currentGatt = null
                }
                runOnUiThread {
                    connectionStatus = if (status == BluetoothGatt.GATT_SUCCESS) {
                        "Disconnected"
                    } else {
                        "Disconnected (code $status)"
                    }
                    activeGatt = null
                    isGyroActive = false
                    gyroSensorManager?.stopListening()
                    CutebotController.notifyDisconnected(intentional = false)
                }
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                runOnUiThread {
                    connectionStatus = "Ready to Drive"
                    activeGatt = gatt
                }
                val subResult = CutebotController.enableNotifications(gatt, true)
                android.util.Log.d("BLE", "enableNotifications result: $subResult")
            }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: android.bluetooth.BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            CutebotController.handleNotification(value)
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: android.bluetooth.BluetoothGattCharacteristic
        ) {
            @Suppress("DEPRECATION")
            characteristic.value?.let { CutebotController.handleNotification(it) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("cutebot_prefs", Context.MODE_PRIVATE)
        val savedTrim = prefs.getInt("steering_trim", 0).coerceIn(-20, 20)
        CutebotController.steeringTrim = savedTrim

        CutebotController.onBrownoutWarning = { message ->
            runOnUiThread {
                brownoutWarning = message
            }
        }

        // Setup telemetry listener from CutebotController API
        CutebotController.onTelemetry = { telemetry ->
            runOnUiThread {
                when (telemetry) {
                    is CutebotTelemetry.All -> {
                        rawDistanceCm = telemetry.distanceCm
                        rawLineCode = telemetry.lineCode
                        telemetryDistance = "${telemetry.distanceCm} cm"
                        telemetryLine = telemetry.lineDescription
                        telemetryAccel = "${telemetry.accelX}, ${telemetry.accelY}, ${telemetry.accelZ}"
                        telemetryLight = "${telemetry.lightLevel}"
                        telemetryTemp = "${telemetry.temperatureCelsius}°C"
                    }
                    is CutebotTelemetry.Distance -> {
                        rawDistanceCm = telemetry.cm
                        telemetryDistance = "${telemetry.cm} cm"
                    }
                    is CutebotTelemetry.LineTracker -> {
                        rawLineCode = telemetry.code
                        telemetryLine = telemetry.description
                    }
                    is CutebotTelemetry.Yaw -> telemetryYaw = "${telemetry.degrees}°"
                    is CutebotTelemetry.MagneticForce -> telemetryMag = "${telemetry.x}, ${telemetry.y}, ${telemetry.z} µT"
                    is CutebotTelemetry.Zeroed -> telemetryYaw = "0° (Zeroed)"
                    is CutebotTelemetry.Acceleration -> telemetryAccel = "${telemetry.x}, ${telemetry.y}, ${telemetry.z}"
                    is CutebotTelemetry.LightLevel -> telemetryLight = "${telemetry.level}"
                    is CutebotTelemetry.Temperature -> telemetryTemp = "${telemetry.celsius}°C"
                    is CutebotTelemetry.Pong -> telemetryPing = if (telemetry.latencyMs > 0) "${telemetry.latencyMs} ms" else "PONG"
                    is CutebotTelemetry.Raw -> {}
                }
            }
        }

        // Initialize Gyro Sensor Manager
        gyroSensorManager = GyroSensorManager(this) { pitch, roll ->
            runOnUiThread {
                gyroPitch = pitch
                gyroRoll = roll
                if (isGyroActive) {
                    val output = CutebotController.driveWithGyroAndAssist(
                        gatt = activeGatt,
                        pitchDeg = pitch,
                        rollDeg = roll,
                        distanceCm = rawDistanceCm,
                        lineCode = rawLineCode
                    )
                    assistOutputState = output
                }
            }
        }

        val requestPermissionLauncher = registerForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) { /* Permissions callback */ }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            requestPermissionLauncher.launch(
                arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
            )
        } else {
            requestPermissionLauncher.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
            )
        }

        setContent {
            MaterialTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    RobotControllerScreen(
                        initialTrim = savedTrim,
                        onSaveTrim = { trim ->
                            CutebotController.steeringTrim = trim
                            prefs.edit().putInt("steering_trim", trim).apply()
                        }
                    )
                }
            }
        }
    }

    private fun toggleGyroDrive(enable: Boolean) {
        if (enable) {
            val started = gyroSensorManager?.startListening() == true
            if (started) {
                isGyroActive = true
                CutebotController.startTelemetryPolling(activeGatt, 100L)
            } else {
                isGyroActive = false
                connectionStatus = "Gyroscope/Accelerometer sensor unavailable"
            }
        } else {
            isGyroActive = false
            gyroSensorManager?.stopListening()
            CutebotController.stopTelemetryPolling()
            activeGatt?.let { CutebotController.stop(it) }
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopActiveScan() {
        scanTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        scanTimeoutRunnable = null
        val callback = activeScanCallback ?: return
        activeScanCallback = null
        val bluetoothManager = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        val scanner = bluetoothManager.adapter?.bluetoothLeScanner ?: return
        try {
            scanner.stopScan(callback)
        } catch (_: SecurityException) {
        }
    }

    @SuppressLint("MissingPermission")
    private fun closeCurrentGatt() {
        val gatt = currentGatt
        currentGatt = null
        activeGatt = null
        if (gatt != null) {
            try {
                gatt.disconnect()
            } catch (_: Exception) {
            }
            try {
                gatt.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun formatMacAddress(raw: String): String? {
        val clean = raw.replace(":", "").replace("-", "").trim().uppercase()
        if (clean.length == 12 && clean.all { it in '0'..'9' || it in 'A'..'F' }) {
            return clean.chunked(2).joinToString(":")
        }
        return null
    }

    @SuppressLint("MissingPermission")
    private fun connectToRobot(address: String) {
        val trimmed = address.trim()
        if (trimmed.isEmpty()) {
            connectionStatus = "Enter Robot MAC or 5-Letter ID"
            return
        }

        val bluetoothManager = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        val adapter = bluetoothManager.adapter
        if (adapter == null || !adapter.isEnabled) {
            connectionStatus = "Bluetooth is Off"
            return
        }

        val scanner = adapter.bluetoothLeScanner
        if (scanner == null) {
            connectionStatus = "BLE Scanner unavailable"
            return
        }

        stopActiveScan()
        closeCurrentGatt()

        // 1. Direct MAC connection fast-path
        val formattedMac = formatMacAddress(trimmed)
        if (formattedMac != null) {
            connectionStatus = "Connecting directly to MAC $formattedMac..."
            try {
                val dev = adapter.getRemoteDevice(formattedMac)
                currentGatt = dev.connectGatt(
                    this@MainActivity,
                    false,
                    gattCallback,
                    BluetoothDevice.TRANSPORT_LE
                )
                return
            } catch (e: Exception) {
                android.util.Log.e("BLE", "Direct MAC connection failed: ${e.message}")
            }
        }

        // 2. Scan fallback for 5-Letter Robot ID / Name
        val queryLower = trimmed.lowercase()
        val cleanQuery = trimmed.replace(":", "").uppercase()

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                if (activeScanCallback !== this) return
                val dev = result.device
                val devAddr = dev.address ?: ""
                val devName = dev.name ?: result.scanRecord?.deviceName ?: ""
                val recordString = result.scanRecord?.bytes?.let { String(it, Charsets.UTF_8) } ?: ""

                android.util.Log.d("BLE_SCAN", "Scanned: addr=$devAddr, name='$devName', record='$recordString'")

                val cleanDevAddr = devAddr.replace(":", "").uppercase()
                val isMatch = cleanDevAddr == cleanQuery ||
                    (devName.isNotEmpty() && devName.lowercase().contains(queryLower)) ||
                    recordString.lowercase().contains(queryLower)

                if (!isMatch) return

                stopActiveScan()
                val label = devName.ifEmpty { devAddr }
                runOnUiThread {
                    connectionStatus = "Connecting to $label..."
                }
                try {
                    currentGatt = dev.connectGatt(
                        this@MainActivity,
                        false,
                        gattCallback,
                        BluetoothDevice.TRANSPORT_LE
                    )
                } catch (_: SecurityException) {
                    runOnUiThread {
                        connectionStatus = "Bluetooth permission denied!"
                    }
                }
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                for (res in results) {
                    onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, res)
                }
            }

            override fun onScanFailed(errorCode: Int) {
                if (activeScanCallback !== this) return
                stopActiveScan()
                runOnUiThread {
                    connectionStatus = "BLE Scan Failed (code $errorCode)"
                }
            }
        }

        val timeoutRunnable = Runnable {
            if (activeScanCallback === callback) {
                stopActiveScan()
                connectionStatus = "Robot '$trimmed' not found (check power/range)"
            }
        }

        activeScanCallback = callback
        scanTimeoutRunnable = timeoutRunnable
        connectionStatus = "Scanning for $trimmed..."

        try {
            val settings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
                .build()
            scanner.startScan(null, settings, callback)
            mainHandler.postDelayed(timeoutRunnable, 8000L)
        } catch (_: SecurityException) {
            stopActiveScan()
            connectionStatus = "Bluetooth permission denied!"
        }
    }

    override fun onPause() {
        if (isGyroActive) {
            toggleGyroDrive(false)
        }
        super.onPause()
    }

    override fun onDestroy() {
        stopActiveScan()
        toggleGyroDrive(false)
        closeCurrentGatt()
        super.onDestroy()
    }

    @Composable
    fun RobotControllerScreen(initialTrim: Int, onSaveTrim: (Int) -> Unit) {
        var driveSpeed by remember { mutableFloatStateOf(60f) }
        var steeringTrim by remember { mutableFloatStateOf(initialTrim.toFloat()) }
        var currentAssistLevel by remember { mutableStateOf(CutebotController.autonomyProcessor.assistLevel) }

        val isConnected = activeGatt != null

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "Cutebot BT Race Remote",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold
            )

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = "Status: $connectionStatus",
                color = if (isConnected) Color(0xFF2E7D32) else Color(0xFFC62828),
                fontWeight = FontWeight.SemiBold
            )

            brownoutWarning?.let { warning ->
                Spacer(modifier = Modifier.height(10.dp))
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF3E0)),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = warning,
                            color = Color(0xFFE65100),
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { brownoutWarning = null }) {
                            Text("Dismiss")
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Connection Card
            OutlinedTextField(
                value = deviceAddress,
                onValueChange = { deviceAddress = it },
                label = { Text("Robot MAC Address or 5-Letter ID") },
                placeholder = { Text("e.g. C1:CA:09:FC:A1:30 or povap") },
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(8.dp))

            Button(
                onClick = { connectToRobot(deviceAddress) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (isConnected) "Reconnect to Robot" else "Connect to Robot")
            }

            Spacer(modifier = Modifier.height(16.dp))

            // ==========================================
            // F1 Race Launch & Emergency Stop Controls
            // ==========================================
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = {
                        activeGatt?.let { gatt ->
                            CutebotController.launchF1RaceStart(gatt, driveSpeed.toInt()) {
                                runOnUiThread {
                                    toggleGyroDrive(true)
                                }
                            }
                        }
                    },
                    enabled = isConnected,
                    modifier = Modifier
                        .weight(1f)
                        .height(54.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E7D32)),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("🏁 F1 RACE LAUNCH", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }

                Button(
                    onClick = {
                        CutebotController.stopChiptune()
                        activeGatt?.let { gatt ->
                            CutebotController.stop(gatt)
                            CutebotController.setHeadlights(gatt, 255, 0, 0)
                        }
                        assistOutputState = null
                    },
                    enabled = isConnected,
                    modifier = Modifier
                        .weight(1f)
                        .height(54.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFC62828)),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("🛑 EMERGENCY STOP", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // ==========================================
            // F1 24 Autonomy Assist Level Selector Card
            // ==========================================
            SectionHeader(title = "F1 24 Autonomy Assist Level")
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = "Track Limit & Auto-Brake Assistance",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        AutonomyAssistLevel.entries.forEach { level ->
                            val isSelected = (currentAssistLevel == level)
                            FilterChip(
                                selected = isSelected,
                                onClick = {
                                    currentAssistLevel = level
                                    CutebotController.autonomyProcessor.assistLevel = level
                                },
                                label = {
                                    Text(
                                        when (level) {
                                            AutonomyAssistLevel.OFF -> "OFF (Manual)"
                                            AutonomyAssistLevel.AMATEUR -> "AMATEUR (Nudge)"
                                            AutonomyAssistLevel.BEGINNER -> "BEGINNER (Full Assist)"
                                        },
                                        fontSize = 12.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                    )
                                }
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Track Limit & Assist Status Visual Alert Badge
            assistOutputState?.let { assist ->
                TrackLimitAlertCard(assist = assist)
                Spacer(modifier = Modifier.height(10.dp))
            }

            // Real-Time Speedometer & Battery Power Health Monitor Card
            SpeedometerAndBatteryCard(assist = assistOutputState, brownoutWarning = brownoutWarning)
            Spacer(modifier = Modifier.height(12.dp))

            // ==========================================
            // Control Mode Selector (GYRO vs DPAD)
            // ==========================================
            SectionHeader(title = "Drive Remote Mode")
            TabRow(
                selectedTabIndex = if (selectedControlMode == "GYRO") 0 else 1,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
            ) {
                Tab(
                    selected = (selectedControlMode == "GYRO"),
                    onClick = {
                        selectedControlMode = "GYRO"
                    },
                    text = { Text("Gyro / Motion Drive", fontWeight = FontWeight.Bold) }
                )
                Tab(
                    selected = (selectedControlMode == "DPAD"),
                    onClick = {
                        selectedControlMode = "DPAD"
                        if (isGyroActive) toggleGyroDrive(false)
                    },
                    text = { Text("Manual D-Pad", fontWeight = FontWeight.Bold) }
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            var isLandscapeMode by remember { mutableStateOf(gyroSensorManager?.isLandscapeMode ?: true) }

            if (selectedControlMode == "GYRO") {
                // Gyro Horizon & Steering Controls
                GyroDriveCard(
                    pitch = gyroPitch,
                    roll = gyroRoll,
                    isGyroActive = isGyroActive,
                    isConnected = isConnected,
                    isLandscapeMode = isLandscapeMode,
                    onToggleLandscape = {
                        isLandscapeMode = it
                        gyroSensorManager?.isLandscapeMode = it
                    },
                    onToggleGyro = { enable -> toggleGyroDrive(enable) },
                    onTare = { gyroSensorManager?.tareCurrentOrientation() }
                )
            } else {
                // D-Pad Controls
                Text("Movement Controls (D-Pad)", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Spacer(modifier = Modifier.height(8.dp))
                GridControls(
                    speed = driveSpeed.toInt(),
                    distanceCm = rawDistanceCm,
                    lineCode = rawLineCode
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Speed Slider & Steering Trim Controls
            Text(
                text = "Max Drive Speed Limit: ${driveSpeed.toInt()}%",
                style = MaterialTheme.typography.titleMedium
            )
            Slider(
                value = driveSpeed,
                onValueChange = {
                    driveSpeed = it
                    CutebotController.gyroProcessor.maxSpeedLimit = it.toInt()
                },
                valueRange = 20f..100f,
                steps = 7,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(8.dp))

            val trimInt = steeringTrim.roundToInt()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Steering Trim: ${if (trimInt > 0) "+$trimInt (Right)" else if (trimInt < 0) "$trimInt (Left)" else "0 (Center)"}",
                    style = MaterialTheme.typography.titleSmall
                )
                TextButton(
                    onClick = {
                        steeringTrim = 0f
                        onSaveTrim(0)
                    }
                ) {
                    Text("Reset")
                }
            }
            Slider(
                value = steeringTrim,
                onValueChange = {
                    val rounded = it.roundToInt().coerceIn(-20, 20)
                    steeringTrim = rounded.toFloat()
                    onSaveTrim(rounded)
                },
                valueRange = -20f..20f,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(20.dp))

            // Lighting & Signals
            SectionHeader(title = "Headlights & Underglow")
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                Button(
                    onClick = { activeGatt?.let { CutebotController.setHeadlights(it, 255, 0, 0) } },
                    colors = ButtonDefaults.buttonColors(containerColor = Color.Red)
                ) { Text("Red Both") }

                Button(
                    onClick = { activeGatt?.let { CutebotController.setLeftHeadlight(it, 255, 165, 0) } },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF9800))
                ) { Text("Turn L") }

                Button(
                    onClick = { activeGatt?.let { CutebotController.setRightHeadlight(it, 255, 165, 0) } },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF9800))
                ) { Text("Turn R") }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                Button(
                    onClick = { activeGatt?.let { CutebotController.setUnderglow(it, 0, 255, 0) } },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E7D32))
                ) { Text("Underglow Green") }

                Button(
                    onClick = { activeGatt?.let { CutebotController.turnLightsOff(it) } },
                    colors = ButtonDefaults.buttonColors(containerColor = Color.DarkGray)
                ) { Text("Lights Off") }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Audio & Horn
            SectionHeader(title = "Audio & Horn")
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                Button(
                    onClick = { activeGatt?.let { CutebotController.playHorn(it) } }
                ) { Text("Horn") }

                Button(
                    onClick = { activeGatt?.let { CutebotController.playBeep(it) } }
                ) { Text("Beep") }

                Button(
                    onClick = { activeGatt?.let { CutebotController.playTone(it, 1000, 300) } }
                ) { Text("Tone 1kHz") }

                Button(
                    onClick = { activeGatt?.let { CutebotController.stopSound(it) } },
                    colors = ButtonDefaults.buttonColors(containerColor = Color.Gray)
                ) { Text("Quiet") }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // 8-bit Chiptune Audio & Melodies (Inspired by tdcolvin/ChipTune)
            SectionHeader(title = "8-Bit Chiptune Audio & Race Melodies")
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                Button(
                    onClick = {
                        CutebotController.playChiptune(activeGatt, ChiptuneMelodies.TETRIS_THEME)
                    }
                ) { Text("Tetris 🎵") }

                Button(
                    onClick = {
                        CutebotController.playChiptune(activeGatt, ChiptuneMelodies.F1_RACE_START)
                    }
                ) { Text("F1 Start 🏎️") }

                Button(
                    onClick = {
                        CutebotController.playChiptune(activeGatt, ChiptuneMelodies.VICTORY_FANFARE)
                    }
                ) { Text("Victory 🏆") }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // micro:bit 5x5 LED Display
            SectionHeader(title = "micro:bit 5x5 LED Display")
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                Button(onClick = { activeGatt?.let { CutebotController.displayText(it, "DCLDN") } }) {
                    Text("Text 'DCLDN'")
                }
                Button(onClick = { activeGatt?.let { CutebotController.displayIcon(it, "HEART") } }) {
                    Text("Heart")
                }
                Button(onClick = { activeGatt?.let { CutebotController.displayIcon(it, "SKULL") } }) {
                    Text("Skull")
                }
                Button(onClick = { activeGatt?.let { CutebotController.clearDisplay(it) } }) {
                    Text("Clear")
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            // Sensor Telemetry & Diagnostics
            SectionHeader(title = "Sensor Telemetry & Diagnostics")
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                Button(onClick = { activeGatt?.let { CutebotController.requestAllTelemetry(it) } }) {
                    Text("?All")
                }
                Button(onClick = { activeGatt?.let { CutebotController.requestDistance(it) } }) {
                    Text("?Dist")
                }
                Button(onClick = { activeGatt?.let { CutebotController.requestLineStatus(it) } }) {
                    Text("?Line")
                }
                Button(onClick = { activeGatt?.let { CutebotController.ping(it) } }) {
                    Text("Ping")
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                Button(onClick = { activeGatt?.let { CutebotController.tareHeading(it) } }) {
                    Text("Tare")
                }
                Button(onClick = { activeGatt?.let { CutebotController.requestYaw(it) } }) {
                    Text("?Yaw")
                }
                Button(onClick = { activeGatt?.let { CutebotController.requestMagneticForce(it) } }) {
                    Text("?Mag")
                }
                Button(onClick = { activeGatt?.let { CutebotController.autoStraight(it, driveSpeed.toInt()) } }) {
                    Text("Straight")
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Telemetry Readout Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Live Telemetry Readings", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Spacer(modifier = Modifier.height(8.dp))
                    TelemetryRow(label = "Distance:", value = telemetryDistance)
                    TelemetryRow(label = "Line Tracker:", value = telemetryLine)
                    TelemetryRow(label = "Relative Yaw:", value = telemetryYaw)
                    TelemetryRow(label = "Magnetometer (X,Y,Z):", value = telemetryMag)
                    TelemetryRow(label = "Accelerometer (X,Y,Z):", value = telemetryAccel)
                    TelemetryRow(label = "Ambient Light:", value = telemetryLight)
                    TelemetryRow(label = "Temperature:", value = telemetryTemp)
                    TelemetryRow(label = "Ping / Pong:", value = telemetryPing)
                }
            }

            Spacer(modifier = Modifier.height(32.dp))
        }
    }

    @Composable
    fun TrackLimitAlertCard(assist: AssistOutput) {
        val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current

        LaunchedEffect(assist.alertLevel) {
            if (assist.alertLevel == AssistAlertLevel.EMERGENCY_BRAKE) {
                haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
            } else if (assist.alertLevel == AssistAlertLevel.LINE_CORRECTION_LEFT || assist.alertLevel == AssistAlertLevel.LINE_CORRECTION_RIGHT) {
                haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
            }
        }

        val (bgColor, textColor, labelText) = when (assist.alertLevel) {
            AssistAlertLevel.EMERGENCY_BRAKE -> Triple(Color(0xFFFFCDD2), Color(0xFFB71C1C), "🛑 " + assist.description)
            AssistAlertLevel.LINE_CORRECTION_LEFT -> Triple(Color(0xFFFFE0B2), Color(0xFFE65100), "↩️ " + assist.description)
            AssistAlertLevel.LINE_CORRECTION_RIGHT -> Triple(Color(0xFFFFE0B2), Color(0xFFE65100), "↪️ " + assist.description)
            AssistAlertLevel.WALL_WARNING -> Triple(Color(0xFFFFF9C4), Color(0xFFF57F17), "⚠️ " + assist.description)
            AssistAlertLevel.CLEAR -> Triple(Color(0xFFC8E6C9), Color(0xFF1B5E20), "🟢 ON TRACK")
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = bgColor),
            shape = RoundedCornerShape(10.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = labelText,
                        color = textColor,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                    Text(
                        text = "Motors -> Left: ${assist.finalLeftSpeed}, Right: ${assist.finalRightSpeed}",
                        color = textColor.copy(alpha = 0.85f),
                        fontSize = 12.sp
                    )
                }
            }
        }
    }

    @Composable
    fun SpeedometerAndBatteryCard(assist: AssistOutput?, brownoutWarning: String?) {
        val left = assist?.finalLeftSpeed ?: 0
        val right = assist?.finalRightSpeed ?: 0
        val speedPct = ((kotlin.math.abs(left) + kotlin.math.abs(right)) / 2).coerceIn(0, 100)
        val speedCmS = (speedPct * 0.40f).roundToInt()

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "🏎️ Telemetry Speedometer",
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Text(
                        text = "$speedPct% ($speedCmS cm/s)",
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 16.sp,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                LinearProgressIndicator(
                    progress = { speedPct / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .clip(RoundedCornerShape(5.dp)),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = Color.LightGray
                )

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    val batteryText = if (brownoutWarning != null) {
                        "⚠️ Battery Low / Brownout Risk"
                    } else {
                        "🔋 3x AAA Power Supply: Good (~4.5V)"
                    }
                    val batteryColor = if (brownoutWarning != null) Color(0xFFD32F2F) else Color(0xFF2E7D32)

                    Text(
                        text = batteryText,
                        fontSize = 13.sp,
                        color = batteryColor,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }

    @Composable
    fun GyroDriveCard(
        pitch: Float,
        roll: Float,
        isGyroActive: Boolean,
        isConnected: Boolean,
        isLandscapeMode: Boolean,
        onToggleLandscape: (Boolean) -> Unit,
        onToggleGyro: (Boolean) -> Unit,
        onTare: () -> Unit
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "Gyroscope Horizon & Steering",
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Holding Stance:", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    FilterChip(
                        selected = isLandscapeMode,
                        onClick = { onToggleLandscape(!isLandscapeMode) },
                        label = { Text(if (isLandscapeMode) "🏎️ Landscape Wheel" else "📱 Portrait Tilt", fontSize = 12.sp) }
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = { onToggleGyro(!isGyroActive) },
                        enabled = isConnected,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isGyroActive) Color(0xFFC62828) else Color(0xFF2E7D32)
                        )
                    ) {
                        Text(if (isGyroActive) "Disable Gyro" else "Enable Gyro Drive")
                    }

                    OutlinedButton(
                        onClick = onTare,
                        enabled = isGyroActive
                    ) {
                        Text("Tare Position")
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Gyro Tilt Reading Displays
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    val pitchText = when {
                        pitch > 5.0f -> "Forward (${pitch.roundToInt()}°)"
                        pitch < -5.0f -> "Reverse (${pitch.roundToInt()}°)"
                        else -> "Neutral (${pitch.roundToInt()}°)"
                    }
                    val rollText = when {
                        roll > 5.0f -> "Steer Right (${roll.roundToInt()}°)"
                        roll < -5.0f -> "Steer Left (${roll.roundToInt()}°)"
                        else -> "Center (${roll.roundToInt()}°)"
                    }

                    Text("Pitch (Accel): $pitchText", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text("Roll (Turn): $rollText", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Horizon Indicator Bar
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(24.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.DarkGray)
                ) {
                    // Center zero line
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .width(4.dp)
                            .fillMaxHeight()
                            .background(Color.White)
                    )

                    // Moving steering dot indicator
                    val normRoll = (roll / 35.0f).coerceIn(-1.0f, 1.0f)

                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .fillMaxHeight()
                            .width(20.dp)
                            .offset(x = (normRoll * 140).dp)
                            .clip(CircleShape)
                            .background(if (isGyroActive) Color(0xFF00E676) else Color.Gray)
                    )
                }
            }
        }
    }

    @Composable
    fun SectionHeader(title: String) {
        Text(
            text = title,
            fontWeight = FontWeight.Bold,
            fontSize = 18.sp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp)
        )
    }

    @Composable
    fun TelemetryRow(label: String, value: String) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, fontWeight = FontWeight.SemiBold)
        }
    }

    @Composable
    fun GridControls(speed: Int, distanceCm: Int?, lineCode: Int?) {
        fun sendDrivenCommand(leftRaw: Int, rightRaw: Int) {
            val gatt = activeGatt ?: return
            val assist = CutebotController.autonomyProcessor.evaluate(
                manualLeft = leftRaw,
                manualRight = rightRaw,
                distanceCm = distanceCm,
                lineCode = lineCode
            )
            assistOutputState = assist
            CutebotController.setMotorSpeeds(gatt, assist.finalLeftSpeed, assist.finalRightSpeed)
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Button(
                onClick = { sendDrivenCommand(speed, speed) },
                modifier = Modifier.size(76.dp)
            ) { Text("W") }

            Row(
                modifier = Modifier.padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { sendDrivenCommand(-speed, speed) },
                    modifier = Modifier.size(76.dp)
                ) { Text("A") }

                Button(
                    onClick = {
                        activeGatt?.let { CutebotController.stop(it) }
                        assistOutputState = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color.Red),
                    modifier = Modifier.size(76.dp)
                ) { Text("STOP") }

                Button(
                    onClick = { sendDrivenCommand(speed, -speed) },
                    modifier = Modifier.size(76.dp)
                ) { Text("D") }
            }

            Button(
                onClick = { sendDrivenCommand(-speed, -speed) },
                modifier = Modifier.size(76.dp)
            ) { Text("S") }
        }
    }
}

// ==========================================
// Compose @Preview Components
// ==========================================

@Preview(showBackground = true, name = "1. Cruising / On Track State")
@Composable
fun PreviewRobotControllerOnTrack() {
    MaterialTheme {
        Surface {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "Cutebot BT Race Remote",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold
                )
                Text("Status: Connected to BBC micro:bit [tuzov]", color = Color(0xFF2E7D32), fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.height(12.dp))

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFFC8E6C9)),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("🟢 ON TRACK (Accelerating 75%)", color = Color(0xFF1B5E20), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text("Motors -> Left: 75, Right: 75", color = Color(0xFF1B5E20).copy(alpha = 0.85f), fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true, name = "2. Emergency Wall Auto-Brake")
@Composable
fun PreviewEmergencyWallBrake() {
    MaterialTheme {
        Surface {
            Column(modifier = Modifier.padding(16.dp)) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFFFFCDD2)),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("🛑 EMERGENCY BRAKE! Wall 12cm", color = Color(0xFFB71C1C), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text("Motors -> Left: -30, Right: -60", color = Color(0xFFB71C1C).copy(alpha = 0.85f), fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true, name = "3. Track Limit Auto-Nudge")
@Composable
fun PreviewTrackLimitAutoNudge() {
    MaterialTheme {
        Surface {
            Column(modifier = Modifier.padding(16.dp)) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFFFFE0B2)),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("↩️ Track Limit: Auto-Nudge Left", color = Color(0xFFE65100), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text("Motors -> Left: 35, Right: 70", color = Color(0xFFE65100).copy(alpha = 0.85f), fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true, name = "4. 8-Bit Chiptune Sound & Telemetry")
@Composable
fun PreviewChiptuneSoundDashboard() {
    MaterialTheme {
        Surface {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "8-Bit Chiptune Audio & Race Melodies",
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    Button(onClick = {}) { Text("Tetris 🎵") }
                    Button(onClick = {}) { Text("F1 Start 🏎️") }
                    Button(onClick = {}) { Text("Victory 🏆") }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("Live Telemetry Readings", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Distance:", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("42 cm", fontWeight = FontWeight.SemiBold)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Ping / Pong Latency:", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("22 ms", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}
