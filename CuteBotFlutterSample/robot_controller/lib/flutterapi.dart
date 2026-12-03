import 'dart:async';
import 'dart:collection';
import 'dart:convert';
import 'package:flutter_blue_plus/flutter_blue_plus.dart';

// ==========================================
// Strongly-Typed Telemetry Data Models
// ==========================================
sealed class CutebotTelemetry {
  const CutebotTelemetry();
}

class DistanceTelemetry extends CutebotTelemetry {
  final int cm;
  const DistanceTelemetry(this.cm);
}

class LineTelemetry extends CutebotTelemetry {
  final int code;
  final String description;
  const LineTelemetry(this.code, this.description);
}

class AccelerationTelemetry extends CutebotTelemetry {
  final int x;
  final int y;
  final int z;
  const AccelerationTelemetry(this.x, this.y, this.z);
}

class LightTelemetry extends CutebotTelemetry {
  final int level;
  const LightTelemetry(this.level);
}

class TemperatureTelemetry extends CutebotTelemetry {
  final int celsius;
  const TemperatureTelemetry(this.celsius);
}

class YawTelemetry extends CutebotTelemetry {
  final int degrees;
  const YawTelemetry(this.degrees);
}

class MagneticForceTelemetry extends CutebotTelemetry {
  final int x;
  final int y;
  final int z;
  const MagneticForceTelemetry(this.x, this.y, this.z);
}

class AllTelemetry extends CutebotTelemetry {
  final int distanceCm;
  final int lineCode;
  final String lineDescription;
  final int accelX;
  final int accelY;
  final int accelZ;
  final int lightLevel;
  final int temperatureCelsius;

  const AllTelemetry({
    required this.distanceCm,
    required this.lineCode,
    required this.lineDescription,
    required this.accelX,
    required this.accelY,
    required this.accelZ,
    required this.lightLevel,
    required this.temperatureCelsius,
  });
}

class ZeroedTelemetry extends CutebotTelemetry {
  const ZeroedTelemetry();
}

class PongTelemetry extends CutebotTelemetry {
  const PongTelemetry();
}

class RawTelemetry extends CutebotTelemetry {
  final String raw;
  const RawTelemetry(this.raw);
}

// ==========================================
// Cutebot Controller Class
// ==========================================
class CutebotController {
  static const String uartServiceUuid = "6e400001-b5a3-f393-e0a9-e50e24dcca9e";
  static const String uartRxUuid = "6e400003-b5a3-f393-e0a9-e50e24dcca9e"; // Phone writes here
  static const String uartTxUuid = "6e400002-b5a3-f393-e0a9-e50e24dcca9e"; // Phone receives notifications here

  static const String brownoutMessage =
      "Robot may have experienced a battery brownout. Check AAA batteries!";
  static const int brownoutWindowMs = 3000;
  static const int _maxOtherQueueSize = 16;

  // Persisted across CutebotController instances on reconnect
  static DateTime? _lastUnexpectedDisconnect;

  final BluetoothDevice device;
  BluetoothCharacteristic? _writeCharacteristic;
  BluetoothCharacteristic? _notifyCharacteristic;
  StreamSubscription<List<int>>? _notifySubscription;

  final StreamController<CutebotTelemetry> _telemetryController =
      StreamController<CutebotTelemetry>.broadcast();
  Stream<CutebotTelemetry> get telemetryStream => _telemetryController.stream;

  void Function(String message)? onBrownoutWarning;

  int _steeringTrim = 0;
  int get steeringTrim => _steeringTrim;
  set steeringTrim(int value) {
    _steeringTrim = value.clamp(-30, 30);
  }

  int throttleIntervalMs = 70;

  String _rxBuffer = "";

  // Throttler queue state
  DateTime? _lastWriteTime;
  String? _pendingMotorCommand;
  final Queue<String> _pendingOtherCommands = Queue<String>();
  bool _preferOtherNext = false;
  Timer? _flushTimer;

  CutebotController(this.device);

  static void notifyDisconnected({bool intentional = false}) {
    _lastUnexpectedDisconnect = intentional ? null : DateTime.now();
  }

  static bool checkBrownoutOnReconnect() {
    final prev = _lastUnexpectedDisconnect;
    _lastUnexpectedDisconnect = null;
    if (prev == null) return false;
    return DateTime.now().difference(prev).inMilliseconds <= brownoutWindowMs;
  }

  Future<void> init() async {
    if (checkBrownoutOnReconnect()) {
      onBrownoutWarning?.call(brownoutMessage);
    }

    List<BluetoothService> services = await device.discoverServices();
    for (var service in services) {
      if (service.uuid.toString().toLowerCase() == uartServiceUuid) {
        for (var characteristic in service.characteristics) {
          final uuid = characteristic.uuid.toString().toLowerCase();
          if (uuid == uartRxUuid) {
            _writeCharacteristic = characteristic;
          } else if (uuid == uartTxUuid) {
            _notifyCharacteristic = characteristic;
          }
        }
      }
    }

    if (_notifyCharacteristic != null) {
      try {
        // BBC micro:bit V2 uses INDICATE (not NOTIFY) on its UART TX characteristic.
        // flutter_blue_plus inspects characteristic.properties and enables indications or notifications automatically.
        await _notifyCharacteristic!.setNotifyValue(true);
        print("[Cutebot BLE] Successfully subscribed to TX indications/notifications.");
        _notifySubscription = _notifyCharacteristic!.onValueReceived.listen((bytes) {
          final chunk = utf8.decode(bytes, allowMalformed: true);
          print("[Cutebot BLE] Raw telemetry chunk received: $chunk");
          _rxBuffer += chunk;
          while (_rxBuffer.contains("#")) {
            final hashIndex = _rxBuffer.indexOf("#");
            final packet = _rxBuffer.substring(0, hashIndex).trim();
            _rxBuffer = _rxBuffer.substring(hashIndex + 1);
            if (packet.isNotEmpty) {
              final telemetry = _parsePacket(packet);
              print("[Cutebot BLE] Parsed telemetry packet: $telemetry");
              _telemetryController.add(telemetry);
            }
          }
        });
      } catch (e) {
        print("[Cutebot BLE] Error subscribing to TX characteristic: $e");
      }
    }
  }

  /// Reset the incoming buffer and pending queue (e.g. on disconnect)
  void resetBuffer() {
    _rxBuffer = "";
    clearCommandQueue();
  }

  void clearCommandQueue() {
    _flushTimer?.cancel();
    _flushTimer = null;
    _pendingMotorCommand = null;
    _pendingOtherCommands.clear();
    _preferOtherNext = false;
  }

  String _describeLineCode(int code) => switch (code) {
        0 => "White (0)",
        1 => "Right Black (1)",
        2 => "Left Black (2)",
        3 => "Both Black (3)",
        _ => "Unknown ($code)",
      };

  CutebotTelemetry _parsePacket(String packet) {
    final clean = packet.trim();
    if (clean.startsWith("ALL:")) {
      final parts = clean.substring(4).split(",");
      final dist = parts.isNotEmpty ? int.tryParse(parts[0].trim()) ?? 0 : 0;
      final lineCode = parts.length > 1 ? int.tryParse(parts[1].trim()) ?? 0 : 0;
      final ax = parts.length > 2 ? int.tryParse(parts[2].trim()) ?? 0 : 0;
      final ay = parts.length > 3 ? int.tryParse(parts[3].trim()) ?? 0 : 0;
      final az = parts.length > 4 ? int.tryParse(parts[4].trim()) ?? 0 : 0;
      final light = parts.length > 5 ? int.tryParse(parts[5].trim()) ?? 0 : 0;
      final temp = parts.length > 6 ? int.tryParse(parts[6].trim()) ?? 0 : 0;
      return AllTelemetry(
        distanceCm: dist,
        lineCode: lineCode,
        lineDescription: _describeLineCode(lineCode),
        accelX: ax,
        accelY: ay,
        accelZ: az,
        lightLevel: light,
        temperatureCelsius: temp,
      );
    } else if (clean.startsWith("DIST:")) {
      final cm = int.tryParse(clean.substring(5).trim()) ?? 0;
      return DistanceTelemetry(cm);
    } else if (clean.startsWith("LINE:")) {
      final code = int.tryParse(clean.substring(5).trim()) ?? 0;
      return LineTelemetry(code, _describeLineCode(code));
    } else if (clean.startsWith("YAW:")) {
      final deg = int.tryParse(clean.substring(4).trim()) ?? 0;
      return YawTelemetry(deg);
    } else if (clean.startsWith("MAG:")) {
      final parts = clean.substring(4).split(",");
      final x = parts.isNotEmpty ? int.tryParse(parts[0].trim()) ?? 0 : 0;
      final y = parts.length > 1 ? int.tryParse(parts[1].trim()) ?? 0 : 0;
      final z = parts.length > 2 ? int.tryParse(parts[2].trim()) ?? 0 : 0;
      return MagneticForceTelemetry(x, y, z);
    } else if (clean.startsWith("ACCEL:")) {
      final parts = clean.substring(6).split(",");
      final x = parts.isNotEmpty ? int.tryParse(parts[0].trim()) ?? 0 : 0;
      final y = parts.length > 1 ? int.tryParse(parts[1].trim()) ?? 0 : 0;
      final z = parts.length > 2 ? int.tryParse(parts[2].trim()) ?? 0 : 0;
      return AccelerationTelemetry(x, y, z);
    } else if (clean.startsWith("LIGHT:")) {
      final level = int.tryParse(clean.substring(6).trim()) ?? 0;
      return LightTelemetry(level);
    } else if (clean.startsWith("TEMP:")) {
      final temp = int.tryParse(clean.substring(5).trim()) ?? 0;
      return TemperatureTelemetry(temp);
    } else if (clean.startsWith("ZEROED")) {
      return const ZeroedTelemetry();
    } else if (clean.startsWith("PONG")) {
      return const PongTelemetry();
    }
    return RawTelemetry(clean);
  }

  Future<void> dispose() async {
    clearCommandQueue();
    await _notifySubscription?.cancel();
    await _telemetryController.close();
  }

  bool _isMotorCommand(String command) {
    final commaIdx = command.indexOf(",");
    final cmd = (commaIdx < 0 ? command : command.substring(0, commaIdx)).trim();
    return cmd == "F" ||
        cmd == "B" ||
        cmd == "L" ||
        cmd == "R" ||
        cmd == "ML" ||
        cmd == "MR" ||
        cmd == "MS" ||
        cmd == "AUTO_STRAIGHT";
  }

  Future<void> _writeImmediate(String command) async {
    if (_writeCharacteristic == null) {
      print("[Cutebot BLE] Write characteristic not available for command: $command");
      return;
    }
    print("[Cutebot BLE] Transmitting: $command");
    final bytes = utf8.encode("$command#");
    await _writeCharacteristic!.write(bytes, withoutResponse: true);
  }

  void _scheduleFlush(int delayMs) {
    if (_flushTimer?.isActive ?? false) return;
    _flushTimer = Timer(Duration(milliseconds: delayMs < 1 ? 1 : delayMs), () {
      _flushTimer = null;
      _flushNextCommand();
    });
  }

  void _flushNextCommand() {
    final hasMotor = _pendingMotorCommand != null;
    final hasOther = _pendingOtherCommands.isNotEmpty;
    if (!hasMotor && !hasOther) return;

    final bool sendOther = (hasMotor && hasOther) ? _preferOtherNext : hasOther;
    String nextCmd;
    if (sendOther) {
      nextCmd = _pendingOtherCommands.removeFirst();
      _preferOtherNext = false;
    } else {
      nextCmd = _pendingMotorCommand!;
      _pendingMotorCommand = null;
      _preferOtherNext = true;
    }

    _lastWriteTime = DateTime.now();
    if (_pendingMotorCommand != null || _pendingOtherCommands.isNotEmpty) {
      _scheduleFlush(throttleIntervalMs);
    }
    unawaited(_writeImmediate(nextCmd));
  }

  Future<void> sendRawCommand(String command) async {
    final trimmed = command.trim();
    if (trimmed.isEmpty) return;

    if (trimmed == "S") {
      _pendingMotorCommand = null;
      _lastWriteTime = DateTime.now();
      if (_pendingOtherCommands.isEmpty) {
        _flushTimer?.cancel();
        _flushTimer = null;
      }
      await _writeImmediate("S");
      return;
    }

    final now = DateTime.now();
    final elapsed = _lastWriteTime == null
        ? throttleIntervalMs
        : now.difference(_lastWriteTime!).inMilliseconds;
    final hasBacklog = _pendingMotorCommand != null || _pendingOtherCommands.isNotEmpty;

    if (elapsed >= throttleIntervalMs && !hasBacklog) {
      _lastWriteTime = now;
      await _writeImmediate(trimmed);
      return;
    }

    if (_isMotorCommand(trimmed)) {
      _pendingMotorCommand = trimmed;
    } else {
      if (!(trimmed.startsWith("?") && _pendingOtherCommands.contains(trimmed))) {
        if (_pendingOtherCommands.length >= _maxOtherQueueSize) {
          _pendingOtherCommands.removeFirst();
        }
        _pendingOtherCommands.addLast(trimmed);
      }
    }
    _scheduleFlush(throttleIntervalMs - elapsed);
  }

  // --- Movement Controls ---
  Future<void> moveForward([int speed = 50]) {
    if (_steeringTrim != 0) {
      final left = (speed + _steeringTrim).clamp(-100, 100);
      final right = (speed - _steeringTrim).clamp(-100, 100);
      return sendRawCommand("MS,$left,$right");
    }
    return speed == 50 ? sendRawCommand("F") : sendRawCommand("F,$speed");
  }

  Future<void> moveBackward([int speed = 50]) {
    if (_steeringTrim != 0) {
      final left = (-speed - _steeringTrim).clamp(-100, 100);
      final right = (-speed + _steeringTrim).clamp(-100, 100);
      return sendRawCommand("MS,$left,$right");
    }
    return speed == 50 ? sendRawCommand("B") : sendRawCommand("B,$speed");
  }

  Future<void> turnLeft([int speed = 50]) =>
      speed == 50 ? sendRawCommand("L") : sendRawCommand("L,$speed");
  Future<void> turnRight([int speed = 50]) =>
      speed == 50 ? sendRawCommand("R") : sendRawCommand("R,$speed");
  Future<void> stop() => sendRawCommand("S");

  // Fine-grained motor control (-100 to 100)
  Future<void> setLeftMotor(int speed) => sendRawCommand("ML,$speed");
  Future<void> setRightMotor(int speed) => sendRawCommand("MR,$speed");
  Future<void> setMotorSpeeds(int left, int right) => sendRawCommand("MS,$left,$right");

  // Heading stabilization & tare
  Future<void> tareHeading() => sendRawCommand("TARE");
  Future<void> autoStraight([int speed = 50]) => sendRawCommand("AUTO_STRAIGHT,$speed");

  // --- Headlights & Underglow (RGB: 0 to 255) ---
  Future<void> setHeadlights(int r, int g, int b) => sendRawCommand("HL,$r,$g,$b");
  Future<void> setLeftHeadlight(int r, int g, int b) => sendRawCommand("HLL,$r,$g,$b");
  Future<void> setRightHeadlight(int r, int g, int b) => sendRawCommand("HLR,$r,$g,$b");
  Future<void> turnLightsOff() => sendRawCommand("HO");

  Future<void> setUnderglow(int r, int g, int b) => sendRawCommand("UG,$r,$g,$b");
  Future<void> setLeftUnderglow(int r, int g, int b) => sendRawCommand("UGL,$r,$g,$b");
  Future<void> setRightUnderglow(int r, int g, int b) => sendRawCommand("UGR,$r,$g,$b");
  Future<void> turnUnderglowOff() => sendRawCommand("UGO");

  // --- Audio & Buzzer Controls ---
  Future<void> playHorn() => sendRawCommand("HORN");
  Future<void> playBeep() => sendRawCommand("BEEP");
  Future<void> playTone(int frequency, int durationMs) => sendRawCommand("TONE,$frequency,$durationMs");
  Future<void> stopSound() => sendRawCommand("QUIET");

  // --- micro:bit 5x5 LED Display Controls ---
  Future<void> displayText(String text) => sendRawCommand("DISP,$text");
  Future<void> displayIcon(String iconName) => sendRawCommand("ICON,$iconName");
  Future<void> clearDisplay() => sendRawCommand("CLS");

  // --- Sensor Requests (Responses arrive via telemetryStream) ---
  Future<void> requestAllTelemetry() => sendRawCommand("?ALL");
  Future<void> requestDistance() => sendRawCommand("?DIST");
  Future<void> requestLineStatus() => sendRawCommand("?LINE");
  Future<void> requestYaw() => sendRawCommand("?YAW");
  Future<void> requestMagneticForce() => sendRawCommand("?MAG");
  Future<void> requestAcceleration() => sendRawCommand("?ACCEL");
  Future<void> requestLightLevel() => sendRawCommand("?LIGHT");
  Future<void> requestTemperature() => sendRawCommand("?TEMP");

  // --- Diagnostics / Ping ---
  Future<void> ping() => sendRawCommand("PING");
}
