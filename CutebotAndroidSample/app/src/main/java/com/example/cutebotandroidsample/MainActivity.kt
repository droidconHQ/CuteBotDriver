package com.example.cutebotandroidsample

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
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
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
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
                // Automatically subscribe to TX characteristic indications/notifications for telemetry
                val subResult = CutebotController.enableNotifications(gatt, true)
                android.util.Log.d("BLE", "enableNotifications result: $subResult")
            }
        }

        override fun onDescriptorWrite(
            gatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int
        ) {
            android.util.Log.d("BLE", "onDescriptorWrite for ${descriptor.uuid}: status=$status (0=GATT_SUCCESS)")
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            CutebotController.handleNotification(value)
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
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
                        telemetryDistance = "${telemetry.distanceCm} cm"
                        telemetryLine = telemetry.lineDescription
                        telemetryAccel = "${telemetry.accelX}, ${telemetry.accelY}, ${telemetry.accelZ}"
                        telemetryLight = "${telemetry.lightLevel}"
                        telemetryTemp = "${telemetry.temperatureCelsius}°C"
                    }
                    is CutebotTelemetry.Distance -> telemetryDistance = "${telemetry.cm} cm"
                    is CutebotTelemetry.LineTracker -> telemetryLine = telemetry.description
                    is CutebotTelemetry.Yaw -> telemetryYaw = "${telemetry.degrees}°"
                    is CutebotTelemetry.MagneticForce -> telemetryMag = "${telemetry.x}, ${telemetry.y}, ${telemetry.z} µT"
                    is CutebotTelemetry.Zeroed -> telemetryYaw = "0° (Zeroed)"
                    is CutebotTelemetry.Acceleration -> telemetryAccel = "${telemetry.x}, ${telemetry.y}, ${telemetry.z}"
                    is CutebotTelemetry.LightLevel -> telemetryLight = "${telemetry.level}"
                    is CutebotTelemetry.Temperature -> telemetryTemp = "${telemetry.celsius}°C"
                    is CutebotTelemetry.Pong -> telemetryPing = "PONG"
                    is CutebotTelemetry.Raw -> {}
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

        val normalizedUpper = trimmed.uppercase()
        val queryLower = trimmed.lowercase()

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                if (activeScanCallback !== this) return
                val dev = result.device
                val devAddr = dev.address ?: ""
                val devName = dev.name ?: result.scanRecord?.deviceName ?: ""
                val isMatch = devAddr.equals(normalizedUpper, ignoreCase = true) ||
                    (devName.isNotEmpty() && devName.lowercase().contains(queryLower))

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
                .build()
            scanner.startScan(null, settings, callback)
            mainHandler.postDelayed(timeoutRunnable, 8000L)
        } catch (_: SecurityException) {
            stopActiveScan()
            connectionStatus = "Bluetooth permission denied!"
        }
    }

    override fun onDestroy() {
        stopActiveScan()
        closeCurrentGatt()
        super.onDestroy()
    }

    @Composable
    fun RobotControllerScreen(initialTrim: Int, onSaveTrim: (Int) -> Unit) {
        var driveSpeed by remember { mutableFloatStateOf(60f) }
        var steeringTrim by remember { mutableFloatStateOf(initialTrim.toFloat()) }
        val isConnected = activeGatt != null

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "Cutebot Robot Controller",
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

            Spacer(modifier = Modifier.height(16.dp))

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

            Spacer(modifier = Modifier.height(20.dp))

            // Speed Slider
            Text(
                text = "Speed: ${driveSpeed.toInt()}%",
                style = MaterialTheme.typography.titleMedium
            )
            Slider(
                value = driveSpeed,
                onValueChange = { driveSpeed = it },
                valueRange = 20f..100f,
                steps = 7,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(8.dp))

            // Steering Trim Slider (-20 Left .. +20 Right)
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

            Spacer(modifier = Modifier.height(12.dp))

            // D-Pad Drive Controls
            Text("Movement Controls", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Spacer(modifier = Modifier.height(8.dp))
            GridControls(speed = driveSpeed.toInt())

            Spacer(modifier = Modifier.height(24.dp))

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
                Button(onClick = { activeGatt?.let { CutebotController.requestAcceleration(it) } }) {
                    Text("?Accel")
                }
                Button(onClick = { activeGatt?.let { CutebotController.requestLightLevel(it) } }) {
                    Text("?Light")
                }
                Button(onClick = { activeGatt?.let { CutebotController.requestTemperature(it) } }) {
                    Text("?Temp")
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
    fun GridControls(speed: Int) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Button(
                onClick = { activeGatt?.let { CutebotController.moveForward(it, speed) } },
                modifier = Modifier.size(76.dp)
            ) { Text("W") }

            Row(
                modifier = Modifier.padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { activeGatt?.let { CutebotController.turnLeft(it, speed) } },
                    modifier = Modifier.size(76.dp)
                ) { Text("A") }

                Button(
                    onClick = { activeGatt?.let { CutebotController.stop(it) } },
                    colors = ButtonDefaults.buttonColors(containerColor = Color.Red),
                    modifier = Modifier.size(76.dp)
                ) { Text("STOP") }

                Button(
                    onClick = { activeGatt?.let { CutebotController.turnRight(it, speed) } },
                    modifier = Modifier.size(76.dp)
                ) { Text("D") }
            }

            Button(
                onClick = { activeGatt?.let { CutebotController.moveBackward(it, speed) } },
                modifier = Modifier.size(76.dp)
            ) { Text("S") }
        }
    }
}
