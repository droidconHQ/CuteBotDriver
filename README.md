# Cutebot Bluetooth API & Starter Firmware

Welcome to the droidcon / fluttercon Robot Workshop starter repository! This repository contains the official micro:bit V2 firmware and native client examples (Kotlin, Swift, Dart, and React Native) to get your mobile application communicating with the Elecfreaks Cutebot over Bluetooth Low Energy (BLE).

This setup allows you to send text commands from your smartphone app to control the robot's motors, headlights, underglow, and buzzer, as well as read real-time sensor data back.

*NOTE* if you are doing this at a droidCon/FlutterCon event the robots will already be flashed with the correct Micro:bit Firmware, skip this step. (If you are updating robots from this repo, re-compile [microbitapi.js](microbitapi.js) in MakeCode and update `microbit-cutebot.hex` before flashing.)

> [!TIP]
> 🏁 **Competing in the Robot Rally?** Check out [CONTEST.md](https://github.com/droidconHQ/CuteBotDriver/blob/main/CONTEST.md) for full competition schedule, finals track rules, penalties, and prize criteria!

---

## Hardware Requirements

To run this project, you will need:
* **BBC micro:bit V2** (The main microcontroller board)
* **Elecfreaks Cutebot Smart Car** (The robot chassis)
* **Ultrasonic Distance Sensor** (Plugged into the front of the Cutebot)
* **3x AAA Batteries** or a rechargeable lithium pack for power

---

## Micro:bit Firmware Setup

If you need to re-flash or inspect the robot's firmware, follow these steps:

1. Open the [Microsoft MakeCode Editor](https://makecode.microbit.org/).
2. Create a new project and click on **Advanced** -> **Extensions**.
3. Search for and add the official **`cutebot`** extension.
4. Search for and add the official **`neopixel`** extension.
5. Search for and add the official **`bluetooth`** extension. When prompted, accept the removal of the incompatible **`radio`** extension.
6. Switch the editor from Blocks to **JavaScript / TypeScript** mode.
7. Copy the code from `microbitapi.js` in this repo and paste it into the editor.
8. Go to **Project Settings** (the gear icon) and ensure that **"No Pairing Required: Anyone can connect via Bluetooth"** is enabled.
9. Click **Download** to flash the `.hex` file onto your micro:bit via USB.

When the firmware boots successfully or connects to a phone, the micro:bit LED matrix will display a **Happy Face**. If the Bluetooth connection drops, the firmware triggers a **safety auto-stop** (motors halt, lights off, buzzer quieted, auto-straight disabled, and a Sad Face is displayed) to prevent runaway robot crashes.

### Firmware Highlights
* **Non-Blocking Audio & Display:** `HORN`, `BEEP`, `TONE`, `DISP`, `ICON`, and `CLS` execute in background fibers so motor commands (`S#`, `F#`, `MS#`) are never delayed.
* **Non-Blocking UART Drain Loop & Fast-Path Parser:** Drains all buffered commands per event without allocating `.split(",")` arrays.
* **10Hz Cached Ultrasonic Polling:** `?DIST#` and `?ALL#` read a background-cached distance value so ultrasonic `pulseIn` timeouts never stall BLE handling.
* **Relative Yaw Stabilization (No Blocking Calibration):** Replaces the removed absolute heading endpoint (which suffered from upright mounting gimbal lock and motor interference) with `TARE#`, `?YAW#`, `?MAG#`, and `AUTO_STRAIGHT,[speed]#` using the robot's horizontal driving plane (`X`/`Z`).

---

## Bluetooth UART API Specification

The micro:bit hosts a standard Nordic UART Service. Commands are sent from the mobile app as plain text strings written to the **RX Characteristic** (`0003`). Every command must be terminated by a hash character (`#`).

Responses from the robot are broadcast via the **TX Characteristic** (`0002`) indication/notification channel and are terminated with a hash and newline (`#\n`).

### 1. Movement & Heading Stabilization Commands

| Command | Description | Example Payload |
| :--- | :--- | :--- |
| `F` or `F,[speed]` | Drive forward (speed optional: 1 to 100, default 50) | `F#` or `F,80#` |
| `B` or `B,[speed]` | Drive backward (speed optional: 1 to 100, default 50) | `B#` or `B,70#` |
| `L` or `L,[speed]` | Spin left in place (speed optional, default 50) | `L#` or `L,40#` |
| `R` or `R,[speed]` | Spin right in place (speed optional, default 50) | `R#` or `R,40#` |
| `S` | Stop both motors immediately (also cancels `AUTO_STRAIGHT`) | `S#` |
| `ML,[speed]` | Set Left Motor speed (-100 to 100) | `ML,75#` |
| `MR,[speed]` | Set Right Motor speed (-100 to 100) | `MR,-40#` |
| `MS,[left-speed],[right-speed]` | Set both Motor speeds (-100 to 100) | `MS,-40,40#` |
| `TARE` or `ZERO_HEADING` | Zero the relative yaw reference angle (responds `ZEROED#\n`) | `TARE#` |
| `AUTO_STRAIGHT,[speed]` | Zero yaw and drive straight using closed-loop steering correction (0 stops) | `AUTO_STRAIGHT,60#` |

### 2. Lighting Commands

Headlights and underglow accept raw integer values for Red, Green, and Blue channels ranging from `0` to `255`.

| Command | Description | Example Payload |
| :--- | :--- | :--- |
| `HL,[R],[G],[B]` | Set both front headlights (L & R) | `HL,255,0,0#` (Solid Red) |
| `HLL,[R],[G],[B]` | Set front left headlight only | `HLL,255,165,0#` (Amber turn signal) |
| `HLR,[R],[G],[B]` | Set front right headlight only | `HLR,255,165,0#` (Amber turn signal) |
| `HO` | Turn off all headlights and underglow | `HO#` |
| `UG,[R],[G],[B]` | Set both bottom underglow NeoPixels | `UG,0,255,0#` (Solid Green) |
| `UGL,[R],[G],[B]` | Set left underglow NeoPixel only (pixel 0) | `UGL,0,0,255#` (Blue) |
| `UGR,[R],[G],[B]` | Set right underglow NeoPixel only (pixel 1) | `UGR,255,0,255#` (Magenta) |
| `UGO` | Turn off underglow NeoPixels only | `UGO#` |

### 3. Audio & Buzzer Commands

Cutebot has an onboard buzzer connected via Pin 0 (and micro:bit V2 internal speaker). Audio plays asynchronously in the background.

| Command | Description | Example Payload |
| :--- | :--- | :--- |
| `HORN` | Play quick cheerful car horn (440Hz for 200ms) | `HORN#` |
| `BEEP` | Play short alert beep (880Hz for 100ms) | `BEEP#` |
| `TONE,[freq],[durationMs]` | Play custom frequency (Hz) for duration (ms) | `TONE,523,250#` |
| `QUIET` or `MUTE` | Stop all active audio immediately | `QUIET#` |

### 4. micro:bit 5x5 LED Display Commands

| Command | Description | Example Payload |
| :--- | :--- | :--- |
| `DISP,[text]` | Scroll text across the 5x5 LED matrix (non-blocking) | `DISP,CAR 1#` |
| `ICON,[name]` | Display built-in icon (`HAPPY`, `SAD`, `HEART`, `YES`, `NO`, `SKULL`) | `ICON,HEART#` |
| `CLS` | Clear the 5x5 LED screen | `CLS#` |

### 5. Sensor Feedback & Telemetry (Two-Way Requests)

Send any query string to the RX characteristic (`#` terminated); the micro:bit processes the request and responds asynchronously via the TX Characteristic notification channel terminated by `#\n`.

| Query | Description | Response Format | Example Response |
| :--- | :--- | :--- | :--- |
| `?ALL#` | Batch telemetry: distance, line, accel X/Y/Z, light, temp | `ALL:[dist],[line],[ax],[ay],[az],[light],[temp]#\n` | `ALL:28,2,0,25,1020,140,24#\n` |
| `?DIST#` | Cached ultrasonic distance sensor in centimeters | `DIST:[cm]#\n` | `DIST:42#\n` |
| `?LINE#` | Line tracker status (`0`=white, `1`=R black, `2`=L black, `3`=both black) | `LINE:[code]#\n` | `LINE:3#\n` |
| `?YAW#` or `?HEADING#` | Signed relative yaw drift from last `TARE#` (`-179°` to `+180°`) | `YAW:[deg]#\n` | `YAW:-12#\n` |
| `?MAG#` | Raw magnetometer vector (X, Y, Z in µT) | `MAG:[x],[y],[z]#\n` | `MAG:-18,42,310#\n` |
| `?ACCEL#` | 3-axis accelerometer (X, Y, Z mg forces) | `ACCEL:[x],[y],[z]#\n` | `ACCEL:0,25,1020#\n` |
| `?LIGHT#` | Ambient light sensor level (0 - 255) | `LIGHT:[level]#\n` | `LIGHT:128#\n` |
| `?TEMP#` | Onboard temperature sensor (°C) | `TEMP:[celsius]#\n` | `TEMP:24#\n` |
| `PING#` | Connectivity / latency verification | `PONG#\n` | `PONG#\n` |

---

## Client Integration Examples

Look inside the repository and client application directories for boilerplate helper classes that implement this exact API—including **software steering trim**, an **automated 70ms BLE command throttler** (with immediate `S#` emergency stop bypass and telemetry interleaving), and **battery brownout detection** (3s unexpected reconnect alert):

* **`AndroidApi.kt`**: Contains a standard Android BLE wrapper leveraging `BluetoothGatt` with typed `CutebotTelemetry` models.
* **`FlutterApi.dart`**: Contains a cross-platform Flutter implementation utilizing `flutter_blue_plus` with a typed `CutebotTelemetry` stream.
* **`IosApi.swift`**: Contains a pure Swift / `CoreBluetooth` implementation for iOS with `@Published` telemetry and zero third-party dependencies.
* **`ReactNativeApi.ts`**: Contains a TypeScript implementation for React Native utilizing `react-native-ble-plx`.

### Sample Applications
* **`CutebotAndroidSample`**: Complete Jetpack Compose native Android controller app.
* **`CuteBotFlutterSample`**: Complete cross-platform Flutter Material 3 controller app.
* **`CutebotIosSample`**: Complete native SwiftUI iOS controller app with nearby device scanner.
* **`CutebotReactNativeSample`**: React Native controller sample (`App.tsx` and `ReactNativeApi.ts`, without pre-generated `android/`/`ios/` native folders)—drop into a fresh React Native or Expo bare project with `react-native-ble-plx`.

## Connecting to the Robot
Robots ID and MAC address are written on the bottom, and they advertise over Bluetooth as: `BBC micro:bit [ID]` (for example `BBC micro:bit [povap]`).

* **iOS:** Do **not** attempt to pair in iOS Settings > Bluetooth (iOS intentionally filters out standard GATT UART devices). Connect directly from within the app scanner using CoreBluetooth, and enter the **5-letter robot ID** (e.g., `povap`) or use the scanner rather than the hardware MAC address (CoreBluetooth does not expose MACs).
* **Android:** Ensure **Location Services (GPS) is turned ON** in your quick settings (required by Android OS for BLE scanning) and grant `BLUETOOTH_SCAN` / `BLUETOOTH_CONNECT` permissions when prompted.

### Best Practices & Hardware Gotchas
* **Motor Deadband (Minimum Usable Speed):** Due to internal gearbox friction, sending speeds between `1` and `20` will usually cause motor whine without rotating the wheels. The effective starting speed is around **`25 – 30`**. When designing joysticks or sliders, map your active speed range to start at 25+.
* **Steering Trim & Relative Yaw:** Because un-encoded DC motors vary slightly from chassis to chassis, use the built-in **Steering Trim** slider (or `MS,left,right` / `AUTO_STRAIGHT,[speed]#` after `TARE#`) rather than absolute magnetic headings, which are affected by upright mounting and DC motor magnets.
* **Command Throttling & Batch Telemetry:**
  * All four client drivers automatically rate-limit outgoing BLE packets to **70ms**, coalesce rapid motor updates (latest wins), interleave telemetry queries, and bypass throttling immediately for `S#` emergency stops.
  * Prefer `?ALL#` over querying `?DIST#`, `?LINE#`, `?ACCEL#`, `?LIGHT#`, and `?TEMP#` individually to cut BLE round-trips by >80%.
* **Battery Brownouts & Sudden Disconnects:** If the robot suddenly disconnects and displays a Sad Face followed by a Happy Face reboot right as you press the throttle or reverse from a stop, this is a **battery brownout** (motor inrush current pulling the 3x AAA voltage below ~3.0V), **not** a Bluetooth software bug. The starter apps automatically alert you on quick (<3s) reconnects—ask event staff for fresh AAA batteries.
* **BLE UUID Reference:**
  * **UART Service:** `6E400001-B5A3-F393-E0A9-E50E24DCCA9E`
  * **RX Characteristic (Write):** `6E400003-B5A3-F393-E0A9-E50E24DCCA9E`
  * **TX Characteristic (Notify / Indicate):** `6E400002-B5A3-F393-E0A9-E50E24DCCA9E`
