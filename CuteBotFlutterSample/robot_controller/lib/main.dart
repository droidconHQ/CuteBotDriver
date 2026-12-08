import 'dart:async';
import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter_blue_plus/flutter_blue_plus.dart';
import 'package:permission_handler/permission_handler.dart';
import 'flutterapi.dart';

void main() {
  runApp(const MyApp());
}

class MyApp extends StatelessWidget {
  const MyApp({super.key});

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: 'Cutebot Controller',
      debugShowCheckedModeBanner: false,
      theme: ThemeData(
        colorScheme: ColorScheme.fromSeed(seedColor: Colors.deepPurple),
        useMaterial3: true,
      ),
      home: const RobotControllerScreen(),
    );
  }
}

class RobotControllerScreen extends StatefulWidget {
  const RobotControllerScreen({super.key});

  @override
  State<RobotControllerScreen> createState() => _RobotControllerScreenState();
}

class _RobotControllerScreenState extends State<RobotControllerScreen> {
  BluetoothDevice? activeDevice;
  CutebotController? controller;
  String connectionStatus = "Disconnected";
  String? brownoutWarning;
  StreamSubscription<CutebotTelemetry>? _telemetrySub;
  StreamSubscription<BluetoothConnectionState>? _connStateSub;

  // Robot 5-letter ID (e.g. povap) or Android MAC address
  final TextEditingController _addressController =
      TextEditingController(text: "");

  double driveSpeed = 60;
  double steeringTrim = 0;

  // Live Telemetry State (Updated via CutebotController.telemetryStream)
  String distReading = "--";
  String lineReading = "--";
  String yawReading = "--";
  String magReading = "--";
  String accelReading = "--";
  String lightReading = "--";
  String tempReading = "--";
  String pingReading = "--";

  @override
  void dispose() {
    _connStateSub?.cancel();
    _telemetrySub?.cancel();
    controller?.dispose();
    _addressController.dispose();
    super.dispose();
  }

  void _handleTelemetry(CutebotTelemetry event) {
    setState(() {
      switch (event) {
        case AllTelemetry(
            :final distanceCm,
            :final lineDescription,
            :final accelX,
            :final accelY,
            :final accelZ,
            :final lightLevel,
            :final temperatureCelsius,
          ):
          distReading = "$distanceCm cm";
          lineReading = lineDescription;
          accelReading = "$accelX, $accelY, $accelZ";
          lightReading = "$lightLevel";
          tempReading = "$temperatureCelsius°C";
        case DistanceTelemetry(:final cm):
          distReading = "$cm cm";
        case LineTelemetry(:final description):
          lineReading = description;
        case YawTelemetry(:final degrees):
          yawReading = "$degrees°";
        case MagneticForceTelemetry(:final x, :final y, :final z):
          magReading = "$x, $y, $z µT";
        case ZeroedTelemetry():
          yawReading = "0° (Zeroed)";
        case AccelerationTelemetry(:final x, :final y, :final z):
          accelReading = "$x, $y, $z";
        case LightTelemetry(:final level):
          lightReading = "$level";
        case TemperatureTelemetry(:final celsius):
          tempReading = "$celsius°C";
        case PongTelemetry():
          pingReading = "PONG";
        case RawTelemetry():
          break;
      }
    });
  }

  Future<BluetoothDevice?> _findDeviceByScan(String target) async {
    final targetLower = target.toLowerCase();
    final completer = Completer<BluetoothDevice?>();
    StreamSubscription<List<ScanResult>>? resultsSub;
    StreamSubscription<bool>? scanningSub;

    resultsSub = FlutterBluePlus.scanResults.listen((results) {
      if (completer.isCompleted) return;
      for (final result in results) {
        final remoteId = result.device.remoteId.str.toLowerCase();
        final platformName = result.device.platformName.toLowerCase();
        final advName = result.advertisementData.advName.toLowerCase();
        if (remoteId == targetLower ||
            (platformName.isNotEmpty && platformName.contains(targetLower)) ||
            (advName.isNotEmpty && advName.contains(targetLower))) {
          completer.complete(result.device);
          return;
        }
      }
    });

    var scanStarted = false;
    scanningSub = FlutterBluePlus.isScanning.listen((isScanning) {
      if (isScanning) {
        scanStarted = true;
      } else if (scanStarted && !completer.isCompleted) {
        completer.complete(null);
      }
    });

    try {
      await FlutterBluePlus.startScan(
        withServices: [Guid(CutebotController.uartServiceUuid)],
        timeout: const Duration(seconds: 8),
      );
      return await completer.future.timeout(
        const Duration(seconds: 9),
        onTimeout: () => null,
      );
    } finally {
      await resultsSub.cancel();
      await scanningSub.cancel();
      await FlutterBluePlus.stopScan();
    }
  }

  void connectToRobot() async {
    final deviceAddress = _addressController.text.trim();
    if (deviceAddress.isEmpty) {
      setState(() {
        connectionStatus = "Enter robot 5-letter ID or MAC";
      });
      return;
    }

    final isMac = RegExp(r'^([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}$').hasMatch(deviceAddress);
    if (!kIsWeb && defaultTargetPlatform == TargetPlatform.iOS && isMac) {
      setState(() {
        connectionStatus = "iOS uses 5-letter Robot ID (e.g. povap), not MAC";
      });
      return;
    }

    // Request Android runtime Bluetooth/Location permissions (iOS uses Info.plist)
    if (!kIsWeb && defaultTargetPlatform == TargetPlatform.android) {
      Map<Permission, PermissionStatus> statuses = await [
        Permission.bluetoothScan,
        Permission.bluetoothConnect,
        Permission.locationWhenInUse,
      ].request();

      final hasAndroid12Connect = statuses[Permission.bluetoothConnect] == PermissionStatus.granted;
      final hasLegacyLocation = statuses[Permission.locationWhenInUse] == PermissionStatus.granted;
      if (!hasAndroid12Connect && !hasLegacyLocation) {
        setState(() {
          connectionStatus = "Permission Denied!";
        });
        return;
      }
    }

    setState(() {
      connectionStatus = "Connecting...";
    });

    try {
      BluetoothDevice? device;
      if (!kIsWeb && defaultTargetPlatform == TargetPlatform.android && isMac) {
        device = BluetoothDevice.fromId(deviceAddress.toUpperCase());
      } else {
        setState(() {
          connectionStatus = "Scanning for $deviceAddress...";
        });
        device = await _findDeviceByScan(deviceAddress);
        if (device == null) {
          setState(() {
            connectionStatus = "Robot '$deviceAddress' not found";
          });
          return;
        }
      }

      await device.connect(autoConnect: false);

      setState(() {
        connectionStatus = "Discovering services...";
        activeDevice = device;
      });

      await controller?.dispose();
      final newController = CutebotController(device);
      newController.steeringTrim = steeringTrim.round();
      newController.onBrownoutWarning = (msg) {
        if (mounted) {
          setState(() => brownoutWarning = msg);
        }
      };
      controller = newController;
      await newController.init();

      // Listen for strongly-typed telemetry from CutebotController API
      await _telemetrySub?.cancel();
      _telemetrySub = newController.telemetryStream.listen(_handleTelemetry);

      setState(() {
        connectionStatus = "Ready to Drive";
      });

      await _connStateSub?.cancel();
      _connStateSub = device.connectionState.listen((BluetoothConnectionState state) {
        if (state == BluetoothConnectionState.disconnected) {
          CutebotController.notifyDisconnected();
          newController.resetBuffer();
          if (mounted) {
            setState(() {
              connectionStatus = "Disconnected";
              activeDevice = null;
              controller = null;
            });
          }
        }
      });
    } catch (e) {
      setState(() {
        connectionStatus = "Connection Failed";
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    final isConnected = activeDevice != null;
    final trimInt = steeringTrim.round();
    final trimLabel = trimInt > 0
        ? "+$trimInt (Right)"
        : trimInt < 0
            ? "$trimInt (Left)"
            : "0 (Center)";

    return Scaffold(
      appBar: AppBar(
        title: const Text("Cutebot Robot Controller"),
        centerTitle: true,
      ),
      body: SafeArea(
        child: SingleChildScrollView(
          padding: const EdgeInsets.all(16.0),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.center,
            children: [
              // Connection Status & Controls
              Row(
                mainAxisAlignment: MainAxisAlignment.center,
                children: [
                  Icon(
                    isConnected ? Icons.bluetooth_connected : Icons.bluetooth_disabled,
                    color: isConnected ? Colors.green : Colors.red,
                  ),
                  const SizedBox(width: 8),
                  Text(
                    "Status: $connectionStatus",
                    style: TextStyle(
                      color: isConnected ? Colors.green[800] : Colors.red[800],
                      fontWeight: FontWeight.bold,
                    ),
                  ),
                ],
              ),
              if (brownoutWarning != null) ...[
                const SizedBox(height: 10),
                Card(
                  color: Colors.orange[50],
                  child: Padding(
                    padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
                    child: Row(
                      children: [
                        Icon(Icons.battery_alert, color: Colors.orange[900]),
                        const SizedBox(width: 8),
                        Expanded(
                          child: Text(
                            brownoutWarning!,
                            style: TextStyle(
                              color: Colors.orange[900],
                              fontWeight: FontWeight.w600,
                            ),
                          ),
                        ),
                        TextButton(
                          onPressed: () => setState(() => brownoutWarning = null),
                          child: const Text("Dismiss"),
                        ),
                      ],
                    ),
                  ),
                ),
              ],
              const SizedBox(height: 12),
              TextField(
                controller: _addressController,
                decoration: const InputDecoration(
                  labelText: "Robot 5-Letter ID or MAC (Android)",
                  hintText: "e.g. povap or C1:CA:09:FC:A1:30",
                  border: OutlineInputBorder(),
                  contentPadding: EdgeInsets.symmetric(horizontal: 12, vertical: 8),
                ),
              ),
              const SizedBox(height: 8),
              SizedBox(
                width: double.infinity,
                child: ElevatedButton.icon(
                  onPressed: connectToRobot,
                  icon: const Icon(Icons.link),
                  label: Text(isConnected ? "Reconnect" : "Connect to Robot"),
                ),
              ),
              const Divider(height: 32),

              // Drive Speed Slider
              Text(
                "Motor Speed: ${driveSpeed.toInt()}%",
                style: const TextStyle(fontSize: 16, fontWeight: FontWeight.bold),
              ),
              Slider(
                value: driveSpeed,
                min: 20,
                max: 100,
                divisions: 8,
                label: "${driveSpeed.toInt()}%",
                onChanged: (val) => setState(() => driveSpeed = val),
              ),

              // Steering Trim Slider (-20..+20)
              Row(
                mainAxisAlignment: MainAxisAlignment.spaceBetween,
                children: [
                  Text(
                    "Steering Trim: $trimLabel",
                    style: const TextStyle(fontSize: 14, fontWeight: FontWeight.w600),
                  ),
                  TextButton(
                    onPressed: () {
                      setState(() => steeringTrim = 0);
                      controller?.steeringTrim = 0;
                    },
                    child: const Text("Reset"),
                  ),
                ],
              ),
              Slider(
                value: steeringTrim,
                min: -20,
                max: 20,
                divisions: 40,
                label: trimLabel,
                onChanged: (val) {
                  final rounded = val.roundToDouble();
                  setState(() => steeringTrim = rounded);
                  controller?.steeringTrim = rounded.round();
                },
              ),
              const SizedBox(height: 8),

              // D-Pad Grid
              _buildGridControls(driveSpeed.toInt()),
              const Divider(height: 32),

              // Headlights & Underglow
              _buildSectionTitle("Headlights & Underglow"),
              Wrap(
                spacing: 8,
                runSpacing: 8,
                alignment: WrapAlignment.center,
                children: [
                  ElevatedButton(
                    style: ElevatedButton.styleFrom(backgroundColor: Colors.red, foregroundColor: Colors.white),
                    onPressed: () => controller?.setHeadlights(255, 0, 0),
                    child: const Text("Red Both"),
                  ),
                  ElevatedButton(
                    style: ElevatedButton.styleFrom(backgroundColor: Colors.orange, foregroundColor: Colors.white),
                    onPressed: () => controller?.setLeftHeadlight(255, 165, 0),
                    child: const Text("Turn L"),
                  ),
                  ElevatedButton(
                    style: ElevatedButton.styleFrom(backgroundColor: Colors.orange, foregroundColor: Colors.white),
                    onPressed: () => controller?.setRightHeadlight(255, 165, 0),
                    child: const Text("Turn R"),
                  ),
                  ElevatedButton(
                    style: ElevatedButton.styleFrom(backgroundColor: Colors.green, foregroundColor: Colors.white),
                    onPressed: () => controller?.setUnderglow(0, 255, 0),
                    child: const Text("Underglow Green"),
                  ),
                  ElevatedButton(
                    style: ElevatedButton.styleFrom(backgroundColor: Colors.grey[800], foregroundColor: Colors.white),
                    onPressed: () => controller?.turnLightsOff(),
                    child: const Text("Lights Off"),
                  ),
                ],
              ),
              const Divider(height: 32),

              // Audio & Horn
              _buildSectionTitle("Audio & Horn"),
              Wrap(
                spacing: 8,
                runSpacing: 8,
                alignment: WrapAlignment.center,
                children: [
                  ElevatedButton.icon(
                    icon: const Icon(Icons.volume_up),
                    label: const Text("Horn"),
                    onPressed: () => controller?.playHorn(),
                  ),
                  ElevatedButton.icon(
                    icon: const Icon(Icons.notifications_active),
                    label: const Text("Beep"),
                    onPressed: () => controller?.playBeep(),
                  ),
                  ElevatedButton.icon(
                    icon: const Icon(Icons.music_note),
                    label: const Text("Tone 1kHz"),
                    onPressed: () => controller?.playTone(1000, 300),
                  ),
                  ElevatedButton.icon(
                    icon: const Icon(Icons.volume_off),
                    label: const Text("Quiet"),
                    onPressed: () => controller?.stopSound(),
                  ),
                ],
              ),
              const Divider(height: 32),

              // micro:bit 5x5 Display
              _buildSectionTitle("micro:bit 5x5 LED Display"),
              Wrap(
                spacing: 8,
                runSpacing: 8,
                alignment: WrapAlignment.center,
                children: [
                  ElevatedButton(
                    onPressed: () => controller?.displayText("DCLDN"),
                    child: const Text("Text 'DCLDN'"),
                  ),
                  ElevatedButton(
                    onPressed: () => controller?.displayIcon("HEART"),
                    child: const Text("Heart"),
                  ),
                  ElevatedButton(
                    onPressed: () => controller?.displayIcon("SKULL"),
                    child: const Text("Skull"),
                  ),
                  ElevatedButton(
                    onPressed: () => controller?.clearDisplay(),
                    child: const Text("Clear"),
                  ),
                ],
              ),
              const Divider(height: 32),

              // Sensors & Diagnostics
              _buildSectionTitle("Sensor Telemetry & Diagnostics"),
              Wrap(
                spacing: 8,
                runSpacing: 8,
                alignment: WrapAlignment.center,
                children: [
                  ElevatedButton(onPressed: () => controller?.requestAllTelemetry(), child: const Text("?All")),
                  ElevatedButton(onPressed: () => controller?.requestDistance(), child: const Text("?Dist")),
                  ElevatedButton(onPressed: () => controller?.requestLineStatus(), child: const Text("?Line")),
                  ElevatedButton(onPressed: () => controller?.requestAcceleration(), child: const Text("?Accel")),
                  ElevatedButton(onPressed: () => controller?.requestLightLevel(), child: const Text("?Light")),
                  ElevatedButton(onPressed: () => controller?.requestTemperature(), child: const Text("?Temp")),
                  ElevatedButton(onPressed: () => controller?.tareHeading(), child: const Text("Tare")),
                  ElevatedButton(onPressed: () => controller?.requestYaw(), child: const Text("?Yaw")),
                  ElevatedButton(onPressed: () => controller?.requestMagneticForce(), child: const Text("?Mag")),
                  ElevatedButton(
                    onPressed: () => controller?.autoStraight(driveSpeed.toInt()),
                    child: const Text("Auto Straight"),
                  ),
                  ElevatedButton(onPressed: () => controller?.ping(), child: const Text("Ping")),
                ],
              ),
              const SizedBox(height: 12),

              // Telemetry Readout Card
              Card(
                elevation: 2,
                child: Padding(
                  padding: const EdgeInsets.all(16.0),
                  child: Column(
                    children: [
                      const Text(
                        "Live Telemetry Readings",
                        style: TextStyle(fontWeight: FontWeight.bold, fontSize: 16),
                      ),
                      const Divider(),
                      _buildTelemetryRow("Distance:", distReading),
                      _buildTelemetryRow("Line Tracker:", lineReading),
                      _buildTelemetryRow("Relative Yaw:", yawReading),
                      _buildTelemetryRow("Magnetometer (X,Y,Z):", magReading),
                      _buildTelemetryRow("Accelerometer (X,Y,Z):", accelReading),
                      _buildTelemetryRow("Ambient Light:", lightReading),
                      _buildTelemetryRow("Temperature:", tempReading),
                      _buildTelemetryRow("Ping / Pong:", pingReading),
                    ],
                  ),
                ),
              ),
              const SizedBox(height: 24),
            ],
          ),
        ),
      ),
    );
  }

  Widget _buildSectionTitle(String title) {
    return Padding(
      padding: const EdgeInsets.only(bottom: 8.0),
      child: Text(
        title,
        style: const TextStyle(fontSize: 16, fontWeight: FontWeight.bold),
      ),
    );
  }

  Widget _buildTelemetryRow(String label, String value) {
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 3.0),
      child: Row(
        mainAxisAlignment: MainAxisAlignment.spaceBetween,
        children: [
          Text(label, style: TextStyle(color: Colors.grey[700])),
          Text(value, style: const TextStyle(fontWeight: FontWeight.bold)),
        ],
      ),
    );
  }

  Widget _buildGridControls(int speed) {
    return Column(
      children: [
        SizedBox(
          width: 76,
          height: 76,
          child: ElevatedButton(
            onPressed: () => controller?.moveForward(speed),
            child: const Text("W"),
          ),
        ),
        const SizedBox(height: 8),
        Row(
          mainAxisAlignment: MainAxisAlignment.center,
          children: [
            SizedBox(
              width: 76,
              height: 76,
              child: ElevatedButton(
                onPressed: () => controller?.turnLeft(speed),
                child: const Text("A"),
              ),
            ),
            const SizedBox(width: 8),
            SizedBox(
              width: 76,
              height: 76,
              child: ElevatedButton(
                style: ElevatedButton.styleFrom(
                  backgroundColor: Colors.red,
                  foregroundColor: Colors.white,
                ),
                onPressed: () => controller?.stop(),
                child: const Text("STOP"),
              ),
            ),
            const SizedBox(width: 8),
            SizedBox(
              width: 76,
              height: 76,
              child: ElevatedButton(
                onPressed: () => controller?.turnRight(speed),
                child: const Text("D"),
              ),
            ),
          ],
        ),
        const SizedBox(height: 8),
        SizedBox(
          width: 76,
          height: 76,
          child: ElevatedButton(
            onPressed: () => controller?.moveBackward(speed),
            child: const Text("S"),
          ),
        ),
      ],
    );
  }
}
