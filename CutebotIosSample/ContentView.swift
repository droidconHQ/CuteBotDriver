import SwiftUI
import CoreBluetooth

struct ContentView: View {
    @StateObject private var controller = CutebotController()

    @State private var driveSpeed: Double = 60
    @AppStorage("cutebot_steering_trim") private var steeringTrim: Double = 0
    @State private var showingDeviceSheet = false
    @State private var deviceAddress: String = ""

    // Live Telemetry Readings
    @State private var distReading: String = "--"
    @State private var lineReading: String = "--"
    @State private var yawReading: String = "--"
    @State private var magReading: String = "--"
    @State private var accelReading: String = "--"
    @State private var lightReading: String = "--"
    @State private var tempReading: String = "--"
    @State private var pingReading: String = "--"

    private var trimInt: Int {
        Int(steeringTrim.rounded())
    }

    private var trimLabel: String {
        if trimInt > 0 { return "+\(trimInt) (Right)" }
        if trimInt < 0 { return "\(trimInt) (Left)" }
        return "0 (Center)"
    }

    var body: some View {
        NavigationView {
            ScrollView {
                VStack(spacing: 20) {
                    // Status & Connection Header
                    VStack(spacing: 8) {
                        HStack {
                            Circle()
                                .fill(controller.isConnected ? Color.green : Color.red)
                                .frame(width: 12, height: 12)
                            Text("Status: \(controller.connectionStatus)")
                                .font(.subheadline)
                                .fontWeight(.semibold)
                                .foregroundColor(controller.isConnected ? .green : .red)
                        }

                        if let warning = controller.brownoutWarning {
                            HStack(alignment: .center, spacing: 8) {
                                Image(systemName: "battery.25")
                                    .foregroundColor(.orange)
                                Text(warning)
                                    .font(.caption)
                                    .fontWeight(.semibold)
                                    .foregroundColor(.orange)
                                Spacer()
                                Button("Dismiss") {
                                    controller.dismissBrownoutWarning()
                                }
                                .font(.caption)
                            }
                            .padding(10)
                            .background(Color.orange.opacity(0.15))
                            .cornerRadius(8)
                        }

                        // Connection Card (Like-for-like with Android / Flutter)
                        VStack(alignment: .leading, spacing: 4) {
                            Text("Robot 5-Letter ID or UUID")
                                .font(.caption)
                                .foregroundColor(.secondary)

                            TextField("e.g. povap (or leave blank to scan)", text: $deviceAddress)
                                .textFieldStyle(.roundedBorder)
                                .autocapitalization(.none)
                                .disableAutocorrection(true)
                        }

                        Button(action: {
                            let trimmed = deviceAddress.trimmingCharacters(in: .whitespacesAndNewlines)
                            if trimmed.isEmpty {
                                controller.startScanning()
                                showingDeviceSheet = true
                            } else {
                                controller.connect(toAddressOrName: trimmed)
                            }
                        }) {
                            Text(controller.isConnected ? "Reconnect to Robot" : "Connect to Robot")
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 8)
                        }
                        .buttonStyle(.borderedProminent)
                    }
                    .padding()
                    .background(Color(UIColor.secondarySystemBackground))
                    .cornerRadius(12)

                    // Speed & Steering Trim Controls
                    VStack(alignment: .leading, spacing: 10) {
                        Text("Motor Speed: \(Int(driveSpeed))%")
                            .font(.headline)
                        Slider(value: $driveSpeed, in: 20...100, step: 10)

                        HStack {
                            Text("Steering Trim: \(trimLabel)")
                                .font(.subheadline)
                                .fontWeight(.semibold)
                            Spacer()
                            Button("Reset") {
                                steeringTrim = 0
                                controller.steeringTrim = 0
                            }
                            .font(.caption)
                        }
                        Slider(value: $steeringTrim, in: -20...20, step: 1)
                    }
                    .padding(.horizontal)

                    // Movement Controls (D-Pad)
                    VStack(spacing: 8) {
                        Text("Movement Controls")
                            .font(.headline)

                        Button("W") {
                            controller.moveForward(speed: Int(driveSpeed))
                        }
                        .buttonStyle(DirectionalButtonStyle())

                        HStack(spacing: 12) {
                            Button("A") {
                                controller.turnLeft(speed: Int(driveSpeed))
                            }
                            .buttonStyle(DirectionalButtonStyle())

                            Button("STOP") {
                                controller.stop()
                            }
                            .buttonStyle(DirectionalButtonStyle(backgroundColor: .red))

                            Button("D") {
                                controller.turnRight(speed: Int(driveSpeed))
                            }
                            .buttonStyle(DirectionalButtonStyle())
                        }

                        Button("S") {
                            controller.moveBackward(speed: Int(driveSpeed))
                        }
                        .buttonStyle(DirectionalButtonStyle())
                    }

                    Divider()

                    // Headlights & Underglow
                    VStack(spacing: 10) {
                        Text("Headlights & Underglow")
                            .font(.headline)

                        HStack(spacing: 8) {
                            Button("Red Both") {
                                controller.setHeadlights(r: 255, g: 0, b: 0)
                            }
                            .buttonStyle(.borderedProminent)
                            .tint(.red)

                            Button("Turn L") {
                                controller.setLeftHeadlight(r: 255, g: 165, b: 0)
                            }
                            .buttonStyle(.borderedProminent)
                            .tint(.orange)

                            Button("Turn R") {
                                controller.setRightHeadlight(r: 255, g: 165, b: 0)
                            }
                            .buttonStyle(.borderedProminent)
                            .tint(.orange)
                        }

                        HStack(spacing: 8) {
                            Button("Underglow Green") {
                                controller.setUnderglow(r: 0, g: 255, b: 0)
                            }
                            .buttonStyle(.borderedProminent)
                            .tint(.green)

                            Button("Lights Off") {
                                controller.turnLightsOff()
                            }
                            .buttonStyle(.bordered)
                        }
                    }

                    Divider()

                    // Audio & Horn
                    VStack(spacing: 10) {
                        Text("Audio & Horn")
                            .font(.headline)

                        HStack(spacing: 8) {
                            Button("Horn") { controller.playHorn() }
                                .buttonStyle(.bordered)
                            Button("Beep") { controller.playBeep() }
                                .buttonStyle(.bordered)
                            Button("Tone 1kHz") { controller.playTone(frequency: 1000, durationMs: 300) }
                                .buttonStyle(.bordered)
                            Button("Quiet") { controller.stopSound() }
                                .buttonStyle(.bordered)
                        }
                    }

                    Divider()

                    // micro:bit 5x5 LED Display
                    VStack(spacing: 10) {
                        Text("micro:bit 5x5 LED Display")
                            .font(.headline)

                        HStack(spacing: 8) {
                            Button("Text 'DCLDN'") { controller.displayText("DCLDN") }
                                .buttonStyle(.bordered)
                            Button("Heart") { controller.displayIcon("HEART") }
                                .buttonStyle(.bordered)
                            Button("Skull") { controller.displayIcon("SKULL") }
                                .buttonStyle(.bordered)
                            Button("Clear") { controller.clearDisplay() }
                                .buttonStyle(.bordered)
                        }
                    }

                    Divider()

                    // Sensor Telemetry & Diagnostics
                    VStack(spacing: 10) {
                        Text("Sensor Telemetry & Diagnostics")
                            .font(.headline)

                        HStack(spacing: 6) {
                            Button("?All") { controller.requestAllTelemetry() }.buttonStyle(.bordered)
                            Button("?Dist") { controller.requestDistance() }.buttonStyle(.bordered)
                            Button("?Line") { controller.requestLineStatus() }.buttonStyle(.bordered)
                            Button("Ping") { controller.ping() }.buttonStyle(.bordered)
                        }

                        HStack(spacing: 6) {
                            Button("?Accel") { controller.requestAcceleration() }.buttonStyle(.bordered)
                            Button("?Light") { controller.requestLightLevel() }.buttonStyle(.bordered)
                            Button("?Temp") { controller.requestTemperature() }.buttonStyle(.bordered)
                        }

                        HStack(spacing: 6) {
                            Button("Tare") { controller.tareHeading() }.buttonStyle(.bordered)
                            Button("?Yaw") { controller.requestYaw() }.buttonStyle(.bordered)
                            Button("?Mag") { controller.requestMagneticForce() }.buttonStyle(.bordered)
                            Button("Straight") { controller.autoStraight(speed: Int(driveSpeed)) }.buttonStyle(.bordered)
                        }

                        // Telemetry Card
                        VStack(alignment: .leading, spacing: 6) {
                            Text("Live Telemetry Readings")
                                .font(.subheadline)
                                .fontWeight(.bold)
                            Divider()
                            TelemetryRow(label: "Distance:", value: distReading)
                            TelemetryRow(label: "Line Tracker:", value: lineReading)
                            TelemetryRow(label: "Relative Yaw:", value: yawReading)
                            TelemetryRow(label: "Magnetometer (X,Y,Z):", value: magReading)
                            TelemetryRow(label: "Accelerometer (X,Y,Z):", value: accelReading)
                            TelemetryRow(label: "Ambient Light:", value: lightReading)
                            TelemetryRow(label: "Temperature:", value: tempReading)
                            TelemetryRow(label: "Ping / Pong:", value: pingReading)
                        }
                        .padding()
                        .background(Color(UIColor.secondarySystemBackground))
                        .cornerRadius(12)
                    }
                }
                .padding()
            }
            .navigationTitle("Cutebot Controller")
            .toolbar {
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button(action: {
                        controller.startScanning()
                        showingDeviceSheet = true
                    }) {
                        Image(systemName: "antenna.radiowaves.left.and.right")
                    }
                }
            }
            .sheet(isPresented: $showingDeviceSheet) {
                DeviceScanSheet(controller: controller, isPresented: $showingDeviceSheet)
            }
            .onAppear {
                controller.steeringTrim = trimInt
            }
            .onChange(of: steeringTrim) { newValue in
                controller.steeringTrim = Int(newValue.rounded())
            }
            .onReceive(controller.$latestTelemetry) { telemetry in
                guard let telemetry = telemetry else { return }
                switch telemetry {
                case .all(let dist, _, let lineDesc, let ax, let ay, let az, let light, let temp):
                    distReading = "\(dist) cm"
                    lineReading = lineDesc
                    accelReading = "\(ax), \(ay), \(az)"
                    lightReading = "\(light)"
                    tempReading = "\(temp)°C"
                case .distance(let cm):
                    distReading = "\(cm) cm"
                case .lineTracker(_, let desc):
                    lineReading = desc
                case .yaw(let deg):
                    yawReading = "\(deg)°"
                case .magneticForce(let x, let y, let z):
                    magReading = "\(x), \(y), \(z) µT"
                case .zeroed:
                    yawReading = "0° (Zeroed)"
                case .acceleration(let x, let y, let z):
                    accelReading = "\(x), \(y), \(z)"
                case .lightLevel(let level):
                    lightReading = "\(level)"
                case .temperature(let celsius):
                    tempReading = "\(celsius)°C"
                case .pong:
                    pingReading = "PONG"
                case .raw:
                    break
                }
            }
        }
    }
}

// Custom Directional D-Pad Button Style
struct DirectionalButtonStyle: ButtonStyle {
    var backgroundColor: Color = .blue

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.headline)
            .fontWeight(.bold)
            .foregroundColor(.white)
            .frame(width: 72, height: 72)
            .background(backgroundColor)
            .clipShape(Circle())
            .scaleEffect(configuration.isPressed ? 0.92 : 1.0)
    }
}

// Telemetry Row
struct TelemetryRow: View {
    let label: String
    let value: String

    var body: some View {
        HStack {
            Text(label)
                .foregroundColor(.secondary)
            Spacer()
            Text(value)
                .fontWeight(.semibold)
        }
        .font(.footnote)
    }
}

// Device Scan Sheet
struct DeviceScanSheet: View {
    @ObservedObject var controller: CutebotController
    @Binding var isPresented: Bool

    var body: some View {
        NavigationView {
            List(controller.discoveredPeripherals, id: \.identifier) { peripheral in
                HStack {
                    VStack(alignment: .leading) {
                        Text(peripheral.name ?? "BBC micro:bit")
                            .font(.headline)
                        Text(peripheral.identifier.uuidString)
                            .font(.caption2)
                            .foregroundColor(.secondary)
                    }
                    Spacer()
                    Button("Connect") {
                        controller.connect(to: peripheral)
                        isPresented = false
                    }
                    .buttonStyle(.borderedProminent)
                }
            }
            .navigationTitle("Nearby Robots")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Done") {
                        controller.stopScanning()
                        isPresented = false
                    }
                }
            }
        }
    }
}

struct ContentView_Previews: PreviewProvider {
    static var previews: some View {
        ContentView()
    }
}
