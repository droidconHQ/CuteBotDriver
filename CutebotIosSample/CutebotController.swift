import Foundation
import Combine
import CoreBluetooth

// ==========================================
// Strongly-Typed Telemetry Data Models
// ==========================================
public enum CutebotTelemetry: Equatable {
    case distance(cm: Int)
    case lineTracker(code: Int, description: String)
    case acceleration(x: Int, y: Int, z: Int)
    case lightLevel(level: Int)
    case temperature(celsius: Int)
    case yaw(degrees: Int)
    case magneticForce(x: Int, y: Int, z: Int)
    case all(
        distanceCm: Int,
        lineCode: Int,
        lineDescription: String,
        accelX: Int,
        accelY: Int,
        accelZ: Int,
        lightLevel: Int,
        temperatureCelsius: Int
    )
    case zeroed
    case pong
    case raw(text: String)
}

// ==========================================
// Cutebot Controller Class (CoreBluetooth)
// ==========================================
public class CutebotController: NSObject, ObservableObject, CBCentralManagerDelegate, CBPeripheralDelegate {
    public static let uartServiceUUID = CBUUID(string: "6E400001-B5A3-F393-E0A9-E50E24DCCA9E")
    public static let uartRxUUID = CBUUID(string: "6E400003-B5A3-F393-E0A9-E50E24DCCA9E") // Phone writes here
    public static let uartTxUUID = CBUUID(string: "6E400002-B5A3-F393-E0A9-E50E24DCCA9E") // Phone receives notifications here

    public static let brownoutMessage = "Robot may have experienced a battery brownout. Check AAA batteries!"
    public static let brownoutWindowSeconds: TimeInterval = 3.0
    private static let maxOtherQueueSize = 16

    @Published public var connectionStatus: String = "Disconnected"
    @Published public var isConnected: Bool = false
    @Published public var discoveredPeripherals: [CBPeripheral] = []
    @Published public var latestTelemetry: CutebotTelemetry?
    @Published public var brownoutWarning: String? = nil
    @Published public var steeringTrim: Int = 0 {
        didSet {
            let clamped = min(30, max(-30, steeringTrim))
            if steeringTrim != clamped {
                steeringTrim = clamped
            }
        }
    }

    public var throttleIntervalMs: Int = 70
    public var onTelemetry: ((CutebotTelemetry) -> Void)?
    public var onBrownoutWarning: ((String) -> Void)?

    private var centralManager: CBCentralManager!
    private var targetPeripheral: CBPeripheral?
    private var rxCharacteristic: CBCharacteristic? // Write
    private var txCharacteristic: CBCharacteristic? // Notify
    private var rxBuffer: String = ""

    // Throttler queue state
    private var lastWriteTime: Date? = nil
    private var pendingMotorCommand: String? = nil
    private var pendingOtherCommands: [String] = []
    private var preferOtherNext: Bool = false
    private var flushWorkItem: DispatchWorkItem? = nil

    // Brownout tracking state
    private var isIntentionalDisconnect: Bool = false
    private var lastUnexpectedDisconnectDate: Date? = nil

    public override init() {
        super.init()
        centralManager = CBCentralManager(delegate: self, queue: nil)
    }

    // ==========================================
    // Central Manager & Connection
    // ==========================================
    private var targetIdentifier: String = ""

    public func connect(toAddressOrName identifierString: String) {
        let trimmed = identifierString.trimmingCharacters(in: .whitespacesAndNewlines)
        targetIdentifier = trimmed

        guard centralManager.state == .poweredOn else {
            connectionStatus = "Bluetooth Initializing..."
            return
        }

        if trimmed.contains(":") && UUID(uuidString: trimmed) == nil {
            targetIdentifier = ""
            connectionStatus = "iOS uses 5-letter Robot ID (e.g. povap) or Scanner, not MAC"
            return
        }

        // 1. If it's a UUID string, check if already known to system
        if let uuid = UUID(uuidString: trimmed) {
            let known = centralManager.retrievePeripherals(withIdentifiers: [uuid])
            if let peripheral = known.first {
                connect(to: peripheral)
                return
            }
        }

        // 2. Start scanning for matching peripheral
        discoveredPeripherals.removeAll()
        connectionStatus = trimmed.isEmpty ? "Scanning for micro:bit..." : "Searching for \(trimmed)..."
        centralManager.scanForPeripherals(
            withServices: [CutebotController.uartServiceUUID],
            options: [CBCentralManagerScanOptionAllowDuplicatesKey: false]
        )
    }

    public func startScanning() {
        guard centralManager.state == .poweredOn else { return }
        targetIdentifier = ""
        discoveredPeripherals.removeAll()
        connectionStatus = "Scanning for micro:bit..."
        centralManager.scanForPeripherals(withServices: [CutebotController.uartServiceUUID], options: [CBCentralManagerScanOptionAllowDuplicatesKey: false])
    }

    public func stopScanning() {
        centralManager.stopScan()
        if !isConnected {
            connectionStatus = "Scan stopped"
        }
    }

    public func connect(to peripheral: CBPeripheral) {
        stopScanning()
        isIntentionalDisconnect = false
        targetPeripheral = peripheral
        targetPeripheral?.delegate = self
        connectionStatus = "Connecting to \(peripheral.name ?? "micro:bit")..."
        centralManager.connect(peripheral, options: nil)
    }

    public func disconnect() {
        isIntentionalDisconnect = true
        lastUnexpectedDisconnectDate = nil
        if let targetPeripheral = targetPeripheral {
            centralManager.cancelPeripheralConnection(targetPeripheral)
        }
        resetState()
    }

    public func dismissBrownoutWarning() {
        brownoutWarning = nil
    }

    public func clearCommandQueue() {
        flushWorkItem?.cancel()
        flushWorkItem = nil
        pendingMotorCommand = nil
        pendingOtherCommands.removeAll()
        preferOtherNext = false
    }

    private func resetState() {
        clearCommandQueue()
        rxCharacteristic = nil
        txCharacteristic = nil
        rxBuffer = ""
        isConnected = false
        connectionStatus = "Disconnected"
    }

    // CBCentralManagerDelegate
    public func centralManagerDidUpdateState(_ central: CBCentralManager) {
        switch central.state {
        case .poweredOn:
            connectionStatus = "Bluetooth Ready"
            if !targetIdentifier.isEmpty && !isConnected {
                connect(toAddressOrName: targetIdentifier)
            }
        case .poweredOff:
            connectionStatus = "Bluetooth is Off"
            resetState()
        case .unauthorized:
            connectionStatus = "Bluetooth Unauthorized"
        case .unsupported:
            connectionStatus = "Bluetooth Unsupported"
        default:
            connectionStatus = "Bluetooth Initializing..."
        }
    }

    public func centralManager(_ central: CBCentralManager, didDiscover peripheral: CBPeripheral, advertisementData: [String : Any], rssi RSSI: NSNumber) {
        if !discoveredPeripherals.contains(where: { $0.identifier == peripheral.identifier }) {
            discoveredPeripherals.append(peripheral)
        }

        if !targetIdentifier.isEmpty && !isConnected {
            let target = targetIdentifier.lowercased()
            let uuid = peripheral.identifier.uuidString.lowercased()
            let name = (peripheral.name ?? (advertisementData[CBAdvertisementDataLocalNameKey] as? String) ?? "").lowercased()

            let isUUIDMatch = uuid == target
            let isNameMatch = !name.isEmpty && (name.contains(target) || target.contains(name))

            if isUUIDMatch || isNameMatch {
                connect(to: peripheral)
            }
        }
    }

    public func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        if let prev = lastUnexpectedDisconnectDate {
            let elapsed = Date().timeIntervalSince(prev)
            lastUnexpectedDisconnectDate = nil
            if elapsed <= CutebotController.brownoutWindowSeconds {
                DispatchQueue.main.async { [weak self] in
                    self?.brownoutWarning = CutebotController.brownoutMessage
                    self?.onBrownoutWarning?(CutebotController.brownoutMessage)
                }
            }
        }
        isConnected = true
        connectionStatus = "Connected! Discovering services..."
        peripheral.discoverServices([CutebotController.uartServiceUUID])
    }

    public func centralManager(_ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: Error?) {
        resetState()
        connectionStatus = "Connection Failed"
    }

    public func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: Error?) {
        if !isIntentionalDisconnect {
            lastUnexpectedDisconnectDate = Date()
        }
        isIntentionalDisconnect = false
        resetState()
        connectionStatus = "Disconnected"
    }

    // CBPeripheralDelegate
    public func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        guard let services = peripheral.services else { return }
        for service in services where service.uuid == CutebotController.uartServiceUUID {
            peripheral.discoverCharacteristics([CutebotController.uartRxUUID, CutebotController.uartTxUUID], for: service)
        }
    }

    public func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?) {
        guard let characteristics = service.characteristics else { return }
        for characteristic in characteristics {
            if characteristic.uuid == CutebotController.uartRxUUID {
                rxCharacteristic = characteristic
            } else if characteristic.uuid == CutebotController.uartTxUUID {
                txCharacteristic = characteristic
                // Automatically subscribe to TX indications/notifications.
                peripheral.setNotifyValue(true, for: characteristic)
            }
        }
        if rxCharacteristic != nil && txCharacteristic != nil {
            connectionStatus = "Ready to Drive"
        }
    }

    public func peripheral(_ peripheral: CBPeripheral, didUpdateNotificationStateFor characteristic: CBCharacteristic, error: Error?) {
        if let error = error {
            print("[Cutebot BLE] Failed to update notification/indication state for \(characteristic.uuid): \(error.localizedDescription)")
        } else {
            print("[Cutebot BLE] Successfully subscribed to \(characteristic.uuid) (isNotifying: \(characteristic.isNotifying))")
        }
    }

    public func peripheral(_ peripheral: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic, error: Error?) {
        guard characteristic.uuid == CutebotController.uartTxUUID,
              let data = characteristic.value,
              let chunk = String(data: data, encoding: .utf8) else {
            return
        }

        print("[Cutebot BLE] Raw telemetry chunk received: \(chunk)")
        rxBuffer += chunk
        while rxBuffer.contains("#") {
            guard let hashIndex = rxBuffer.firstIndex(of: "#") else { break }
            let packet = String(rxBuffer[..<hashIndex]).trimmingCharacters(in: .whitespacesAndNewlines)
            rxBuffer = String(rxBuffer[rxBuffer.index(after: hashIndex)...])

            if !packet.isEmpty {
                let parsed = parseTelemetryPacket(packet)
                print("[Cutebot BLE] Parsed telemetry packet: \(parsed)")
                DispatchQueue.main.async { [weak self] in
                    self?.latestTelemetry = parsed
                    self?.onTelemetry?(parsed)
                }
            }
        }
    }

    private func describeLineCode(_ code: Int) -> String {
        switch code {
        case 0: return "White (0)"
        case 1: return "Right Black (1)"
        case 2: return "Left Black (2)"
        case 3: return "Both Black (3)"
        default: return "Unknown (\(code))"
        }
    }

    private func parseTelemetryPacket(_ packet: String) -> CutebotTelemetry {
        let clean = packet.trimmingCharacters(in: .whitespacesAndNewlines)
        if clean.hasPrefix("ALL:") {
            let parts = clean.dropFirst(4).split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces) }
            let dist = parts.count > 0 ? Int(parts[0]) ?? 0 : 0
            let lineCode = parts.count > 1 ? Int(parts[1]) ?? 0 : 0
            let ax = parts.count > 2 ? Int(parts[2]) ?? 0 : 0
            let ay = parts.count > 3 ? Int(parts[3]) ?? 0 : 0
            let az = parts.count > 4 ? Int(parts[4]) ?? 0 : 0
            let light = parts.count > 5 ? Int(parts[5]) ?? 0 : 0
            let temp = parts.count > 6 ? Int(parts[6]) ?? 0 : 0
            return .all(
                distanceCm: dist,
                lineCode: lineCode,
                lineDescription: describeLineCode(lineCode),
                accelX: ax,
                accelY: ay,
                accelZ: az,
                lightLevel: light,
                temperatureCelsius: temp
            )
        } else if clean.hasPrefix("DIST:") {
            let cm = Int(clean.dropFirst(5).trimmingCharacters(in: .whitespaces)) ?? 0
            return .distance(cm: cm)
        } else if clean.hasPrefix("LINE:") {
            let code = Int(clean.dropFirst(5).trimmingCharacters(in: .whitespaces)) ?? 0
            return .lineTracker(code: code, description: describeLineCode(code))
        } else if clean.hasPrefix("YAW:") {
            let deg = Int(clean.dropFirst(4).trimmingCharacters(in: .whitespaces)) ?? 0
            return .yaw(degrees: deg)
        } else if clean.hasPrefix("MAG:") {
            let coords = clean.dropFirst(4).split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces) }
            let x = coords.count > 0 ? Int(coords[0]) ?? 0 : 0
            let y = coords.count > 1 ? Int(coords[1]) ?? 0 : 0
            let z = coords.count > 2 ? Int(coords[2]) ?? 0 : 0
            return .magneticForce(x: x, y: y, z: z)
        } else if clean.hasPrefix("ACCEL:") {
            let coords = clean.dropFirst(6).split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces) }
            let x = coords.count > 0 ? Int(coords[0]) ?? 0 : 0
            let y = coords.count > 1 ? Int(coords[1]) ?? 0 : 0
            let z = coords.count > 2 ? Int(coords[2]) ?? 0 : 0
            return .acceleration(x: x, y: y, z: z)
        } else if clean.hasPrefix("LIGHT:") {
            let level = Int(clean.dropFirst(6).trimmingCharacters(in: .whitespaces)) ?? 0
            return .lightLevel(level: level)
        } else if clean.hasPrefix("TEMP:") {
            let temp = Int(clean.dropFirst(5).trimmingCharacters(in: .whitespaces)) ?? 0
            return .temperature(celsius: temp)
        } else if clean.hasPrefix("ZEROED") {
            return .zeroed
        } else if clean.hasPrefix("PONG") {
            return .pong
        }
        return .raw(text: clean)
    }

    // ==========================================
    // Transmission & Automated BLE Queue Throttler
    // ==========================================
    private func isMotorCommand(_ command: String) -> Bool {
        let cmd = command.split(separator: ",", maxSplits: 1).first.map(String.init)?.trimmingCharacters(in: .whitespaces) ?? ""
        return cmd == "F" || cmd == "B" || cmd == "L" || cmd == "R" ||
            cmd == "ML" || cmd == "MR" || cmd == "MS" || cmd == "AUTO_STRAIGHT"
    }

    private func writeImmediate(_ command: String) {
        guard let targetPeripheral = targetPeripheral,
              let rxCharacteristic = rxCharacteristic,
              let data = "\(command)#".data(using: .utf8) else {
            print("[Cutebot BLE] Target peripheral or RX characteristic not available for command: \(command)")
            return
        }
        print("[Cutebot BLE] Transmitting: \(command)")
        targetPeripheral.writeValue(data, for: rxCharacteristic, type: .withoutResponse)
    }

    private func scheduleFlush(delayMs: Int) {
        if flushWorkItem != nil { return }
        let clampedDelay = max(1, delayMs)
        let workItem = DispatchWorkItem { [weak self] in
            self?.flushWorkItem = nil
            self?.flushNextCommand()
        }
        flushWorkItem = workItem
        DispatchQueue.main.asyncAfter(deadline: .now() + .milliseconds(clampedDelay), execute: workItem)
    }

    private func flushNextCommand() {
        let hasMotor = pendingMotorCommand != nil
        let hasOther = !pendingOtherCommands.isEmpty
        if !hasMotor && !hasOther { return }

        let sendOther = (hasMotor && hasOther) ? preferOtherNext : hasOther
        let nextCmd: String
        if sendOther {
            nextCmd = pendingOtherCommands.removeFirst()
            preferOtherNext = false
        } else {
            nextCmd = pendingMotorCommand!
            pendingMotorCommand = nil
            preferOtherNext = true
        }

        lastWriteTime = Date()
        if pendingMotorCommand != nil || !pendingOtherCommands.isEmpty {
            scheduleFlush(delayMs: throttleIntervalMs)
        }
        writeImmediate(nextCmd)
    }

    public func sendRawCommand(_ command: String) {
        let trimmed = command.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty { return }

        if trimmed == "S" {
            pendingMotorCommand = nil
            lastWriteTime = Date()
            if pendingOtherCommands.isEmpty {
                flushWorkItem?.cancel()
                flushWorkItem = nil
            }
            writeImmediate("S")
            return
        }

        let now = Date()
        let elapsedMs: Int
        if let last = lastWriteTime {
            elapsedMs = Int(now.timeIntervalSince(last) * 1000.0)
        } else {
            elapsedMs = throttleIntervalMs
        }

        let hasBacklog = pendingMotorCommand != nil || !pendingOtherCommands.isEmpty
        if elapsedMs >= throttleIntervalMs && !hasBacklog {
            lastWriteTime = now
            writeImmediate(trimmed)
            return
        }

        if isMotorCommand(trimmed) {
            pendingMotorCommand = trimmed
        } else {
            if !(trimmed.hasPrefix("?") && pendingOtherCommands.contains(trimmed)) {
                if pendingOtherCommands.count >= CutebotController.maxOtherQueueSize {
                    pendingOtherCommands.removeFirst()
                }
                pendingOtherCommands.append(trimmed)
            }
        }
        scheduleFlush(delayMs: throttleIntervalMs - elapsedMs)
    }

    // ==========================================
    // Movement Controls
    // ==========================================
    public func moveForward(speed: Int = 50) {
        if steeringTrim != 0 {
            let left = min(100, max(-100, speed + steeringTrim))
            let right = min(100, max(-100, speed - steeringTrim))
            sendRawCommand("MS,\(left),\(right)")
        } else {
            speed == 50 ? sendRawCommand("F") : sendRawCommand("F,\(speed)")
        }
    }

    public func moveBackward(speed: Int = 50) {
        if steeringTrim != 0 {
            let left = min(100, max(-100, -speed - steeringTrim))
            let right = min(100, max(-100, -speed + steeringTrim))
            sendRawCommand("MS,\(left),\(right)")
        } else {
            speed == 50 ? sendRawCommand("B") : sendRawCommand("B,\(speed)")
        }
    }

    public func turnLeft(speed: Int = 50) {
        speed == 50 ? sendRawCommand("L") : sendRawCommand("L,\(speed)")
    }

    public func turnRight(speed: Int = 50) {
        speed == 50 ? sendRawCommand("R") : sendRawCommand("R,\(speed)")
    }

    public func stop() {
        sendRawCommand("S")
    }

    public func setLeftMotor(speed: Int) {
        sendRawCommand("ML,\(speed)")
    }

    public func setRightMotor(speed: Int) {
        sendRawCommand("MR,\(speed)")
    }

    public func setMotorSpeeds(left: Int, right: Int) {
        sendRawCommand("MS,\(left),\(right)")
    }

    // Heading stabilization & tare
    public func tareHeading() {
        sendRawCommand("TARE")
    }

    public func autoStraight(speed: Int = 50) {
        sendRawCommand("AUTO_STRAIGHT,\(speed)")
    }

    // ==========================================
    // Headlights & Underglow (RGB: 0 to 255)
    // ==========================================
    public func setHeadlights(r: Int, g: Int, b: Int) {
        sendRawCommand("HL,\(r),\(g),\(b)")
    }

    public func setLeftHeadlight(r: Int, g: Int, b: Int) {
        sendRawCommand("HLL,\(r),\(g),\(b)")
    }

    public func setRightHeadlight(r: Int, g: Int, b: Int) {
        sendRawCommand("HLR,\(r),\(g),\(b)")
    }

    public func turnLightsOff() {
        sendRawCommand("HO")
    }

    public func setUnderglow(r: Int, g: Int, b: Int) {
        sendRawCommand("UG,\(r),\(g),\(b)")
    }

    public func setLeftUnderglow(r: Int, g: Int, b: Int) {
        sendRawCommand("UGL,\(r),\(g),\(b)")
    }

    public func setRightUnderglow(r: Int, g: Int, b: Int) {
        sendRawCommand("UGR,\(r),\(g),\(b)")
    }

    public func turnUnderglowOff() {
        sendRawCommand("UGO")
    }

    // ==========================================
    // Audio & Buzzer Controls
    // ==========================================
    public func playHorn() {
        sendRawCommand("HORN")
    }

    public func playBeep() {
        sendRawCommand("BEEP")
    }

    public func playTone(frequency: Int, durationMs: Int) {
        sendRawCommand("TONE,\(frequency),\(durationMs)")
    }

    public func stopSound() {
        sendRawCommand("QUIET")
    }

    // ==========================================
    // micro:bit 5x5 Display Controls
    // ==========================================
    public func displayText(_ text: String) {
        sendRawCommand("DISP,\(text)")
    }

    public func displayIcon(_ iconName: String) {
        sendRawCommand("ICON,\(iconName)")
    }

    public func clearDisplay() {
        sendRawCommand("CLS")
    }

    // ==========================================
    // Sensor Requests
    // ==========================================
    public func requestAllTelemetry() {
        sendRawCommand("?ALL")
    }

    public func requestDistance() {
        sendRawCommand("?DIST")
    }

    public func requestLineStatus() {
        sendRawCommand("?LINE")
    }

    public func requestYaw() {
        sendRawCommand("?YAW")
    }

    public func requestMagneticForce() {
        sendRawCommand("?MAG")
    }

    public func requestAcceleration() {
        sendRawCommand("?ACCEL")
    }

    public func requestLightLevel() {
        sendRawCommand("?LIGHT")
    }

    public func requestTemperature() {
        sendRawCommand("?TEMP")
    }

    // ==========================================
    // Diagnostics / Ping
    // ==========================================
    public func ping() {
        sendRawCommand("PING")
    }
}
